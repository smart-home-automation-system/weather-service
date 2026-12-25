package cloud.cholewa.weather.rain;

import cloud.cholewa.commons.notification.NotificationPublisher;
import cloud.cholewa.home.model.HouseholdEvent;
import cloud.cholewa.home.model.HouseholdNotification;
import cloud.cholewa.home.model.RoomName;
import cloud.cholewa.weather.config.RainProperties;
import cloud.cholewa.weather.database.model.RainEpisodeEntity;
import cloud.cholewa.weather.database.repository.RainEpisodeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A watched window or door found open while it rains (HAS-639): one {@code room opening open rain} per opening and
 * episode, told to the administrators alone by notification-service.
 * <p>
 * What is told is that it is open, never that it was opened just now: so an opening the start of the rain could not
 * name - its state unknown then, or heating-service not answering - is told once it is known to be open. One the start
 * named as open is not told again, and neither is one that was closed and opened anew in the same rain. An unknown
 * state says nothing.
 * <p>
 * The episode comes from rain_episode: one whose start was told and that goes on (a rise within
 * {@code weather.rain.over-after} - a silent station leaves an episode open). heating-service is asked only then.
 * <p>
 * Notification first, mark after, as in {@link RainNotifier}: a mark that could not be written is kept and written by
 * the next pass, before anything else is told.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RainOpeningNotifier {

    static final Duration PUBLISH_TIMEOUT = Duration.ofSeconds(20);

    private final RainEpisodeRepository rainEpisodeRepository;
    private final RainOpenings rainOpenings;
    private final NotificationPublisher notificationPublisher;
    private final JsonMapper jsonMapper;
    private final RainProperties properties;
    private final Clock clock;

    //confirmed by the broker, not in the table yet; touched by the passes only, and those come one after the other
    private final Set<Told> unmarked = new LinkedHashSet<>();

    //never signals an error; deferred - the state is read at subscription
    public Mono<Void> check() {
        return Mono.just(properties.notifications())
            .filter(RainProperties.Notifications::enabled)
            .flatMap(enabled -> tellAll())
            .doOnError(e -> log.error("An opening in the rain was not told or not marked as told, tried again with the next pass: {}", e.toString()))
            .onErrorComplete();
    }

    private Mono<Void> tellAll() {
        return markAll()
            .then(Mono.defer(this::raining))
            .flatMap(this::tellOpen);
    }

    private Mono<Void> markAll() {
        return Flux.defer(() -> Flux.fromIterable(List.copyOf(unmarked))).concatMap(this::mark).then();
    }

    private Mono<RainEpisodeEntity> raining() {
        return rainEpisodeRepository.findRaining(clock.instant().minus(properties.overAfter()));
    }

    private Mono<Void> tellOpen(final RainEpisodeEntity episode) {
        return rainOpenings.findOpen()
            .flatMapIterable(open -> open)
            .filter(opening -> !episode.openingsTold().contains(opening.sensor()))
            .concatMap(opening -> tell(episode.id(), opening))
            .then();
    }

    private Mono<Void> tell(final long episodeId, final WatchedOpening opening) {
        return publish(notification(opening))
            .then(Mono.fromSupplier(() -> told(episodeId, opening.sensor())))
            .flatMap(this::mark);
    }

    private HouseholdNotification notification(final WatchedOpening opening) {
        return HouseholdNotification.builder()
            .event(HouseholdEvent.ROOM_OPENING_OPEN_RAIN)
            .subject(opening.name().substring(0, Math.min(opening.name().length(), RainOpenings.MAX_LENGTH)))
            .deviceId(opening.sensor())
            .occurredAt(LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.SECONDS), clock.getZone()))
            .reminder(0)
            .room(roomOf(opening))
            .build();
    }

    //null for a room this version of the SDK does not know: the message goes out without it
    private static RoomName roomOf(final WatchedOpening opening) {
        return Arrays.stream(RoomName.values())
            .filter(room -> room.getValue().equals(opening.room()))
            .findFirst()
            .orElse(null);
    }

    private Mono<Void> publish(final HouseholdNotification notification) {
        return Mono.fromCallable(() -> jsonMapper.writeValueAsString(notification))
            .flatMap(notificationPublisher::publishHousehold)
            .timeout(PUBLISH_TIMEOUT);
    }

    private Told told(final long episodeId, final long sensor) {
        final Told told = new Told(episodeId, sensor);
        unmarked.add(told);
        return told;
    }

    private Mono<Void> mark(final Told told) {
        return rainEpisodeRepository.markOpeningTold(told.episodeId(), told.sensor())
            .doOnNext(rows -> unmarked.remove(told))
            .then();
    }

    private record Told(long episodeId, long sensor) {
    }
}
