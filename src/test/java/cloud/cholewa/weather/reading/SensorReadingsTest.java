package cloud.cholewa.weather.reading;

import cloud.cholewa.shelly.model.BthomeSensorStatus;
import cloud.cholewa.weather.model.Metric;
import cloud.cholewa.weather.model.Reading;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class SensorReadingsTest {

    //1792135288 = 2026-10-16T07:21:28Z
    private static final long MEASURED = 1792135288L;
    private static final Instant AT = Instant.ofEpochSecond(MEASURED);

    //HAS-631: one unit of the rain counter is 0.1 mm; a number of JSON is an integer or a double
    @ParameterizedTest
    @CsvSource({"5362, 536.2", "4311, 431.1", "0, 0.0", "65535, 6553.5"})
    void should_read_the_rain_gauge_in_millimetres(final int raw, final BigDecimal millimetres) {
        assertThat(SensorReadings.of(Metric.PRECIPITATION, status(raw))).contains(Reading.number(millimetres, AT));
        assertThat(SensorReadings.of(Metric.PRECIPITATION, status((double) raw))).contains(Reading.number(millimetres, AT));
    }

    @ParameterizedTest
    @EnumSource(value = Metric.class, mode = EnumSource.Mode.EXCLUDE, names = {"PRECIPITATION", "RAIN"})
    void should_take_every_other_number_as_the_gateway_gives_it(final Metric metric) {
        assertThat(SensorReadings.of(metric, status(5362))).contains(Reading.number(new BigDecimal("5362"), AT));
    }

    @Test
    void should_leave_the_rain_flag_a_flag() {
        assertThat(SensorReadings.of(Metric.RAIN, status(true))).contains(Reading.flag(true, AT));
    }

    private static BthomeSensorStatus status(final Object value) {
        return BthomeSensorStatus.builder().id(206).value(value).lastUpdatedTs(MEASURED).build();
    }
}
