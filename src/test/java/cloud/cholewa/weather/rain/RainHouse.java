package cloud.cholewa.weather.rain;

import cloud.cholewa.weather.config.MonitorProperties;
import cloud.cholewa.weather.config.RainProperties;
import cloud.cholewa.weather.database.model.RainEpisodeEntity;
import cloud.cholewa.weather.database.repository.RainCounterRepository;
import cloud.cholewa.weather.database.repository.RainCounterRepository.CounterRow;
import cloud.cholewa.weather.database.repository.RainEpisodeRepository;
import cloud.cholewa.weather.model.Metric;
import cloud.cholewa.weather.model.Reading;
import cloud.cholewa.weather.model.Station;
import cloud.cholewa.weather.reading.CurrentWeather;
import cloud.cholewa.weather.station.WeatherStation;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

//The service around the rain without a database: the real CurrentWeather and RainWatch, the two tables in lists. A
//restart is a new CurrentWeather and a new RainWatch over the same tables
class RainHouse {

    static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");
    static final RainProperties PROPERTIES =
        new RainProperties(new BigDecimal("0.2"), Duration.ofMinutes(15), Duration.ofMinutes(30),
            new RainProperties.Notifications(true), new RainProperties.Openings(List.of(56L, 57L, 67L)));

    final HouseClock clock = new HouseClock();
    final List<CounterRow> rows = new ArrayList<>();
    final TreeMap<Instant, RainEpisodeEntity> episodes = new TreeMap<>();
    int writes;
    boolean databaseAway;

    private final RainCounterRepository counterRepository = mock(RainCounterRepository.class);
    private final RainEpisodeRepository episodeRepository = mock(RainEpisodeRepository.class);
    final WeatherStation weatherStation = mock(WeatherStation.class);
    CurrentWeather currentWeather;
    RainWatch watch;
    RainQuery query;

    RainHouse() {
        stationIs("08:b9:5f:d1:e6:71");
        when(counterRepository.findFrom(any())).thenAnswer(invocation -> Flux.defer(() -> databaseAway
            ? Flux.error(new IllegalStateException("no database"))
            : Flux.fromIterable(List.copyOf(rowsFrom(invocation.getArgument(0))))));
        when(episodeRepository.findFirstByOrderBySinceDesc()).thenAnswer(invocation -> Mono.fromSupplier(() ->
            episodes.isEmpty() ? null : episodes.lastEntry().getValue()));
        when(episodeRepository.store(any(RainEpisodeEntity.class))).thenAnswer(invocation -> Mono.fromCallable(() -> stored(invocation.getArgument(0))));
        restart();
    }

    void stationIs(final String address) {
        when(weatherStation.station()).thenReturn(Optional.of(new Station(55, "Weather station", address, 54, "shellyplugsg3-28372f2f0460", "localhost")));
    }

    void restart() {
        currentWeather = new CurrentWeather(clock);
        watch = new RainWatch(currentWeather, weatherStation, counterRepository, episodeRepository, PROPERTIES, clock);
        query = new RainQuery(watch, currentWeather, new MonitorProperties(Duration.ofMinutes(30), Duration.ofHours(1)), clock);
    }

    //the station measures: the counter at this time, then the pass of the minute
    void measured(final String at, final String mm) {
        measured(LocalDateTime.parse(at).atZone(ZONE).toInstant(), new BigDecimal(mm));
    }

    void measured(final Instant at, final BigDecimal mm) {
        clock.now = at;
        currentWeather.seed(Metric.PRECIPITATION, Reading.number(mm, at));
        pass();
        rows.add(new CounterRow(LocalDateTime.ofInstant(at, ZONE), mm));
    }

    //a row of the time the service was away, or before it knew the rain
    void stored(final String at, final String mm) {
        rows.add(new CounterRow(LocalDateTime.parse(at), new BigDecimal(mm)));
    }

    void timeIs(final String at) {
        clock.now = LocalDateTime.parse(at).atZone(ZONE).toInstant();
    }

    void pass() {
        watch.check().as(StepVerifier::create).verifyComplete();
    }

    //"since - ended: amount", open without an end
    List<String> told() {
        return episodes.values().stream()
            .map(episode -> "%s - %s: %s".formatted(time(episode.since()), episode.isOpen() ? "" : time(episode.endedAt()), episode.amount()))
            .toList();
    }

    private static String time(final Instant at) {
        return LocalDateTime.ofInstant(at, ZONE).toLocalTime().toString();
    }

    private List<CounterRow> rowsFrom(final LocalDateTime from) {
        return rows.stream().filter(row -> !row.measuredAt().isBefore(from)).toList();
    }

    //as V7 does it: one row per since, one of them open
    private long stored(final RainEpisodeEntity episode) {
        if (databaseAway) {
            throw new IllegalStateException("no database");
        }
        episodes.put(episode.since(), episode);
        writes++;
        if (episodes.values().stream().filter(RainEpisodeEntity::isOpen).count() > 1) {
            throw new IllegalStateException("rain_episode_one_open_uq");
        }
        return 1;
    }

    static final class HouseClock extends Clock {

        Instant now = Instant.EPOCH;

        @Override
        public ZoneId getZone() {
            return ZONE;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
