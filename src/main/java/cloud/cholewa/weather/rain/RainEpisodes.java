package cloud.cholewa.weather.rain;

import cloud.cholewa.weather.config.RainProperties;
import cloud.cholewa.weather.database.model.RainEpisodeEntity;
import lombok.RequiredArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

//The rises of the gauge as episodes of rain: start-amount within start-within opens one, dated by the first rise of
//that window; over-after without a rise closes it, dated by the last rise. A silent station closes nothing - the
//time is the one the gauge was heard at, never the clock.
//What changed since it was stored is kept until it is stored, oldest first: an episode is closed in the table before
//the next one is opened there. Used by the passes of RainWatch alone, one at a time
@RequiredArgsConstructor
class RainEpisodes {

    private final RainProperties properties;

    //the open episode or the last one, null when there was none
    private RainEpisodeEntity latest;
    //the rises since the last episode that are not enough for a new one yet
    private final Deque<Rise> before = new ArrayDeque<>();
    private final Map<Instant, RainEpisodeEntity> unsaved = new LinkedHashMap<>();

    void restore(final RainEpisodeEntity stored) {
        latest = stored;
    }

    //of the rises read back after a start, the ones the stored episode does not have: from its last rise on and above
    //the counter it knew - the row of that last rise may hold more than the episode did
    List<Rise> missedOf(final List<Rise> rises) {
        if (latest == null) {
            return rises;
        }
        return rises.stream()
            .filter(rise -> !rise.at().isBefore(latest.lastRiseAt()) && rise.counter().compareTo(latest.counter()) > 0)
            .map(this::withoutTheCounted)
            .toList();
    }

    private Rise withoutTheCounted(final Rise rise) {
        return new Rise(rise.at(), rise.amount().min(rise.counter().subtract(latest.counter())), rise.counter(), rise.afterGap());
    }

    //rate - the one at the time of this rise
    void rose(final Rise rise, final BigDecimal rate) {
        heard(rise.at());
        if (isOpen()) {
            change(latest.toBuilder()
                .lastRiseAt(rise.at())
                .amount(latest.amount().add(rise.amount()))
                .peakRate(latest.peakRate().max(rate))
                .counter(rise.counter())
                .build());
        } else {
            before.addLast(rise);
            openWhenEnough(rise, rate);
        }
    }

    //the gauge heard at this time, with every rise up to it already told
    void heard(final Instant at) {
        if (isOpen() && !at.isBefore(latest.lastRiseAt().plus(properties.overAfter()))) {
            change(latest.toBuilder().endedAt(latest.lastRiseAt()).build());
        }
    }

    RainEpisodeEntity latest() {
        return latest;
    }

    List<RainEpisodeEntity> unsaved() {
        return List.copyOf(unsaved.values());
    }

    void saved(final RainEpisodeEntity episode) {
        unsaved.remove(episode.since(), episode);
    }

    private void openWhenEnough(final Rise rise, final BigDecimal rate) {
        final Instant from = rise.at().minus(properties.startWithin());
        while (before.getFirst().at().isBefore(from)) {
            before.removeFirst();
        }
        final BigDecimal amount = before.stream().map(Rise::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (amount.compareTo(properties.startAmount()) >= 0) {
            change(RainEpisodeEntity.builder()
                .since(before.getFirst().at())
                .lastRiseAt(rise.at())
                .amount(amount)
                .peakRate(rate)
                .counter(rise.counter())
                .build());
            before.clear();
        }
    }

    private boolean isOpen() {
        return latest != null && latest.isOpen();
    }

    private void change(final RainEpisodeEntity episode) {
        latest = episode;
        unsaved.put(episode.since(), episode);
    }
}
