package cloud.cholewa.weather.rain;

import cloud.cholewa.commons.scheduling.ScheduledPass;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;

//The start and the end of the rain told (HAS-638) - a task of its own, not the end of RainPoll: the start waits up to
//30 s for the openings, and neither that nor a broker that does not answer may hold up the judgement of the rain.
//fixedDelay: the passes come one after the other, RainNotifier depends on it. Not configurable
@Component
@RequiredArgsConstructor
public class RainNotificationPoll {

    static final String POLL_INTERVAL = "PT30S";

    //an end and a start in one pass (20 s, 30 + 20 s) with their queries - a pass beyond it is hung and ends there
    static final Duration LIMIT = Duration.ofMinutes(2);

    private final RainNotifier rainNotifier;

    @Scheduled(initialDelayString = "PT45S", fixedDelayString = POLL_INTERVAL)
    Mono<Void> poll() {
        return ScheduledPass.bounded("rain notifications", LIMIT, rainNotifier::check);
    }
}
