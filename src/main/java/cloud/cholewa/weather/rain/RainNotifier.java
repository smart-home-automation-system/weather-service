package cloud.cholewa.weather.rain;

import cloud.cholewa.commons.notification.NotificationPublisher;
import cloud.cholewa.home.model.HouseholdEvent;
import cloud.cholewa.home.model.HouseholdNotification;
import cloud.cholewa.weather.config.RainProperties;
import cloud.cholewa.weather.database.model.RainEpisodeEntity;
import cloud.cholewa.weather.database.repository.RainEpisodeRepository;
import cloud.cholewa.weather.model.Station;
import cloud.cholewa.weather.station.WeatherStation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The start and the end of a rain told in the {@code household} category (HAS-638), each once: {@code rain started}
 * with the watched openings that are not closed, {@code rain over} with the amount. Who gets them - the administrators
 * alone, never by SMS - is decided by notification-service.
 * <p>
 * What there is to tell is read from rain_episode, as RainWatch stored it: a start while its rain goes on (a rise
 * within {@code weather.rain.over-after}), an end when its start was told and it is less than {@link #OVER_TOLD_WITHIN}
 * old. So neither the episodes from before V8 nor a rain that nobody was told of in time is told afterwards. The oldest
 * first, and nothing past one that failed: the end of a rain replaces the message of its start on a phone, and one told
 * late would replace the start of the next rain.
 * <p>
 * Notification first, mark after: only the confirm of the broker counts. A mark that could not be written is kept and
 * written by the next pass, before anything else is told. The start is marked together with the openings it named as open
 * (V9): RainOpeningNotifier tells the others.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RainNotifier {

    static final Duration PUBLISH_TIMEOUT = Duration.ofSeconds(20);

    //the message names the hour of the end alone
    static final Duration OVER_TOLD_WITHIN = Duration.ofHours(24);

    private final RainEpisodeRepository rainEpisodeRepository;
    private final RainOpenings rainOpenings;
    private final WeatherStation weatherStation;
    private final NotificationPublisher notificationPublisher;
    private final JsonMapper jsonMapper;
    private final RainProperties properties;
    private final Clock clock;

    //confirmed by the broker, not in the table yet; touched by the passes only, and those come one after the other
    private final Set<Told> unmarked = new LinkedHashSet<>();

    //never signals an error; deferred - the state is read at subscription
    public Mono<Void> check() {
        return Mono.defer(() -> Mono.justOrEmpty(weatherStation.station()))
            .filter(station -> properties.notifications().enabled())
            .flatMap(this::tellAll)
            .doOnError(e -> log.error("The rain was not told or not marked as told, tried again with the next pass: {}", e.toString()))
            .onErrorComplete();
    }

    private Mono<Void> tellAll(final Station station) {
        return markAll()
            .then(Mono.defer(this::toTell))
            .flatMapIterable(episodes -> episodes)
            .concatMap(episode -> tell(station, episode))
            .then();
    }

    private Mono<Void> markAll() {
        return Flux.fromIterable(List.copyOf(unmarked)).concatMap(this::mark).then();
    }

    //as a list: the connection goes back to the pool before the openings are waited for
    private Mono<List<RainEpisodeEntity>> toTell() {
        final Instant now = clock.instant();
        return rainEpisodeRepository.findToTell(now.minus(properties.overAfter()), now.minus(OVER_TOLD_WITHIN)).collectList();
    }

    private Mono<Void> tell(final Station station, final RainEpisodeEntity episode) {
        return message(station, episode).flatMap(message -> tell(episode, message));
    }

    private Mono<Void> tell(final RainEpisodeEntity episode, final Message message) {
        return publish(message.notification())
            .then(Mono.fromSupplier(() -> told(episode, message)))
            .flatMap(this::mark);
    }

    private Mono<Message> message(final Station station, final RainEpisodeEntity episode) {
        return episode.isOpen()
            ? rainOpenings.read().map(openings -> new Message(started(station, episode, openings), openings.open()))
            : Mono.just(new Message(over(station, episode), List.of()));
    }

    private HouseholdNotification started(final Station station, final RainEpisodeEntity episode, final OpenOpenings openings) {
        return HouseholdNotification.builder()
            .event(HouseholdEvent.RAIN_STARTED)
            .subject(station.stationName())
            .deviceId(station.stationId())
            .occurredAt(houseTime(episode.since()))
            .reminder(0)
            .openingsKnown(openings.known())
            .devices(openings.devices())
            .build();
    }

    private HouseholdNotification over(final Station station, final RainEpisodeEntity episode) {
        return HouseholdNotification.builder()
            .event(HouseholdEvent.RAIN_OVER)
            .subject(station.stationName())
            .deviceId(station.stationId())
            .occurredAt(houseTime(episode.endedAt()))
            .openSince(houseTime(episode.since()))
            .reminder(0)
            .rainfall(episode.amount().doubleValue())
            .build();
    }

    private Mono<Void> publish(final HouseholdNotification notification) {
        return Mono.fromCallable(() -> jsonMapper.writeValueAsString(notification))
            .flatMap(notificationPublisher::publishHousehold)
            .timeout(PUBLISH_TIMEOUT);
    }

    private Told told(final RainEpisodeEntity episode, final Message message) {
        final Told told = new Told(episode.id(), episode.isOpen(), clock.instant(), message.open());
        unmarked.add(told);
        return told;
    }

    private Mono<Void> mark(final Told told) {
        return markIn(told)
            .doOnNext(rows -> unmarked.remove(told))
            .then();
    }

    private Mono<Long> markIn(final Told told) {
        return told.start()
            ? rainEpisodeRepository.markStartedTold(told.episodeId(), told.at(), told.open().toArray(Long[]::new))
            : rainEpisodeRepository.markOverTold(told.episodeId(), told.at());
    }

    private LocalDateTime houseTime(final Instant at) {
        return LocalDateTime.ofInstant(at.truncatedTo(ChronoUnit.SECONDS), clock.getZone());
    }

    //open - the sensors a start names as open
    private record Message(HouseholdNotification notification, List<Long> open) {
    }

    private record Told(long episodeId, boolean start, Instant at, List<Long> open) {
    }
}
