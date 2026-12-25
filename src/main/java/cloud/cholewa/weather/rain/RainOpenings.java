package cloud.cholewa.weather.rain;

import cloud.cholewa.weather.config.RainProperties;
import cloud.cholewa.weather.opening.HeatingCallException;
import cloud.cholewa.weather.opening.HeatingClient;
import cloud.cholewa.weather.opening.HeatingRoom;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The watched windows and doors ({@code weather.rain.openings.sensors}, registry ids), asked of heating-service: which
 * are not closed when the rain starts (HAS-638), and which are open while it goes on (HAS-639).
 * <p>
 * Only "closed" is closed and only "open" is open: when the rain starts a sensor of unknown state is named with
 * {@code (?)}, and so is one heating-service does not list (switched off in the registry, or gone from it) - by its id,
 * since nothing says its name. An answer with none of the watched sensors is no answer.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class RainOpenings {

    //the longest the start of the rain waits for the windows
    static final Duration LIMIT = Duration.ofSeconds(30);
    static final Duration RETRY_AFTER = Duration.ofSeconds(5);

    //the longest name and the longest item of the devices smart-home-sdk takes: a longer one has the whole message refused
    static final int MAX_LENGTH = 50;
    static final String UNKNOWN_STATE = " (?)";
    private static final String ROOM_SEPARATOR = ": ";

    private final HeatingClient heatingClient;
    private final RainProperties properties;

    //never signals an error
    Mono<OpenOpenings> read() {
        return watched()
            .map(this::notClosed)
            .retryWhen(Retry.fixedDelay(Long.MAX_VALUE, RETRY_AFTER)
                .doBeforeRetry(failed -> log.warn("The openings could not be read from heating-service, asked again: {}",
                    failed.failure().toString())))
            .timeout(LIMIT)
            .doOnError(e -> log.warn("The openings were not read within {}, the rain is told without them", LIMIT))
            .onErrorReturn(OpenOpenings.UNREADABLE);
    }

    //the ones that are open now, asked once; empty when they could not be read. Never signals an error
    Mono<List<WatchedOpening>> findOpen() {
        return watched()
            .map(RainOpenings::openOf)
            .doOnError(e -> log.warn("The openings could not be read while it rains, asked again with the next pass: {}", e.toString()))
            .onErrorComplete();
    }

    //the watched sensors heating-service lists, by their id
    private Mono<Map<Long, WatchedOpening>> watched() {
        return heatingClient.getRooms().map(this::listed);
    }

    private Map<Long, WatchedOpening> listed(final List<HeatingRoom> rooms) {
        final Map<Long, WatchedOpening> listed = new TreeMap<>();
        rooms.forEach(room -> room.openings().forEach(opening -> listed.put(opening.deviceId(), new WatchedOpening(opening, room.name()))));
        listed.keySet().retainAll(properties.openings().sensors());
        if (listed.isEmpty()) {
            throw new HeatingCallException("heating-service listed none of the watched openings");
        }
        return listed;
    }

    private OpenOpenings notClosed(final Map<Long, WatchedOpening> listed) {
        final List<Long> watched = properties.openings().sensors();
        final List<Long> missing = watched.stream().filter(id -> !listed.containsKey(id)).toList();
        if (!missing.isEmpty()) {
            log.warn("heating-service does not list the watched opening sensors {} - their state is unknown", missing);
        }
        return new OpenOpenings(true,
            watched.stream().map(id -> told(id, listed.get(id))).filter(Objects::nonNull).toList(),
            openOf(listed).stream().map(WatchedOpening::sensor).toList());
    }

    private static List<WatchedOpening> openOf(final Map<Long, WatchedOpening> listed) {
        return listed.values().stream().filter(WatchedOpening::isOpen).toList();
    }

    //null for a closed one
    private static String told(final long id, final WatchedOpening found) {
        if (found == null) {
            return WatchedOpening.nameOf(id) + UNKNOWN_STATE;
        }
        if (found.isClosed()) {
            return null;
        }
        final String end = (found.room() == null ? "" : ROOM_SEPARATOR + found.room()) + (found.isOpen() ? "" : UNKNOWN_STATE);
        return found.name().substring(0, Math.min(found.name().length(), MAX_LENGTH - end.length())) + end;
    }
}
