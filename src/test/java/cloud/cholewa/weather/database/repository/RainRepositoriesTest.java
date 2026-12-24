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
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

//On the tables the migrations create, in a PostgreSQL in Docker (Testcontainers), as AirQualityAlertRepositoryTest:
//the upsert of an episode (V7) and the counter read back from weather_reading. Without a Docker the test fails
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
