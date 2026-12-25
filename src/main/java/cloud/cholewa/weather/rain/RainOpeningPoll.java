package cloud.cholewa.weather.rain;

import cloud.cholewa.commons.scheduling.ScheduledPass;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;

//The openings opened while it rains (HAS-639) - a task of its own beside RainNotificationPoll: a heating-service that
//does not answer must not hold up the start or the end of the rain. fixedDelay: the passes come one after the other,
//RainOpeningNotifier depends on it. Not configurable
@Component
@RequiredArgsConstructor
public class RainOpeningPoll {

    static final String POLL_INTERVAL = "PT1M";

    //a pass ends at the first message the broker does not take (20 s) - one beyond this is hung and ends there
    static final Duration LIMIT = Duration.ofMinutes(2);

    private final RainOpeningNotifier rainOpeningNotifier;

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = POLL_INTERVAL)
    Mono<Void> poll() {
        return ScheduledPass.bounded("openings in the rain", LIMIT, rainOpeningNotifier::check);
    }
}
