package cloud.cholewa.weather.rain;

import cloud.cholewa.weather.config.RainProperties;
import cloud.cholewa.weather.opening.HeatingCallException;
import cloud.cholewa.weather.opening.HeatingClient;
import cloud.cholewa.weather.opening.HeatingRoom;
import cloud.cholewa.weather.opening.HeatingRoom.Opening;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Which of the watched windows and doors ({@code weather.rain.openings.sensors}, registry ids) are not closed, asked of
 * heating-service when the rain starts (HAS-638).
 * <p>
 * Only "closed" is closed: a sensor of unknown state is named with {@code (?)}, and so is one heating-service does not
 * list (switched off in the registry, or gone from it) - by its id, since nothing says its name. An answer with none of
 * the watched sensors is no answer.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class RainOpenings {

    //the longest the start of the rain waits for the windows
    static final Duration LIMIT = Duration.ofSeconds(30);
    static final Duration RETRY_AFTER = Duration.ofSeconds(5);

    //the longest item of the devices smart-home-sdk takes: a longer one has the whole message refused
    static final int MAX_LENGTH = 50;
    static final String UNKNOWN_STATE = " (?)";
    private static final String ROOM_SEPARATOR = ": ";

    private final HeatingClient heatingClient;
    private final RainProperties properties;

    //never signals an error
    Mono<OpenOpenings> read() {
        return heatingClient.getRooms()
            .map(this::notClosed)
            .retryWhen(Retry.fixedDelay(Long.MAX_VALUE, RETRY_AFTER)
                .doBeforeRetry(failed -> log.warn("The openings could not be read from heating-service, asked again: {}",
                    failed.failure().toString())))
            .timeout(LIMIT)
            .doOnError(e -> log.warn("The openings were not read within {}, the rain is told without them", LIMIT))
            .onErrorReturn(OpenOpenings.UNREADABLE);
    }

    private OpenOpenings notClosed(final List<HeatingRoom> rooms) {
        final Map<Long, Found> listed = new HashMap<>();
        rooms.forEach(room -> room.openings().forEach(opening -> listed.put(opening.deviceId(), new Found(opening, room.name()))));
        final List<Long> watched = properties.openings().sensors();
        final List<Long> missing = watched.stream().filter(id -> !listed.containsKey(id)).toList();
        if (missing.size() == watched.size()) {
            throw new HeatingCallException("heating-service listed none of the watched openings");
        }
        if (!missing.isEmpty()) {
            log.warn("heating-service does not list the watched opening sensors {} - their state is unknown", missing);
        }
        return new OpenOpenings(true, watched.stream().map(id -> told(id, listed.get(id))).filter(Objects::nonNull).toList());
    }

    //null for a closed one
    private static String told(final long id, final Found found) {
        if (found == null) {
            return "Opening sensor " + id + UNKNOWN_STATE;
        }
        if (found.opening().isClosed()) {
            return null;
        }
        final String name = found.opening().name() == null ? "Opening sensor " + id : found.opening().name();
        final String end = (found.room() == null ? "" : ROOM_SEPARATOR + found.room())
            + (found.opening().isOpen() ? "" : UNKNOWN_STATE);
        return name.substring(0, Math.min(name.length(), MAX_LENGTH - end.length())) + end;
    }

    private record Found(Opening opening, String room) {
    }
}
