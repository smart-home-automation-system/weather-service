package cloud.cholewa.weather.rain;

import cloud.cholewa.weather.api.model.RainReply;
import cloud.cholewa.weather.database.model.RainEpisodeEntity;
import cloud.cholewa.weather.model.Metric;
import cloud.cholewa.weather.model.RainIntensity;
import cloud.cholewa.weather.model.Reading;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

//The rules of the episodes and what the read API says of them, over the real CurrentWeather
@ExtendWith(OutputCaptureExtension.class)
class RainWatchTest {

    private final RainHouse house = new RainHouse();

    //0.2 mm within 15 minutes: the episode is dated by the first rise of the two
    @Test
    void should_open_an_episode_with_the_first_rise_of_the_window() {
        house.measured("2026-12-24T10:00:00", "536.3");
        house.measured("2026-12-24T10:05:00", "536.4");
        assertThat(house.query.rain().raining()).isFalse();

        house.measured("2026-12-24T10:20:00", "536.5");

        final RainReply rain = house.query.rain();
        assertThat(rain.raining()).isTrue();
        assertThat(rain.since()).isEqualTo("2026-12-24T10:05:00");
        assertThat(rain.lastRiseAt()).isEqualTo("2026-12-24T10:20:00");
        assertThat(rain.endedAt()).isNull();
        assertThat(rain.amount()).isEqualByComparingTo("0.2");
    }

    @Test
    void should_open_nothing_for_rises_further_apart_than_the_window() {
        house.measured("2026-12-24T09:35:00", "536.3");
        house.measured("2026-12-24T10:05:00", "536.4");
        house.measured("2026-12-24T10:20:01", "536.5");
        house.measured("2026-12-24T10:36:00", "536.6");

        assertThat(house.told()).isEmpty();
        assertThat(house.query.rain().raining()).isFalse();
        assertThat(house.query.rain().lastHour()).isEqualByComparingTo("0.3");
    }

    //over after half an hour without a rise, dated by the last one; a rise in the 29th minute goes on with it
    @Test
    void should_end_an_episode_half_an_hour_after_the_last_rise() {
        house.measured("2026-12-24T10:00:00", "536.3");
        house.measured("2026-12-24T10:01:00", "536.5");
        house.measured("2026-12-24T10:30:00", "536.6");
        house.measured("2026-12-24T10:59:00", "536.6");
        assertThat(house.query.rain().raining()).isTrue();

        house.measured("2026-12-24T11:00:00", "536.6");

        final RainReply rain = house.query.rain();
        assertThat(rain.raining()).isFalse();
        assertThat(rain.endedAt()).isEqualTo("2026-12-24T10:30:00");
        assertThat(rain.amount()).isEqualByComparingTo("0.3");
        assertThat(house.told()).containsExactly("10:01 - 10:30: 0.3");
    }

    //mm/h over ten minutes; the peak of the episode stays
    @Test
    void should_tell_the_rate_of_the_last_ten_minutes() {
        house.measured("2026-12-24T09:52:00", "500.0");
        house.measured("2026-12-24T10:01:00", "501.0");
        house.measured("2026-12-24T10:06:00", "502.0");
        assertThat(house.query.rain().rate()).isEqualByComparingTo("12.0");
        assertThat(house.query.rain().intensity()).isEqualTo(RainIntensity.HEAVY);

        house.measured("2026-12-24T10:11:00", "502.0");
        assertThat(house.query.rain().rate()).isEqualByComparingTo("6.0");
        assertThat(house.query.rain().intensity()).isEqualTo(RainIntensity.MODERATE);

        house.measured("2026-12-24T10:16:00", "502.0");
        assertThat(house.query.rain().raining()).isTrue();
        assertThat(house.query.rain().rate()).isEqualByComparingTo("0");
        assertThat(house.query.rain().intensity()).isEqualTo(RainIntensity.NONE);
        assertThat(house.episodes.firstEntry().getValue().peakRate()).isEqualByComparingTo("12.0");
    }

    @Test
    void should_count_a_rise_after_a_gap_as_an_amount_without_a_rate() {
        house.measured("2026-12-24T10:00:00", "500.0");
        house.measured("2026-12-24T12:15:00", "502.4");

        final RainReply rain = house.query.rain();
        assertThat(rain.raining()).isTrue();
        assertThat(rain.amount()).isEqualByComparingTo("2.4");
        assertThat(rain.lastHour()).isEqualByComparingTo("2.4");
        assertThat(rain.rate()).isEqualByComparingTo("0");
    }

    //a counter lower than before: a new baseline, one WARN, never a negative amount
    @Test
    void should_start_from_a_lower_counter_anew(final CapturedOutput output) {
        house.measured("2026-12-24T10:00:00", "536.3");
        house.measured("2026-12-24T10:01:00", "536.5");
        house.measured("2026-12-24T10:02:00", "0.0");
        house.measured("2026-12-24T10:03:00", "0.0");
        house.measured("2026-12-24T10:04:00", "0.1");

        assertThat(house.query.rain().amount()).isEqualByComparingTo("0.3");
        assertThat(house.query.rain().lastHour()).isNull();
        assertThat(output.getOut().split("The rain counter dropped from 536.5 mm to 0.0 mm", -1)).hasSize(2);
    }

    //the station silent in the middle of a rain: nobody knows whether it goes on, so neither true nor false
    @Test
    void should_say_neither_rain_nor_no_rain_while_the_station_is_silent() {
        house.measured("2026-12-24T10:00:00", "500.0");
        house.measured("2026-12-24T10:01:00", "501.0");
        house.timeIs("2026-12-24T10:12:00");
        house.pass();
        assertThat(house.query.rain().raining()).isTrue();
        assertThat(house.query.rain().rate()).isNull();
        assertThat(house.query.rain().intensity()).isNull();

        house.timeIs("2026-12-24T12:00:00");
        house.pass();

        final RainReply rain = house.query.rain();
        assertThat(rain.stale()).isTrue();
        assertThat(rain.measuredAt()).isEqualTo("2026-12-24T10:01:00");
        assertThat(rain.raining()).isNull();
        assertThat(rain.endedAt()).isNull();
        assertThat(rain.lastHour()).isNull();
        assertThat(rain.today()).isNull();
        assertThat(house.told()).containsExactly("10:01 - : 1.0");
    }

    //the other sensors of the station heard, the counter unchanged: the gateway publishes a change at once, so the
    //gauge stood still
    @Test
    void should_end_an_episode_by_the_station_heard_without_a_new_counter() {
        house.measured("2026-12-24T10:00:00", "500.0");
        house.measured("2026-12-24T10:01:00", "501.0");

        house.timeIs("2026-12-24T10:31:00");
        house.currentWeather.heard(house.clock.instant());
        house.pass();

        assertThat(house.told()).containsExactly("10:01 - 10:01: 1.0");
    }

    @Test
    void should_know_nothing_before_the_first_reading() {
        house.timeIs("2026-12-24T10:00:00");
        house.pass();

        assertThat(house.query.rain()).isEqualTo(RainReply.builder().build());
    }

    //what is counted from the middle of a day is not the amount of the day
    @Test
    void should_leave_out_an_amount_its_readings_do_not_reach_back_for() {
        house.measured("2026-12-24T10:00:00", "500.0");
        house.measured("2026-12-24T11:30:00", "500.1");

        final RainReply rain = house.query.rain();
        assertThat(rain.lastHour()).isEqualByComparingTo("0.1");
        assertThat(rain.last24Hours()).isNull();
        assertThat(rain.today()).isNull();
        assertThat(rain.amount()).isNull();
        assertThat(rain.raining()).isFalse();
    }

    @Test
    void should_tell_the_wet_sensor_apart_from_the_rain() {
        house.measured("2026-12-24T10:00:00", "500.0");
        house.currentWeather.observe(Metric.RAIN, Reading.flag(true, house.clock.instant()));

        assertThat(house.query.rain().sensorWet()).isTrue();
        assertThat(house.query.rain().raining()).isFalse();

        house.timeIs("2026-12-24T10:30:00");
        assertThat(house.query.rain().sensorWet()).isNull();
    }

    //the amounts of the last day and the day so far come from the rows of the table
    @Test
    void should_read_the_rises_back_after_a_restart() {
        house.stored("2026-12-23T09:59:00", "500.0");
        house.stored("2026-12-23T10:01:00", "501.0");
        house.stored("2026-12-24T00:30:00", "501.5");
        house.stored("2026-12-24T10:00:00", "501.5");
        house.timeIs("2026-12-24T10:00:30");

        house.pass();

        final RainReply rain = house.query.rain();
        assertThat(rain.last24Hours()).isEqualByComparingTo("1.5");
        assertThat(rain.today()).isEqualByComparingTo("0.5");
        assertThat(rain.lastHour()).isEqualByComparingTo("0");
        assertThat(rain.raining()).isFalse();
    }

    //the rain of the pause is counted from the last row, and the open episode goes on
    @Test
    void should_go_on_with_the_open_episode_after_a_restart() {
        house.measured("2026-12-24T09:52:00", "500.0");
        house.measured("2026-12-24T10:01:00", "501.0");
        house.restart();

        house.measured("2026-12-24T10:04:00", "501.4");

        assertThat(house.told()).containsExactly("10:01 - : 1.4");
        assertThat(house.query.rain().since()).isEqualTo("2026-12-24T10:01:00");
        assertThat(house.query.rain().rate()).isEqualByComparingTo("8.4");
    }

    //a restart while the station is silent: the state is restored from a row of the air quality sensor, dated long
    //after the last word of the station - neither the end of the rain nor a gauge that stood still
    @Test
    void should_not_take_the_restored_state_for_a_station_that_was_heard() {
        house.measured("2026-12-24T10:00:00", "500.0");
        house.measured("2026-12-24T10:01:00", "501.0");
        house.restart();
        house.timeIs("2026-12-24T12:00:00");
        house.currentWeather.restore(Map.of(Metric.PRECIPITATION, Reading.number(new BigDecimal("501.0"), house.clock.instant())));
        house.pass();

        assertThat(house.query.rain().stale()).isTrue();
        assertThat(house.query.rain().raining()).isNull();
        assertThat(house.told()).containsExactly("10:01 - : 1.0");

        house.measured("2026-12-24T12:15:00", "503.4");
        assertThat(house.told()).containsExactly("10:01 - 10:01: 1.0", "12:15 - : 2.4");
        assertThat(house.query.rain().rate()).isEqualByComparingTo("0");
    }

    //another station in the registry: its counter is a baseline, not the difference to the last one
    @Test
    void should_not_take_the_counter_of_another_station_for_rain() {
        house.measured("2026-12-24T10:00:00", "536.3");
        house.stationIs("08:b9:5f:00:00:01");
        house.currentWeather.clear();
        house.measured("2026-12-24T10:05:00", "900.0");
        house.measured("2026-12-24T10:06:00", "900.0");
        assertThat(house.told()).isEmpty();

        house.measured("2026-12-24T10:07:00", "900.3");

        assertThat(house.told()).containsExactly("10:07 - : 0.3");
    }

    //the clock of the gateway a day ahead for one reading: the rise is now, and the time of the gauge does not move
    @Test
    void should_not_follow_a_clock_that_runs_ahead() {
        house.measured("2026-12-24T10:00:00", "500.0");
        house.timeIs("2026-12-24T10:01:00");
        house.currentWeather.observe(Metric.PRECIPITATION,
            Reading.number(new BigDecimal("500.5"), house.clock.instant().plusSeconds(86_400)));
        house.pass();

        final RainReply rain = house.query.rain();
        assertThat(rain.measuredAt()).isEqualTo("2026-12-24T10:00:00");
        assertThat(rain.since()).isEqualTo("2026-12-24T10:01:00");
        assertThat(rain.raining()).isTrue();
    }

    //a row is dated by its newest metric, so the row of a rise is later than the rise the episode has: not counted twice
    @Test
    void should_not_count_a_stored_rise_again_after_a_restart() {
        final Instant since = LocalDateTime.parse("2026-12-24T10:00:20").atZone(RainHouse.ZONE).toInstant();
        house.episodes.put(since, RainEpisodeEntity.builder().since(since).lastRiseAt(since)
            .amount(new BigDecimal("0.3")).peakRate(new BigDecimal("1.8")).counter(new BigDecimal("500.3")).build());
        house.stored("2026-12-24T10:00:00", "500.0");
        house.stored("2026-12-24T10:00:55", "500.4");
        house.timeIs("2026-12-24T10:02:00");

        house.pass();

        assertThat(house.told()).containsExactly("10:00:20 - : 0.4");
    }

    //nothing is judged before the rises were read back: the counter of then is the baseline of the rain since
    @Test
    void should_wait_for_the_database_before_it_judges() {
        house.stored("2026-12-24T10:00:00", "500.0");
        house.databaseAway = true;
        house.timeIs("2026-12-24T10:03:00");
        house.currentWeather.seed(Metric.PRECIPITATION, Reading.number(new BigDecimal("500.6"), house.clock.instant()));
        house.pass();
        assertThat(house.watch.view()).isEmpty();

        house.databaseAway = false;
        house.pass();

        assertThat(house.told()).containsExactly("10:03 - : 0.6");
    }

    //writes that failed are made later, the end of the first episode before the start of the second
    @Test
    void should_store_what_failed_with_a_later_pass() {
        house.measured("2026-12-24T10:00:00", "500.0");
        house.databaseAway = true;
        house.measured("2026-12-24T10:01:00", "501.0");
        house.measured("2026-12-24T10:31:00", "501.0");
        house.measured("2026-12-24T10:40:00", "502.0");
        assertThat(house.told()).isEmpty();
        assertThat(house.query.rain().raining()).isTrue();

        house.databaseAway = false;
        house.pass();

        assertThat(house.told()).containsExactly("10:01 - 10:01: 1.0", "10:40 - : 1.0");
        house.pass();
        assertThat(house.writes).isEqualTo(2);
    }

    //02:00 - 03:00 of 25 October comes twice: the rows of the second hour are an hour later, not a step back
    @Test
    void should_read_the_hour_the_clocks_go_back_twice() {
        house.stored("2026-10-25T01:59:00", "500.0");
        house.stored("2026-10-25T02:30:00", "500.5");
        house.stored("2026-10-25T02:59:00", "500.5");
        house.stored("2026-10-25T02:05:00", "500.5");
        house.stored("2026-10-25T02:40:00", "500.9");
        house.timeIs("2026-10-25T02:41:00");
        house.clock.now = house.clock.now.plusSeconds(3600);

        house.pass();

        assertThat(house.episodes.keySet()).containsExactly(
            Instant.parse("2026-10-25T00:30:00Z"), Instant.parse("2026-10-25T01:40:00Z"));
        assertThat(house.query.rain().lastHour()).isEqualByComparingTo("0.4");
    }

    //today has 25 hours that day - the rises are kept for longer
    @Test
    void should_know_the_whole_day_of_25_hours() {
        house.stored("2026-10-24T22:00:00", "500.0");
        house.stored("2026-10-25T00:10:00", "500.5");
        house.stored("2026-10-25T23:50:00", "500.5");
        house.timeIs("2026-10-25T23:51:00");

        house.pass();

        assertThat(house.query.rain().today()).isEqualByComparingTo("0.5");
        assertThat(house.query.rain().last24Hours()).isEqualByComparingTo("0");
    }
}
