package cloud.cholewa.weather.rain;

import cloud.cholewa.commons.scheduling.ScheduledPass;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;

//The rain judged once a minute (HAS-632) - not configurable: weather_reading has a row a minute, and the rises read
//back from it after a restart have to be the ones a running service sees; an open episode is written at most that
//often. fixedDelay: the passes come one after the other, RainWatch depends on it. The first one waits for the first
//read of the gateway. RainWatch.check is deferred inside, since Spring subscribes again to the same Mono for every
//run. Scheduling is off under the test profile
@Component
@RequiredArgsConstructor
public class RainPoll {

    static final String POLL_INTERVAL = "PT1M";

    //a read or two at the start, one write of a pass - a pass beyond 50 s is hung and ends there; what it did not
    //store stays for the next one
    static final Duration LIMIT = Duration.ofSeconds(50);

    private final RainWatch rainWatch;

    @Scheduled(initialDelayString = "PT20S", fixedDelayString = POLL_INTERVAL)
    Mono<Void> poll() {
        return ScheduledPass.bounded("rain poll", LIMIT, rainWatch::check);
    }
}
