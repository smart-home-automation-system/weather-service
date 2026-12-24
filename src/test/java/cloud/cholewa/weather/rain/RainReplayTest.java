package cloud.cholewa.weather.rain;

import cloud.cholewa.weather.database.model.RainEpisodeEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

//Real days of weather_reading (src/test/resources/rain: house time, the counter in mm, the wet flag; every row the
//station was heard for), one row a pass, as the service lived them
class RainReplayTest {

    private record Row(LocalDate day, LocalTime at, BigDecimal mm, boolean wet) {
    }

    private final RainHouse house = new RainHouse();

    //28 hours of fog: the sensor of the station wet from the afternoon of the 20th on, the counter never moved
    @Test
    void should_tell_no_rain_in_the_fog_of_20_and_21_october() {
        final List<Row> rows = List.of(day("2026-10-20"), day("2026-10-21")).stream().flatMap(List::stream).toList();

        rows.forEach(this::live);

        assertThat(rows.stream().filter(Row::wet).count()).isGreaterThan(1000);
        assertThat(house.told()).isEmpty();
        assertThat(house.query.rain().raining()).isFalse();
        assertThat(house.query.rain().today()).isEqualByComparingTo("0");
    }

    //the gateway was away from 12:36 to 14:53, and 2.4 mm came with the first reading after it: an amount, no rate
    @Test
    void should_count_the_rain_of_the_gap_of_22_october_without_a_rate() {
        house.stored("2026-10-21T23:59:00", day("2026-10-22").getFirst().mm().toString());
        day("2026-10-22").forEach(this::live);

        assertThat(house.told()).containsExactly(
            "05:40:27 - 06:16:27: 0.3", "07:17:25 - 12:32:25: 10.5", "14:53:35 - 15:57:38: 3.4");
        assertThat(house.episodes.lastEntry().getValue().peakRate()).isLessThan(new BigDecimal("10"));
        assertThat(house.query.rain().today()).isEqualByComparingTo("14.2");
    }

    @Test
    void should_tell_the_four_episodes_of_21_december() {
        house.stored("2026-12-20T23:59:00", day("2026-12-21").getFirst().mm().toString());
        day("2026-12-21").forEach(this::live);

        assertThat(house.told()).containsExactly("06:16:04 - 07:04:02: 0.4", "08:34:02 - 11:18:58: 1.5",
            "12:59:01 - 20:10:05: 10.8", "21:32:56 - 22:18:10: 0.4");
        assertThat(house.query.rain().today()).isEqualByComparingTo("13.2");
        //an open episode is written with its rises, not with every pass: 132 rises and four ends at most
        assertThat(house.writes).isLessThanOrEqualTo(136);
    }

    //the pod restarted every hour of the day, twenty minutes away each time: the same episodes as without a restart
    @ParameterizedTest
    @ValueSource(strings = {"2026-10-22", "2026-12-21"})
    void should_tell_the_same_episodes_over_restarts(final String day) {
        final RainHouse undisturbed = new RainHouse();
        day(day).forEach(row -> undisturbed.measured(row.day() + "T" + row.at(), row.mm().toString()));

        int hour = 0;
        for (final Row row : day(day)) {
            if (row.at().getHour() != hour) {
                hour = row.at().getHour();
                house.restart();
            }
            if (row.at().getMinute() < 20) {
                //stored by the last pod, or by another one: this one was not there yet
                house.stored(row.day() + "T" + row.at(), row.mm().toString());
            } else {
                live(row);
            }
        }

        assertThat(house.told()).isEqualTo(undisturbed.told());
        assertThat(house.episodes.values().stream().map(RainEpisodeEntity::peakRate))
            .containsExactlyElementsOf(undisturbed.episodes.values().stream().map(RainEpisodeEntity::peakRate).toList());
    }

    private void live(final Row row) {
        house.measured(row.day() + "T" + row.at(), row.mm().toString());
    }

    private static List<Row> day(final String day) {
        try {
            return Files.readAllLines(Path.of("src/test/resources/rain", day + ".csv"), StandardCharsets.UTF_8).stream()
                .map(line -> line.split(","))
                .map(cells -> new Row(LocalDate.parse(day), LocalTime.parse(cells[0]), new BigDecimal(cells[1]), "1".equals(cells[2])))
                .toList();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
