package cloud.cholewa.weather.rain;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RainNotificationPollTest {

    private final RainNotifier rainNotifier = mock(RainNotifier.class);
    private final RainNotificationPoll sut = new RainNotificationPoll(rainNotifier);

    //one pass after the other (fixedDelay) - two at a time would tell the same rain twice. The bound leaves room for the
    //longest healthy pass: an end, and a start that waits for the openings
    @Test
    void should_tell_the_rain_one_pass_after_the_other() throws NoSuchMethodException {
        final Scheduled scheduled = RainNotificationPoll.class.getDeclaredMethod("poll").getAnnotation(Scheduled.class);
        final Duration longest = RainNotifier.PUBLISH_TIMEOUT.multipliedBy(2).plus(RainOpenings.LIMIT);
        final Duration bound = RainNotificationPoll.LIMIT;

        assertThat(Duration.parse(scheduled.fixedDelayString())).isEqualTo(Duration.ofSeconds(30));
        assertThat(bound).isGreaterThan(longest);
    }

    @Test
    void should_end_a_pass_that_never_completes_at_its_bound() {
        when(rainNotifier.check()).thenReturn(Mono.never());

        StepVerifier.withVirtualTime(sut::poll)
            .expectSubscription()
            .expectNoEvent(RainNotificationPoll.LIMIT.minusSeconds(1))
            .thenAwait(Duration.ofSeconds(1))
            .verifyComplete();
    }

    //Spring calls the method once and subscribes to the same Mono for every run
    @Test
    void should_build_the_pass_anew_for_every_run() {
        when(rainNotifier.check()).thenReturn(Mono.empty());

        final Mono<Void> scheduled = sut.poll();
        scheduled.as(StepVerifier::create).verifyComplete();
        scheduled.as(StepVerifier::create).verifyComplete();

        verify(rainNotifier, times(2)).check();
    }
}
