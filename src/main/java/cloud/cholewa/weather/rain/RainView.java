package cloud.cholewa.weather.rain;

import cloud.cholewa.weather.database.model.RainEpisodeEntity;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

//What the last pass knew of the rain, in one piece: a request never sees the rises of one pass with the episode of
//another. knownSince - how far back the rises reach; measuredAt - up to when; episode - the open or the last one,
//null when there was none
record RainView(Instant knownSince, Instant measuredAt, List<Rise> rises, RainEpisodeEntity episode) {

    static final Duration RATE_WINDOW = Duration.ofMinutes(10);
    private static final BigDecimal WINDOWS_PER_HOUR = BigDecimal.valueOf(Duration.ofHours(1).dividedBy(RATE_WINDOW));

    //the mm that fell from "from" on - empty when the rises do not reach back to it, or the gauge has not been heard
    //since: 0 would be a guess then
    Optional<BigDecimal> amountFrom(final Instant from) {
        return covers(from)
            ? Optional.of(sum(rises, rise -> !rise.at().isBefore(from)))
            : Optional.empty();
    }

    //mm/h over the last ten minutes - empty when the gauge has not been heard in them
    Optional<BigDecimal> rateAt(final Instant now) {
        return covers(now.minus(RATE_WINDOW)) ? Optional.of(rate(rises, now)) : Optional.empty();
    }

    private boolean covers(final Instant from) {
        return !knownSince.isAfter(from) && measuredAt.isAfter(from);
    }

    static BigDecimal rate(final List<Rise> rises, final Instant at) {
        final Instant from = at.minus(RATE_WINDOW);
        return sum(rises, rise -> !rise.afterGap() && rise.at().isAfter(from) && !rise.at().isAfter(at))
            .multiply(WINDOWS_PER_HOUR);
    }

    private static BigDecimal sum(final List<Rise> rises, final Predicate<Rise> counted) {
        return rises.stream()
            .filter(counted)
            .map(Rise::amount)
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .setScale(1, RoundingMode.HALF_UP);
    }
}
