package cloud.cholewa.weather.rain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

//The rises of the rain counter of the last day, in memory. The counter is a running total nobody resets, so the rain
//is the difference of two readings. A counter lower than before - a reset, the wrap of its 16 bits, a new battery -
//is a new baseline: what fell around it is not known and never a negative amount.
//Used by the passes of RainWatch alone, one at a time; what a request reads is the RainView of the last pass
class RainGauge {

    //the longest time asked for is "today", 25 hours the day the summer time ends
    static final Duration MEMORY = Duration.ofHours(26);

    //a rise after a longer silence of the gauge has no time of its own. The gateway is read every five minutes and
    //confirms a counter that stands still, so two lost reads in a row are a silence
    static final Duration GAP = Duration.ofMinutes(10);

    private final Deque<Rise> rises = new ArrayDeque<>();
    private BigDecimal counter;
    private Instant knownSince;
    private Instant confirmedAt;
    private Instant measuredAt;

    //counter - the value the gauge holds, reached at risenAt and seen again up to confirmed; heard - the station heard
    //at all: the gateway publishes a change at once, so a counter without one stood still until then.
    //The rise, when it is one
    Optional<Rise> observe(final BigDecimal value, final Instant risenAt, final Instant confirmed, final Instant heard) {
        final Optional<Rise> rise = counter == null || value.compareTo(counter) <= 0
            ? Optional.empty()
            : Optional.of(new Rise(notBeforeTheLast(risenAt), value.subtract(counter), value,
                risenAt.isAfter(confirmedAt.plus(GAP))));
        if (counter == null) {
            knownSince = risenAt;
        }
        counter = value;
        confirmedAt = later(confirmedAt, confirmed);
        measuredAt = later(later(measuredAt, heard), confirmed);
        rise.ifPresent(rises::addLast);
        forget(measuredAt.minus(MEMORY));
        return rise;
    }

    //another station: its counter has nothing to do with the last one, so the next reading is a baseline
    void replaced() {
        counter = null;
    }

    boolean isBelow(final BigDecimal value) {
        return counter != null && value.compareTo(counter) < 0;
    }

    BigDecimal counter() {
        return counter;
    }

    //null until the first reading
    Instant measuredAt() {
        return measuredAt;
    }

    Instant knownSince() {
        return knownSince;
    }

    List<Rise> rises() {
        return List.copyOf(rises);
    }

    BigDecimal rateAt(final Instant at) {
        return RainView.rate(rises(), at);
    }

    //the rises stand in the order of their times: a row restored is dated by the newest metric in it, up to a minute
    //after the counter of the next one may have moved
    private Instant notBeforeTheLast(final Instant at) {
        return rises.isEmpty() ? at : later(rises.getLast().at(), at);
    }

    private void forget(final Instant before) {
        while (!rises.isEmpty() && rises.getFirst().at().isBefore(before)) {
            rises.removeFirst();
        }
        if (knownSince.isBefore(before)) {
            knownSince = before;
        }
    }

    private static Instant later(final Instant held, final Instant next) {
        return held == null || next.isAfter(held) ? next : held;
    }
}
