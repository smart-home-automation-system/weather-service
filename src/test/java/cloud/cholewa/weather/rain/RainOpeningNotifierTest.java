package cloud.cholewa.weather.rain;

import cloud.cholewa.commons.notification.NotificationPublisher;
import cloud.cholewa.home.model.HouseholdEvent;
import cloud.cholewa.home.model.HouseholdNotification;
import cloud.cholewa.weather.config.RainProperties;
import cloud.cholewa.weather.database.model.RainEpisodeEntity;
import cloud.cholewa.weather.database.repository.RainEpisodeRepository;
import cloud.cholewa.weather.opening.HeatingCallException;
import cloud.cholewa.weather.opening.HeatingClient;
import cloud.cholewa.weather.opening.HeatingRoom;
import cloud.cholewa.weather.opening.HeatingRoom.Opening;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

//The row of the episode as the queries of RainEpisodeRepository read and write it (those are tested on PostgreSQL in
//RainRepositoriesTest); the watched openings are 56, 57 and 67 (RainHouse.PROPERTIES)
class RainOpeningNotifierTest {

    private static final Instant START = Instant.parse("2026-12-24T12:05:27.123456Z");
    private static final long EPISODE = 1;

    private final RainHouse.HouseClock clock = new RainHouse.HouseClock();
    private final RainEpisodeRepository repository = mock(RainEpisodeRepository.class);
    private final HeatingClient heatingClient = mock(HeatingClient.class);
    private final NotificationPublisher publisher = mock(NotificationPublisher.class);
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    private final List<String> published = new ArrayList<>();
    private RainEpisodeEntity episode = raining();
    private boolean brokerAway;
    private boolean marksRefused;
    private RainOpeningNotifier sut = notifier(true);

    @BeforeEach
    void setUp() {
        clock.now = START.plusSeconds(120);
        openingsAre("closed", "closed", "closed");
        when(publisher.publishHousehold(anyString())).thenAnswer(invocation -> Mono.fromRunnable(() -> {
            if (brokerAway) {
                throw new IllegalStateException("no broker");
            }
            published.add(invocation.getArgument(0));
        }));
        when(repository.findRaining(any())).thenAnswer(invocation -> Mono.justOrEmpty(episode)
            .filter(row -> row.isOpen() && row.openingsTold() != null && row.lastRiseAt().isAfter(invocation.getArgument(0))));
        when(repository.markOpeningTold(anyLong(), anyLong())).thenAnswer(invocation ->
            Mono.fromCallable(() -> marked(invocation.getArgument(1))));
    }

    @Test
    void should_tell_an_opening_opened_in_the_rain_once() {
        pass();
        assertThat(published).isEmpty();

        openingsAre("closed", "open", "closed");
        pass();
        pass();

        assertThat(published).containsExactly("{\"event\":\"room opening open rain\",\"subject\":\"Bedroom window main\","
            + "\"deviceId\":57,\"occurredAt\":\"2026-12-24T13:07:27\",\"reminder\":0,\"room\":\"bedroom\"}");
        assertThat(episode.openingsTold()).containsExactly(57L);
        assertValid();
    }

    //each opening is an event of its own
    @Test
    void should_tell_every_opening_by_itself() {
        openingsAre("open", "closed", "open");

        pass();

        assertThat(published).hasSize(2);
        assertThat(published.getFirst()).contains("\"deviceId\":56");
        assertThat(published.getLast()).contains("\"deviceId\":67");
        assertValid();
    }

    @Test
    void should_not_tell_an_opening_the_start_named_as_open() {
        episode = episode.toBuilder().openingsTold(List.of(57L)).build();
        openingsAre("closed", "open", "closed");

        pass();

        assertThat(published).isEmpty();
    }

    //once an episode, not once an opening
    @Test
    void should_not_tell_an_opening_closed_and_opened_again() {
        openingsAre("closed", "open", "closed");
        pass();
        openingsAre("closed", "closed", "closed");
        pass();
        openingsAre("closed", "open", "closed");
        pass();

        assertThat(published).hasSize(1);
    }

    @Test
    void should_tell_the_opening_again_in_the_next_rain() {
        openingsAre("closed", "open", "closed");
        pass();
        episode = raining().toBuilder().id(2L).build();
        pass();

        assertThat(published).hasSize(2);
    }

    //unknown, a word this version does not know, no state at all: none of them is open. Known to be open afterwards it
    //is told, whether the start named it with (?) or could not read the openings at all (owner, 2026-12-25)
    @Test
    void should_tell_an_unknown_opening_only_once_it_is_known_to_be_open() {
        openingsAre("unknown", "tilted", null);
        pass();
        assertThat(published).isEmpty();

        openingsAre("open", "closed", "unknown");
        pass();

        assertThat(published).singleElement().asString().contains("\"deviceId\":56");
    }

    @Test
    void should_tell_nothing_when_heating_service_fails_and_try_again_with_the_next_pass() {
        when(heatingClient.getRooms()).thenReturn(Mono.error(new HeatingCallException("heating-service answered 503")));
        pass();
        when(heatingClient.getRooms()).thenReturn(Mono.just(List.of()));
        pass();
        assertThat(published).isEmpty();

        openingsAre("closed", "open", "closed");
        pass();

        assertThat(published).hasSize(1);
    }

    //no rain, a rain nothing fell in for over-after, a rain whose start was not told, one told by 0.11.0
    @Test
    void should_not_ask_heating_service_unless_a_told_rain_goes_on() {
        Stream.of(
            episode.toBuilder().endedAt(START).build(),
            episode.toBuilder().lastRiseAt(clock.now.minus(Duration.ofMinutes(30))).build(),
            episode.toBuilder().openingsTold(null).build()
        ).forEach(row -> {
            episode = row;
            pass();
        });
        episode = null;
        pass();

        verifyNoInteractions(heatingClient, publisher);
    }

    //only the confirm of the broker marks it
    @Test
    void should_tell_again_what_the_broker_did_not_take() {
        openingsAre("closed", "open", "closed");
        brokerAway = true;
        pass();
        assertThat(episode.openingsTold()).isEmpty();

        brokerAway = false;
        pass();
        pass();

        assertThat(published).hasSize(1);
        assertThat(episode.openingsTold()).containsExactly(57L);
    }

    //the message is out and the database away: the mark is written later, the message never sent again
    @Test
    void should_not_repeat_a_message_whose_mark_could_not_be_written() {
        openingsAre("closed", "open", "closed");
        marksRefused = true;
        pass();
        pass();
        assertThat(episode.openingsTold()).isEmpty();

        marksRefused = false;
        pass();

        assertThat(published).hasSize(1);
        assertThat(episode.openingsTold()).containsExactly(57L);
    }

    //a restart in the middle: what was told is in the table
    @Test
    void should_not_tell_twice_after_a_restart() {
        openingsAre("closed", "open", "closed");
        pass();

        sut = notifier(true);
        pass();

        assertThat(published).hasSize(1);
    }

    @Test
    void should_tell_nothing_when_switched_off() {
        openingsAre("open", "open", "open");
        sut = notifier(false);

        pass();

        verifyNoInteractions(repository, publisher);
    }

    //a name longer than the SDK takes, and a room this version of it does not know, would have the message refused
    @Test
    void should_keep_the_message_readable_for_an_odd_answer() {
        when(heatingClient.getRooms()).thenReturn(Mono.just(List.of(
            room("winter garden", new Opening(56L, "N".repeat(60), "open"), new Opening(57L, null, "open")))));

        pass();

        assertThat(published.getFirst()).contains("\"" + "N".repeat(50) + "\"").doesNotContain("room\":");
        assertThat(published.getLast()).contains("\"Opening sensor 57\"");
        assertValid();
    }

    @Test
    void should_cut_off_a_publish_that_never_ends() {
        openingsAre("closed", "open", "closed");
        when(publisher.publishHousehold(anyString())).thenReturn(Mono.never());

        StepVerifier.withVirtualTime(() -> sut.check())
            .expectSubscription()
            .expectNoEvent(RainOpeningNotifier.PUBLISH_TIMEOUT.minusSeconds(1))
            .thenAwait(Duration.ofSeconds(1))
            .verifyComplete();
        assertThat(episode.openingsTold()).isEmpty();
    }

    private void pass() {
        sut.check().as(StepVerifier::create).verifyComplete();
    }

    private RainOpeningNotifier notifier(final boolean enabled) {
        final RainProperties house = RainHouse.PROPERTIES;
        return new RainOpeningNotifier(repository, new RainOpenings(heatingClient, house), publisher, jsonMapper,
            new RainProperties(house.startAmount(), house.startWithin(), house.overAfter(),
                new RainProperties.Notifications(enabled), house.openings()), clock);
    }

    private void openingsAre(final String door, final String window, final String cinema) {
        when(heatingClient.getRooms()).thenReturn(Mono.just(List.of(
            room("bedroom", new Opening(56L, "Bedroom door", door), new Opening(57L, "Bedroom window main", window)),
            room("cinema", new Opening(67L, "Cinema window left", cinema)),
            room("entrance", new Opening(65L, "Entrance door", "open")))));
    }

    private static HeatingRoom room(final String name, final Opening... openings) {
        return new HeatingRoom(name, new HeatingRoom.Window(List.of(openings)));
    }

    private long marked(final long sensor) {
        if (marksRefused) {
            throw new IllegalStateException("no database");
        }
        episode = episode.toBuilder().openingsTold(Stream.concat(episode.openingsTold().stream(), Stream.of(sensor)).toList()).build();
        return 1;
    }

    //what notification-service reads: the model of the SDK, valid
    private void assertValid() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(published).isNotEmpty().allSatisfy(json -> {
                final HouseholdNotification read = jsonMapper.readValue(json, HouseholdNotification.class);
                assertThat(factory.getValidator().validate(read)).isEmpty();
                assertThat(read.getEvent()).isEqualTo(HouseholdEvent.ROOM_OPENING_OPEN_RAIN);
            });
        }
    }

    //its start was told and named no opening as open
    private static RainEpisodeEntity raining() {
        return RainEpisodeEntity.builder().id(EPISODE).since(START).lastRiseAt(START).amount(new BigDecimal("0.2"))
            .peakRate(new BigDecimal("1.2")).counter(new BigDecimal("536.5")).startedToldAt(START.plusSeconds(60))
            .openingsTold(List.of()).build();
    }
}
