package cloud.cholewa.weather.api.model;

import cloud.cholewa.weather.model.RainIntensity;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * {@code GET /home/weather/rain} (HAS-632): the rain by the counter of the gauge. What is not known is left out -
 * never 0 or false. Amounts in mm, times are house time without an offset.<br>
 * {@code raining} - an episode of rain is open; absent while {@code stale}.<br>
 * {@code since}, {@code lastRiseAt}, {@code amount} - the open episode, or the last one; absent when there was none.<br>
 * {@code endedAt} - the last rise of an episode that is over; absent while it is open.<br>
 * {@code rate} - mm/h over the last ten minutes, {@code intensity} its name; 0 and {@code none} in a pause of an open
 * episode too. Absent when the gauge was not heard in them.<br>
 * {@code lastHour}, {@code last24Hours}, {@code today} - what fell in that time (today since 00:00), counted up to
 * {@code measuredAt}; absent when the gauge was not heard in it, or its readings do not reach back to its start.<br>
 * {@code sensorWet} - the flag of the station, the {@code raining} of {@code /current}: a wet sensor, not rain.<br>
 * {@code measuredAt} - up to when the gauge is known; {@code stale} - that is older than
 * {@code weather.monitor.silent-after}.
 */
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RainReply(
    Boolean raining,
    LocalDateTime since,
    LocalDateTime lastRiseAt,
    LocalDateTime endedAt,
    BigDecimal amount,
    BigDecimal rate,
    RainIntensity intensity,
    BigDecimal lastHour,
    BigDecimal last24Hours,
    BigDecimal today,
    Boolean sensorWet,
    LocalDateTime measuredAt,
    Boolean stale
) {
}
