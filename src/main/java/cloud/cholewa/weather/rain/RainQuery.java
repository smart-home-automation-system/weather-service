package cloud.cholewa.weather.rain;

import cloud.cholewa.weather.api.model.RainReply;
import cloud.cholewa.weather.config.MonitorProperties;
import cloud.cholewa.weather.database.model.RainEpisodeEntity;
import cloud.cholewa.weather.model.Metric;
import cloud.cholewa.weather.model.RainIntensity;
import cloud.cholewa.weather.reading.CurrentWeather;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

//GET /home/weather/rain from memory: what the last pass of RainWatch knew, by the time of the request. What is not
//known is null and left out of the answer - a gauge silent for weather.monitor.silent-after does not say "no rain".
//Times go out as house time without an offset, to the second
@Service
@RequiredArgsConstructor
public class RainQuery {

    private final RainWatch rainWatch;
    private final CurrentWeather currentWeather;
    private final MonitorProperties monitorProperties;
    private final Clock clock;

    public RainReply rain() {
        final Instant now = clock.instant();
        final RainReply.RainReplyBuilder reply = RainReply.builder().sensorWet(sensorWet(now));
        rainWatch.view().ifPresent(view -> fill(reply, view, now));
        return reply.build();
    }

    private void fill(final RainReply.RainReplyBuilder reply, final RainView view, final Instant now) {
        final boolean stale = isOld(view.measuredAt(), now);
        final RainEpisodeEntity episode = view.episode();
        if (!stale) {
            reply.raining(episode != null && episode.isOpen());
        }
        if (episode != null) {
            reply.since(houseTime(episode.since()))
                .lastRiseAt(houseTime(episode.lastRiseAt()))
                .endedAt(episode.isOpen() ? null : houseTime(episode.endedAt()))
                .amount(episode.amount());
        }
        view.rateAt(now).ifPresent(rate -> reply.rate(rate).intensity(RainIntensity.of(rate)));
        reply.lastHour(view.amountFrom(now.minus(1, ChronoUnit.HOURS)).orElse(null))
            .last24Hours(view.amountFrom(now.minus(24, ChronoUnit.HOURS)).orElse(null))
            .today(view.amountFrom(LocalDate.now(clock).atStartOfDay(clock.getZone()).toInstant()).orElse(null))
            .measuredAt(houseTime(view.measuredAt()))
            .stale(stale);
    }

    private Boolean sensorWet(final Instant now) {
        return currentWeather.reported(Metric.RAIN)
            .filter(reported -> !isOld(reported.confirmedAt(), now))
            .map(reported -> reported.reading().flag())
            .orElse(null);
    }

    private boolean isOld(final Instant at, final Instant now) {
        return !at.plus(monitorProperties.silentAfter()).isAfter(now);
    }

    private LocalDateTime houseTime(final Instant at) {
        return LocalDateTime.ofInstant(at.truncatedTo(ChronoUnit.SECONDS), clock.getZone());
    }
}
