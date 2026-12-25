package cloud.cholewa.weather.rain;

import cloud.cholewa.weather.opening.HeatingCallException;
import cloud.cholewa.weather.opening.HeatingClient;
import cloud.cholewa.weather.opening.HeatingRoom;
import cloud.cholewa.weather.opening.HeatingRoom.Opening;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

//The watched openings are 56, 57 and 67 (RainHouse.PROPERTIES)
class RainOpeningsTest {

    private final HeatingClient heatingClient = mock(HeatingClient.class);
    private final RainOpenings sut = new RainOpenings(heatingClient, RainHouse.PROPERTIES);

    //one item as notification-service reads it: "<registry name>: <room>"; an opening nobody watches is left out
    @Test
    void should_name_the_open_openings_with_their_rooms() {
        roomsAre(
            room("bedroom", opening(56, "Bedroom door", "closed"), opening(57, "Bedroom window main", "open")),
            room("cinema", opening(67, "Cinema window left", "open")),
            room("entrance", opening(65, "Entrance door", "open")));

        assertRead(true, "Bedroom window main: bedroom", "Cinema window left: cinema");
    }

    //only the ones open for certain count as told: one named with (?) is told once it is known to be open (HAS-639)
    @Test
    void should_tell_the_open_openings_apart_from_the_unknown_ones() {
        roomsAre(room("bedroom", opening(56, "Bedroom door", "unknown"), opening(57, "Bedroom window main", "open")));

        sut.read().as(StepVerifier::create)
            .assertNext(read -> assertThat(read.open()).containsExactly(57L))
            .verifyComplete();
    }

    //while it rains: asked once, an answer that says nothing of the windows is no answer - never "none is open"
    @Test
    void should_find_the_open_openings_only_in_an_answer_that_lists_them() {
        roomsAre(room("bedroom", opening(56, "Bedroom door", "closed")));
        sut.findOpen().as(StepVerifier::create).expectNext(List.of()).verifyComplete();

        roomsAre(room("entrance", opening(65, "Entrance door", "open")));
        sut.findOpen().as(StepVerifier::create).verifyComplete();

        when(heatingClient.getRooms()).thenReturn(Mono.error(new HeatingCallException("heating-service answered 503")));
        sut.findOpen().as(StepVerifier::create).verifyComplete();
    }

    @Test
    void should_name_nothing_when_all_are_closed() {
        roomsAre(
            room("bedroom", opening(56, "Bedroom door", "closed"), opening(57, "Bedroom window main", "closed")),
            room("cinema", opening(67, "Cinema window left", "closed")));

        assertRead(true);
    }

    //unknown, a word this version does not know, no state at all: none of them is closed
    @Test
    void should_never_take_a_state_that_is_not_known_for_closed() {
        roomsAre(
            room("bedroom", opening(56, "Bedroom door", "unknown"), opening(57, "Bedroom window main", "tilted")),
            room("cinema", opening(67, "Cinema window left", null)));

        assertRead(true, "Bedroom door: bedroom (?)", "Bedroom window main: bedroom (?)", "Cinema window left: cinema (?)");
    }

    //a sensor switched off in the registry is not listed: nothing says its name, and it is not closed for that
    @Test
    void should_name_a_sensor_heating_service_does_not_list_by_its_id() {
        roomsAre(
            new HeatingRoom("loft", null),
            room("bedroom", opening(56, "Bedroom door", "closed"), opening(57, null, "open")));

        assertRead(true, "Opening sensor 57: bedroom", "Opening sensor 67 (?)");
    }

    @Test
    void should_leave_out_an_opening_without_an_id() {
        roomsAre(room("bedroom", new Opening(null, "Bedroom door", "open"), opening(56, "Bedroom door", "closed"),
            opening(57, "Bedroom window main", "open"), opening(67, "Cinema window left", "closed")));

        assertRead(true, "Bedroom window main: bedroom");
    }

    //the name gives way, never the room or the mark: the SDK takes 50 characters
    @Test
    void should_shorten_a_name_too_long_for_the_message() {
        roomsAre(room("bathroom up", opening(56, "N".repeat(50), "unknown"), opening(57, "N".repeat(37), "open"),
            opening(67, "x", "closed")));

        assertRead(true, "N".repeat(33) + ": bathroom up (?)", "N".repeat(37) + ": bathroom up");
    }

    @Test
    void should_ask_again_until_heating_service_answers() {
        final AtomicInteger asked = new AtomicInteger();
        when(heatingClient.getRooms()).thenReturn(Mono.defer(() -> asked.incrementAndGet() < 3
            ? Mono.error(new HeatingCallException("heating-service answered 503"))
            : Mono.just(List.of(room("bedroom", opening(56, "Bedroom door", "closed"), opening(57, "Window", "closed"),
                opening(67, "Window", "closed"))))));

        StepVerifier.withVirtualTime(sut::read)
            .expectSubscription()
            .expectNoEvent(RainOpenings.RETRY_AFTER.multipliedBy(2).minusSeconds(1))
            .thenAwait(Duration.ofSeconds(1))
            .expectNext(new OpenOpenings(true, List.of(), List.of()))
            .verifyComplete();
    }

    //the rain is told after 30 s whatever heating-service does: it fails, or it never answers
    @Test
    void should_give_up_after_half_a_minute_of_failures() {
        when(heatingClient.getRooms()).thenReturn(Mono.error(new HeatingCallException("heating-service answered 503")));
        assertUnreadableAfterTheLimit();
    }

    @Test
    void should_give_up_after_half_a_minute_without_an_answer() {
        when(heatingClient.getRooms()).thenReturn(Mono.never());
        assertUnreadableAfterTheLimit();
    }

    //an empty house, or one without any of them: a read that says nothing of the windows, never "all closed"
    @Test
    void should_take_an_answer_without_a_watched_opening_for_no_answer() {
        roomsAre(room("entrance", opening(65, "Entrance door", "closed")));
        assertUnreadableAfterTheLimit();
    }

    private void assertUnreadableAfterTheLimit() {
        StepVerifier.withVirtualTime(sut::read)
            .expectSubscription()
            .expectNoEvent(Duration.ofSeconds(29))
            .thenAwait(Duration.ofSeconds(1))
            .expectNext(new OpenOpenings(false, List.of(), List.of()))
            .verifyComplete();
    }

    private void assertRead(final boolean known, final String... devices) {
        sut.read().as(StepVerifier::create)
            .assertNext(read -> {
                assertThat(read.known()).isEqualTo(known);
                assertThat(read.devices()).containsExactly(devices).allSatisfy(device -> assertThat(device).hasSizeLessThanOrEqualTo(50));
            })
            .verifyComplete();
    }

    private void roomsAre(final HeatingRoom... rooms) {
        when(heatingClient.getRooms()).thenReturn(Mono.just(List.of(rooms)));
    }

    private static HeatingRoom room(final String name, final Opening... openings) {
        return new HeatingRoom(name, new HeatingRoom.Window(List.of(openings)));
    }

    private static Opening opening(final long id, final String name, final String state) {
        return new Opening(id, name, state);
    }
}
