package cloud.cholewa.weather.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class RainIntensityTest {

    @ParameterizedTest
    @CsvSource({"0.0,none", "0.6,light", "2.4,light", "2.5,moderate", "9.9,moderate", "10.0,heavy", "49.9,heavy", "50.0,violent", "180.0,violent"})
    void should_name_the_intensity_of_a_rate(final BigDecimal rate, final String name) {
        assertThat(RainIntensity.of(rate).apiName()).isEqualTo(name);
    }

    //wire contract of the dashboard and the household messages: a renamed or a new one is a change there too
    @Test
    void should_keep_the_names() {
        assertThat(Arrays.stream(RainIntensity.values()).map(RainIntensity::apiName))
            .containsExactlyInAnyOrder("none", "light", "moderate", "heavy", "violent");
    }
}
