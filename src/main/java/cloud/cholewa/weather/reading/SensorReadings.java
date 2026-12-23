package cloud.cholewa.weather.reading;

import cloud.cholewa.shelly.model.BthomeDeviceStatus;
import cloud.cholewa.shelly.model.BthomeSensorStatus;
import cloud.cholewa.weather.model.Metric;
import cloud.cholewa.weather.model.Reading;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Optional;

//The status of a bthomesensor as a reading of its metric - from the status topic of the sensor and
//from the status Shelly.GetComponents lists with it. A flag for RAIN, a number for every other one;
//no value or no time (0 until the gateway has heard the object once) is no reading. A value of the
//wrong type is a sensor the map got wrong - said at WARN, never stored as something else.
//The rain gauge counts in tenths of a millimetre, and this is the only place that turns them into
//millimetres (HAS-631): from here on - the state, the rows of weather_reading, the read API - the
//precipitation is in mm, so a state restored from a row is never converted again
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SensorReadings {

    //one unit of the rain counter of the WS90, checked on 2026-12-23 against 68 days of history
    private static final BigDecimal MM_PER_RAIN_UNIT = new BigDecimal("0.1");

    public static Optional<Reading> of(final Metric metric, final BthomeSensorStatus status) {
        return of(metric, status, true);
    }

    //when the gateway heard the station last, from the status of its bthomedevice - empty without a
    //time (0 until the gateway has heard the device once)
    public static Optional<Instant> heardAt(final BthomeDeviceStatus status) {
        final Long timestamp = status.getLastUpdatedTs();
        return timestamp == null || timestamp <= 0 ? Optional.empty() : Optional.of(Instant.ofEpochSecond(timestamp));
    }

    //warn false: the read of the map, which repeats every five minutes - the router says it when the sensor publishes
    public static Optional<Reading> of(final Metric metric, final BthomeSensorStatus status, final boolean warn) {
        final Object value = status.getValue();
        final Long timestamp = status.getLastUpdatedTs();
        if (value == null || timestamp == null || timestamp <= 0) {
            return Optional.empty();
        }
        final Instant measuredAt = Instant.ofEpochSecond(timestamp);
        if (metric.isFlag() && value instanceof Boolean flag) {
            return Optional.of(Reading.flag(flag, measuredAt));
        }
        if (!metric.isFlag() && value instanceof Number number) {
            return Optional.of(Reading.number(served(metric, new BigDecimal(number.toString())), measuredAt));
        }
        if (warn) {
            log.warn("Sensor bthomesensor:{} ({}) sent the value {}, which is not what that metric is",
                status.getId(), metric, value);
        }
        return Optional.empty();
    }

    //the value in the unit it is stored and served in: mm for the rain gauge, the gateway's own for the rest
    private static BigDecimal served(final Metric metric, final BigDecimal value) {
        return metric == Metric.PRECIPITATION
            ? value.multiply(MM_PER_RAIN_UNIT).setScale(1, RoundingMode.HALF_UP)
            : value;
    }
}
