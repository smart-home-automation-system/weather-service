package cloud.cholewa.weather.rain;

import cloud.cholewa.weather.config.RainProperties;
import cloud.cholewa.weather.database.model.RainEpisodeEntity;
import cloud.cholewa.weather.database.repository.RainCounterRepository;
import cloud.cholewa.weather.database.repository.RainCounterRepository.CounterRow;
import cloud.cholewa.weather.database.repository.RainEpisodeRepository;
import cloud.cholewa.weather.model.Metric;
import cloud.cholewa.weather.model.Station;
import cloud.cholewa.weather.reading.CurrentWeather;
import cloud.cholewa.weather.station.WeatherStation;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The rain, told from the counter of the gauge (HAS-632) - never from the {@code raining} flag of the station, which
 * says that its sensor is wet: it was on for 28 hours of fog with nothing counted.
 * <p>
 * Once a minute (RainPoll) the counter the gateway reported to CurrentWeather is compared with the one before: a difference is a rise
 * (RainGauge), the rises make the episodes (RainEpisodes), and an episode that changed is stored. The first pass reads
 * the rises of the last day back from weather_reading and the last episode from rain_episode; what rained since that
 * episode was stored is judged by the same rules, so a restart in the middle of a rain goes on with it. Nothing is
 * judged before that read: the first counter after a start would otherwise be a baseline, and the rain of the pause
 * lost.
 */
@Slf4j
@Component
public class RainWatch {

    private final CurrentWeather currentWeather;
    private final WeatherStation weatherStation;
    private final RainCounterRepository rainCounterRepository;
    private final RainEpisodeRepository rainEpisodeRepository;
    private final Clock clock;

    //touched by the passes only, and those come one after the other (fixedDelay)
    private final RainGauge gauge = new RainGauge();
    private final RainEpisodes episodes;
    private boolean restored;
    //the Bluetooth address of the station the gauge belongs to, null until one is known
    private String station;

    private final AtomicReference<RainView> view = new AtomicReference<>();

    public RainWatch(final CurrentWeather currentWeather, final WeatherStation weatherStation,
                     final RainCounterRepository rainCounterRepository, final RainEpisodeRepository rainEpisodeRepository,
                     final RainProperties properties, final Clock clock) {
        this.currentWeather = currentWeather;
        this.weatherStation = weatherStation;
        this.rainCounterRepository = rainCounterRepository;
        this.rainEpisodeRepository = rainEpisodeRepository;
        this.clock = clock;
        this.episodes = new RainEpisodes(properties);
    }

    //never signals an error; deferred - the state is read at subscription
    public Mono<Void> check() {
        return Mono.defer(this::restoreOnce)
            .then(Mono.fromRunnable(this::judge))
            .thenMany(Flux.defer(() -> Flux.fromIterable(episodes.unsaved())))
            .concatMap(this::store)
            .then()
            .doOnError(e -> log.warn("The rain could not be read or stored, tried again with the next pass: {}", e.toString()))
            .onErrorComplete();
    }

    //what the last pass knew - empty before the rises were read back, and while the gauge was never heard
    Optional<RainView> view() {
        return Optional.ofNullable(view.get());
    }

    private Mono<Void> restoreOnce() {
        if (restored) {
            return Mono.empty();
        }
        return rainCounterRepository.findFrom(LocalDateTime.now(clock).minus(RainGauge.MEMORY))
            .collectList()
            .zipWhen(rows -> latestEpisode())
            .doOnNext(read -> restore(read.getT1(), read.getT2().orElse(null)))
            .then();
    }

    private Mono<Optional<RainEpisodeEntity>> latestEpisode() {
        return rainEpisodeRepository.findFirstByOrderBySinceDesc()
            .map(Optional::of)
            .defaultIfEmpty(Optional.empty());
    }

    private void restore(final List<CounterRow> rows, final RainEpisodeEntity stored) {
        Instant last = Instant.MIN;
        for (final CounterRow row : rows) {
            last = instantAfter(last, row.measuredAt());
            gauge.observe(row.counter(), last, last, last);
        }
        episodes.restore(stored);
        episodes.missedOf(gauge.rises()).forEach(rise -> episodes.rose(rise, gauge.rateAt(rise.at())));
        restored = true;
        log.info("Rain restored from {} readings: {} rises since {}, the last episode {}",
            rows.size(), gauge.rises().size(), gauge.knownSince(), episodes.latest());
        heard();
    }

    //house time of a row as an instant: the hour the clocks go back comes twice, and the rows are in the order they
    //were stored - a time that runs backwards is the second one
    private Instant instantAfter(final Instant last, final LocalDateTime measuredAt) {
        final ZonedDateTime at = measuredAt.atZone(clock.getZone());
        return at.toInstant().isBefore(last) ? at.withLaterOffsetAtOverlap().toInstant() : at.toInstant();
    }

    private void judge() {
        //the time first: a rise that arrives in between is then newer than it, never missed by it
        final Instant heardAt = currentWeather.reportedAt().orElse(null);
        final CurrentWeather.Reported reported = currentWeather.reported(Metric.PRECIPITATION).orElse(null);
        //after the counter: one read before the station was replaced is not judged as the counter of the new one
        if (stationReplaced() || heardAt == null || reported == null) {
            return;
        }
        final BigDecimal counter = reported.reading().number();
        if (gauge.isBelow(counter)) {
            log.warn("The rain counter dropped from {} mm to {} mm (a reset or a new battery): counted from there on",
                gauge.counter(), counter);
        }
        gauge.observe(counter, notAheadOfNow(reported.reading().measuredAt()), reported.confirmedAt(), heardAt)
            .ifPresent(rise -> episodes.rose(rise, gauge.rateAt(rise.at())));
        heard();
    }

    private boolean stationReplaced() {
        final String before = station;
        station = weatherStation.station().map(Station::stationAddress).orElse(before);
        final boolean replaced = before != null && !before.equals(station);
        if (replaced) {
            log.info("Another weather station ({} instead of {}): the rain is counted from its first counter on", station, before);
            gauge.replaced();
        }
        return replaced;
    }

    //the clock of the gateway gone wrong once must not date a rise into the future
    private Instant notAheadOfNow(final Instant at) {
        final Instant now = clock.instant();
        return at.isAfter(now) ? now : at;
    }

    private void heard() {
        if (gauge.measuredAt() != null) {
            episodes.heard(gauge.measuredAt());
            view.set(new RainView(gauge.knownSince(), gauge.measuredAt(), gauge.rises(), episodes.latest()));
        }
    }

    private Mono<Long> store(final RainEpisodeEntity episode) {
        return rainEpisodeRepository.store(episode)
            .doOnNext(rows -> {
                episodes.saved(episode);
                log.info("Rain episode stored: {}", episode);
            });
    }
}
