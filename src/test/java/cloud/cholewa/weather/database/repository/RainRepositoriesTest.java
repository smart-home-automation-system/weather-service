package cloud.cholewa.weather.database.repository;

import cloud.cholewa.weather.database.model.RainEpisodeEntity;
import cloud.cholewa.weather.database.model.WeatherReadingEntity;
import cloud.cholewa.weather.database.repository.RainCounterRepository.CounterRow;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.r2dbc.test.autoconfigure.DataR2dbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

//On the tables the migrations create, in a PostgreSQL in Docker (Testcontainers), as AirQualityAlertRepositoryTest:
//the upsert of an episode (V7), what there is to tell of it (V8, V9) and the counter read back from weather_reading. Without a Docker the test fails
@DataR2dbcTest
@Testcontainers
@ActiveProfiles("test")
@Import(RainCounterRepository.class)
class RainRepositoriesTest {

    private static final Instant SINCE = Instant.parse("2026-12-24T09:00:00Z");
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 24, 10, 0);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    private RainEpisodeRepository rainEpisodeRepository;

    @Autowired
    private RainCounterRepository rainCounterRepository;

    @Autowired
    private WeatherReadingRepository weatherReadingRepository;

    @DynamicPropertySource
    static void connectToTheContainer(final DynamicPropertyRegistry registry) {
        registry.add("spring.r2dbc.url", () -> "r2dbc:postgresql://%s:%d/%s".formatted(
            POSTGRES.getHost(), POSTGRES.getMappedPort(5432), POSTGRES.getDatabaseName()));
        registry.add("spring.r2dbc.username", POSTGRES::getUsername);
        registry.add("spring.r2dbc.password", POSTGRES::getPassword);
    }

    @BeforeAll
    static void migrate() {
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .load()
            .migrate();
    }

    @BeforeEach
    void forgetTheRain() {
        rainEpisodeRepository.deleteAll().then(weatherReadingRepository.deleteAll()).as(StepVerifier::create).verifyComplete();
    }

    //the same episode written again is the same row: its end, and a write repeated after a lost answer
    @Test
    void should_store_an_episode_as_one_row_from_its_start_to_its_end() {
        final RainEpisodeEntity open = episode(SINCE);
        store(open);
        store(open);
        final RainEpisodeEntity ended = open.toBuilder().lastRiseAt(SINCE.plusSeconds(600)).endedAt(SINCE.plusSeconds(600))
            .amount(new BigDecimal("2.4")).peakRate(new BigDecimal("8.4")).counter(new BigDecimal("538.7")).build();
        store(ended);

        rainEpisodeRepository.findAll().as(StepVerifier::create)
            .assertNext(found -> assertThat(found.toBuilder().id(null).build()).isEqualTo(ended))
            .verifyComplete();
    }

    @Test
    void should_find_the_latest_episode() {
        store(episode(SINCE.plusSeconds(7200)));
        store(episode(SINCE).toBuilder().endedAt(SINCE).build());

        rainEpisodeRepository.findFirstByOrderBySinceDesc().as(StepVerifier::create)
            .assertNext(found -> assertThat(found.since()).isEqualTo(SINCE.plusSeconds(7200)))
            .verifyComplete();
    }

    @Test
    void should_keep_one_open_episode() {
        store(episode(SINCE));

        rainEpisodeRepository.store(episode(SINCE.plusSeconds(7200))).as(StepVerifier::create)
            .verifyError(DataIntegrityViolationException.class);
    }

    //what is told is marked beside the episode: a later store of it keeps the marks
    @Test
    void should_keep_the_marks_of_what_was_told_when_the_episode_goes_on() {
        store(episode(SINCE));
        final RainEpisodeEntity open = toTell(SINCE.minusSeconds(1), SINCE).getFirst();
        rainEpisodeRepository.markStartedTold(open.id(), SINCE.plusSeconds(60), new Long[]{57L}).as(StepVerifier::create).expectNext(1L).verifyComplete();
        assertThat(toTell(SINCE.minusSeconds(1), SINCE)).isEmpty();

        store(episode(SINCE).toBuilder().lastRiseAt(SINCE.plusSeconds(600)).endedAt(SINCE.plusSeconds(600)).build());

        final RainEpisodeEntity ended = toTell(SINCE, SINCE).getFirst();
        assertThat(ended.startedToldAt()).isEqualTo(SINCE.plusSeconds(60));
        assertThat(ended.openingsTold()).containsExactly(57L);
        rainEpisodeRepository.markOverTold(ended.id(), SINCE.plusSeconds(2400)).as(StepVerifier::create).expectNext(1L).verifyComplete();
        assertThat(toTell(SINCE, SINCE)).isEmpty();
    }

    //an episode of before V8 has no marks: once over it is never told, and neither is an open one nothing fell in lately
    @Test
    void should_not_find_an_episode_nobody_was_told_of_in_time() {
        store(episode(SINCE).toBuilder().endedAt(SINCE).build());
        store(episode(SINCE.plusSeconds(7200)));

        assertThat(toTell(SINCE.plusSeconds(7200), SINCE.minusSeconds(1))).isEmpty();
        assertThat(toTell(SINCE.plusSeconds(7199), SINCE.minusSeconds(1))).singleElement()
            .satisfies(found -> assertThat(found.isOpen()).isTrue());
    }

    //the end of the last rain comes before the start of the next one; an old end is left untold
    @Test
    void should_find_the_oldest_first() {
        store(episode(SINCE).toBuilder().endedAt(SINCE).build());
        final long id = found(rainEpisodeRepository.findAll()).getFirst().id();
        rainEpisodeRepository.markStartedTold(id, SINCE, new Long[0]).as(StepVerifier::create).expectNext(1L).verifyComplete();
        store(episode(SINCE.plusSeconds(7200)));

        assertThat(toTell(SINCE, SINCE.minusSeconds(1))).extracting(RainEpisodeEntity::since)
            .containsExactly(SINCE, SINCE.plusSeconds(7200));
        assertThat(toTell(SINCE, SINCE)).extracting(RainEpisodeEntity::since).containsExactly(SINCE.plusSeconds(7200));
    }

    //HAS-639: the openings of a rain from its told start on, each once
    @Test
    void should_keep_the_openings_told_in_a_rain_that_goes_on() {
        store(episode(SINCE));
        final long id = found(rainEpisodeRepository.findAll()).getFirst().id();
        assertThat(raining(SINCE.minusSeconds(1))).isEmpty();

        marked(rainEpisodeRepository.markStartedTold(id, SINCE.plusSeconds(60), new Long[0]), 1);
        assertThat(raining(SINCE.minusSeconds(1))).singleElement().satisfies(found -> assertThat(found.openingsTold()).isEmpty());

        marked(rainEpisodeRepository.markOpeningTold(id, 57), 1);
        marked(rainEpisodeRepository.markOpeningTold(id, 67), 1);
        marked(rainEpisodeRepository.markOpeningTold(id, 57), 0);
        //the mark of the start repeated after a lost answer
        marked(rainEpisodeRepository.markStartedTold(id, SINCE.plusSeconds(90), new Long[]{56L}), 0);

        assertThat(raining(SINCE.minusSeconds(1))).singleElement()
            .satisfies(found -> assertThat(found.openingsTold()).containsExactly(57L, 67L));
        assertThat(raining(SINCE)).isEmpty();
        store(episode(SINCE).toBuilder().endedAt(SINCE).build());
        assertThat(raining(SINCE.minusSeconds(1))).isEmpty();
    }

    //its start was told by 0.11.0, which did not keep the openings it named
    @Test
    void should_not_find_a_rain_whose_openings_are_not_known() {
        store(episode(SINCE));
        rainEpisodeRepository.findFirstByOrderBySinceDesc()
            .map(row -> row.toBuilder().startedToldAt(SINCE).build())
            .flatMap(rainEpisodeRepository::save)
            .as(StepVerifier::create).expectNextCount(1).verifyComplete();

        assertThat(raining(SINCE.minusSeconds(1))).isEmpty();
    }

    private List<RainEpisodeEntity> raining(final Instant risenAfter) {
        return found(rainEpisodeRepository.findRaining(risenAfter).flux());
    }

    private static void marked(final Mono<Long> mark, final long rows) {
        mark.as(StepVerifier::create).expectNext(rows).verifyComplete();
    }

    private List<RainEpisodeEntity> toTell(final Instant risenAfter, final Instant endedAfter) {
        return found(rainEpisodeRepository.findToTell(risenAfter, endedAfter));
    }

    private static List<RainEpisodeEntity> found(final Flux<RainEpisodeEntity> episodes) {
        final List<RainEpisodeEntity> found = new ArrayList<>();
        episodes.doOnNext(found::add).then().as(StepVerifier::create).verifyComplete();
        return found;
    }

    //the row before the range is what the first rise in it is counted from
    @Test
    void should_read_the_counter_from_the_last_row_before_the_range_on() {
        reading(AT.minusHours(2), "3.0", "500.0", null);
        reading(AT.minusHours(1), "3.1", "500.1", null);
        reading(AT, "3.2", "500.3", null);
        reading(AT.plusMinutes(1), "3.3", null, null);

        rainCounterRepository.findFrom(AT.minusMinutes(30)).as(StepVerifier::create)
            .expectNext(new CounterRow(AT.minusHours(1), new BigDecimal("500.1")), new CounterRow(AT, new BigDecimal("500.3")))
            .verifyComplete();
    }

    //a row of the air quality alone repeats what the station said before it fell silent
    @Test
    void should_leave_out_the_rows_the_station_was_not_heard_for() {
        reading(AT, "3.2", "500.3", 10);
        reading(AT.plusMinutes(6), "3.2", "500.3", 12);
        reading(AT.plusMinutes(12), "3.1", "500.3", 12);

        rainCounterRepository.findFrom(AT.minusDays(1)).as(StepVerifier::create)
            .expectNext(new CounterRow(AT, new BigDecimal("500.3")), new CounterRow(AT.plusMinutes(12), new BigDecimal("500.3")))
            .verifyComplete();
    }

    private void store(final RainEpisodeEntity episode) {
        rainEpisodeRepository.store(episode).as(StepVerifier::create).expectNext(1L).verifyComplete();
    }

    private void reading(final LocalDateTime at, final String temperature, final String counter, final Integer pm10) {
        weatherReadingRepository.save(WeatherReadingEntity.builder().measuredAt(at).temperature(new BigDecimal(temperature))
            .precipitation(counter == null ? null : new BigDecimal(counter)).pm10(pm10).build())
            .as(StepVerifier::create).expectNextCount(1).verifyComplete();
    }

    private static RainEpisodeEntity episode(final Instant since) {
        return RainEpisodeEntity.builder().since(since).lastRiseAt(since).amount(new BigDecimal("0.2"))
            .peakRate(new BigDecimal("1.2")).counter(new BigDecimal("536.5")).build();
    }
}
