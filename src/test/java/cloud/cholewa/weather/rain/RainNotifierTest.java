package cloud.cholewa.weather.rain;

import cloud.cholewa.commons.notification.NotificationPublisher;
import cloud.cholewa.home.model.HouseholdEvent;
import cloud.cholewa.home.model.HouseholdNotification;
import cloud.cholewa.weather.config.RainProperties;
import cloud.cholewa.weather.database.model.RainEpisodeEntity;
import cloud.cholewa.weather.database.repository.RainEpisodeRepository;
import cloud.cholewa.weather.model.Station;
import cloud.cholewa.weather.station.WeatherStation;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

//The table as the queries of RainEpisodeRepository read it (those are tested on PostgreSQL in RainRepositoriesTest)
class RainNotifierTest {

    private static final Instant START = Instant.parse("2026-12-24T12:05:27.123456Z");

    private final RainHouse.HouseClock clock = new RainHouse.HouseClock();
    private final RainEpisodeRepository repository = mock(RainEpisodeRepository.class);
    private final RainOpenings openings = mock(RainOpenings.class);
    private final WeatherStation weatherStation = mock(WeatherStation.class);
    private final NotificationPublisher publisher = mock(NotificationPublisher.class);
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    private final TreeMap<Long, RainEpisodeEntity> rows = new TreeMap<>();
    private final List<String> published = new ArrayList<>();
    private boolean brokerAway;
    private boolean marksRefused;
    private RainNotifier sut = notifier(true);

    @BeforeEach
    void setUp() {
        clock.now = START.plusSeconds(60);
        when(weatherStation.station()).thenReturn(Optional.of(
            new Station(55, "Weather station", "08:b9:5f:d1:e6:71", 54, "shellyplugsg3-28372f2f0460", "localhost")));
        when(openings.read()).thenReturn(Mono.just(new OpenOpenings(true, List.of(), List.of())));
        when(publisher.publishHousehold(anyString())).thenAnswer(invocation -> Mono.fromRunnable(() -> {
            if (brokerAway) {
                throw new IllegalStateException("no broker");
            }
            published.add(invocation.getArgument(0));
        }));
        when(repository.findToTell(any(), any())).thenAnswer(invocation ->
            Flux.fromIterable(toTell(invocation.getArgument(0), invocation.getArgument(1))));
        when(repository.markStartedTold(anyLong(), any(), any())).thenAnswer(invocation ->
            mark(invocation.getArgument(0), row -> row.toBuilder().startedToldAt(invocation.getArgument(1))
                .openingsTold(List.of(invocation.<Long[]>getArgument(2))).build()));
        when(repository.markOverTold(anyLong(), any())).thenAnswer(invocation ->
            mark(invocation.getArgument(0), row -> row.toBuilder().overToldAt(invocation.getArgument(1)).build()));
    }

    @Test
    void should_tell_the_start_once_with_the_open_openings() {
        rows.put(1L, open(1, START));
        when(openings.read()).thenReturn(Mono.just(
            new OpenOpenings(true, List.of("Bedroom window main: bedroom", "Livia roof window: livia (?)"), List.of(57L))));

        pass();
        pass();

        assertThat(published).containsExactly("{\"event\":\"rain started\",\"subject\":\"Weather station\",\"deviceId\":55,"
            + "\"occurredAt\":\"2026-12-24T13:05:27\",\"reminder\":0,"
            + "\"devices\":[\"Bedroom window main: bedroom\",\"Livia roof window: livia (?)\"],\"openingsKnown\":true}");
        assertThat(rows.get(1L).startedToldAt()).isEqualTo(clock.now);
        //the one named with (?) is not among them: it is told once it is known to be open (HAS-639)
        assertThat(rows.get(1L).openingsTold()).containsExactly(57L);
        assertValid();
    }

    //an empty list never travels: all closed is openingsKnown true alone, a failed read openingsKnown false
    @Test
    void should_tell_all_closed_apart_from_a_failed_read() {
        rows.put(1L, open(1, START));
        pass();
        rows.put(1L, open(1, START));
        when(openings.read()).thenReturn(Mono.just(OpenOpenings.UNREADABLE));
        pass();

        assertThat(published.getFirst()).contains("\"openingsKnown\":true").doesNotContain("devices");
        assertThat(published.getLast()).contains("\"openingsKnown\":false").doesNotContain("devices");
        assertThat(rows.get(1L).openingsTold()).isEmpty();
        assertValid();
    }

    //the end: occurredAt the last rise, openSince the start, the amount - and the openings are not asked for
    @Test
    void should_tell_the_end_once_with_the_amount() {
        rows.put(1L, over(1, START, START.plusSeconds(4200)).toBuilder().startedToldAt(START.plusSeconds(60)).build());
        clock.now = START.plusSeconds(6000);

        pass();
        pass();

        assertThat(published).containsExactly("{\"event\":\"rain over\",\"subject\":\"Weather station\",\"deviceId\":55,"
            + "\"occurredAt\":\"2026-12-24T14:15:27\",\"reminder\":0,\"openSince\":\"2026-12-24T13:05:27\",\"rainfall\":2.3}");
        assertThat(rows.get(1L).overToldAt()).isEqualTo(clock.now);
        verifyNoInteractions(openings);
        assertValid();
    }

    //a row stored before V8, or one whose start could not be told in time: its end alone says nothing
    @Test
    void should_not_tell_the_end_of_a_rain_nobody_was_told_of() {
        rows.put(1L, over(1, START, START));

        pass();

        assertThat(published).isEmpty();
    }

    //no rise for over-after: the rain is over or the station silent, and "it started" would be wrong
    @Test
    void should_not_tell_a_start_after_half_an_hour_without_a_rise() {
        rows.put(1L, open(1, START));
        clock.now = START.plus(Duration.ofMinutes(30));

        pass();

        assertThat(published).isEmpty();
    }

    //the message names the hour of the end alone
    @Test
    void should_not_tell_an_end_a_day_old() {
        rows.put(1L, over(1, START, START).toBuilder().startedToldAt(START).build());
        clock.now = START.plus(Duration.ofHours(24));

        pass();

        assertThat(published).isEmpty();
    }

    //only the confirm of the broker marks it; told with the first pass that gets through
    @Test
    void should_tell_again_what_the_broker_did_not_take() {
        rows.put(1L, open(1, START));
        brokerAway = true;
        pass();
        assertThat(rows.get(1L).startedToldAt()).isNull();

        brokerAway = false;
        pass();
        pass();

        assertThat(published).hasSize(1);
        assertThat(rows.get(1L).startedToldAt()).isNotNull();
    }

    //the message is out and the database away: the mark is written later, the message never sent again
    @Test
    void should_not_repeat_a_message_whose_mark_could_not_be_written() {
        rows.put(1L, open(1, START));
        marksRefused = true;
        pass();
        pass();
        assertThat(rows.get(1L).startedToldAt()).isNull();

        marksRefused = false;
        pass();

        assertThat(published).hasSize(1);
        assertThat(rows.get(1L).startedToldAt()).isEqualTo(clock.now);
    }

    //on a phone the end replaces its start: told after the next start it would replace that one
    @Test
    void should_tell_the_end_of_a_rain_before_the_start_of_the_next_one() {
        rows.put(1L, over(1, START, START).toBuilder().startedToldAt(START).build());
        rows.put(2L, open(2, START.plusSeconds(3600)));
        clock.now = START.plusSeconds(3660);
        when(publisher.publishHousehold(anyString())).thenReturn(Mono.error(new IllegalStateException("refused once")))
            .thenAnswer(invocation -> Mono.fromRunnable(() -> published.add(invocation.getArgument(0))));

        pass();
        assertThat(published).isEmpty();
        pass();

        assertThat(published).hasSize(2);
        assertThat(published.getFirst()).contains("rain over");
        assertThat(published.getLast()).contains("rain started");
    }

    //a restart in the middle: the marks are in the table
    @Test
    void should_not_tell_twice_after_a_restart() {
        rows.put(1L, open(1, START));
        pass();

        sut = notifier(true);
        pass();

        assertThat(published).hasSize(1);
    }

    @Test
    void should_tell_nothing_when_switched_off() {
        rows.put(1L, open(1, START));
        sut = notifier(false);

        pass();

        assertThat(published).isEmpty();
        verifyNoInteractions(openings, repository);
    }

    //the registry was not read yet: the message needs the station
    @Test
    void should_wait_for_the_station() {
        rows.put(1L, open(1, START));
        when(weatherStation.station()).thenReturn(Optional.empty());

        pass();

        assertThat(published).isEmpty();
        assertThat(rows.get(1L).startedToldAt()).isNull();
    }

    @Test
    void should_cut_off_a_publish_that_never_ends() {
        rows.put(1L, open(1, START));
        when(publisher.publishHousehold(anyString())).thenReturn(Mono.never());

        StepVerifier.withVirtualTime(() -> sut.check())
            .expectSubscription()
            .expectNoEvent(RainNotifier.PUBLISH_TIMEOUT.minusSeconds(1))
            .thenAwait(Duration.ofSeconds(1))
            .verifyComplete();
        assertThat(rows.get(1L).startedToldAt()).isNull();
    }

    private void pass() {
        sut.check().as(StepVerifier::create).verifyComplete();
    }

    private RainNotifier notifier(final boolean enabled) {
        final RainProperties house = RainHouse.PROPERTIES;
        return new RainNotifier(repository, openings, weatherStation, publisher, jsonMapper,
            new RainProperties(house.startAmount(), house.startWithin(), house.overAfter(),
                new RainProperties.Notifications(enabled), house.openings()), clock);
    }

    //what notification-service reads: the model of the SDK, valid
    private void assertValid() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(published).isNotEmpty().allSatisfy(json -> {
                final HouseholdNotification read = jsonMapper.readValue(json, HouseholdNotification.class);
                assertThat(factory.getValidator().validate(read)).isEmpty();
                assertThat(read.getEvent()).isIn(HouseholdEvent.RAIN_STARTED, HouseholdEvent.RAIN_OVER);
            });
        }
    }

    private List<RainEpisodeEntity> toTell(final Instant risenAfter, final Instant endedAfter) {
        return rows.values().stream()
            .filter(row -> row.isOpen()
                ? row.startedToldAt() == null && row.lastRiseAt().isAfter(risenAfter)
                : row.startedToldAt() != null && row.overToldAt() == null && row.endedAt().isAfter(endedAfter))
            .toList();
    }

    private Mono<Long> mark(final long id, final UnaryOperator<RainEpisodeEntity> marked) {
        return Mono.fromCallable(() -> {
            if (marksRefused) {
                throw new IllegalStateException("no database");
            }
            rows.computeIfPresent(id, (key, row) -> marked.apply(row));
            return 1L;
        });
    }

    private static RainEpisodeEntity open(final long id, final Instant since) {
        return RainEpisodeEntity.builder().id(id).since(since).lastRiseAt(since).amount(new BigDecimal("2.3"))
            .peakRate(new BigDecimal("1.2")).counter(new BigDecimal("536.5")).build();
    }

    private static RainEpisodeEntity over(final long id, final Instant since, final Instant endedAt) {
        return open(id, since).toBuilder().lastRiseAt(endedAt).endedAt(endedAt).build();
    }
}
