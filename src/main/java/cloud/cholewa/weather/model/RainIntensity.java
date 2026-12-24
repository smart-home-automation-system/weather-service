package cloud.cholewa.weather.model;

import com.fasterxml.jackson.annotation.JsonValue;
import lombok.RequiredArgsConstructor;

import java.math.BigDecimal;
import java.util.Arrays;

//How hard it rains, by the rate in mm/h. The names are wire contract (HAS-632): the dashboard and the household
//messages read them - pinned by RainIntensityTest
@RequiredArgsConstructor
public enum RainIntensity {
    VIOLENT("violent", new BigDecimal("50")),
    HEAVY("heavy", new BigDecimal("10")),
    MODERATE("moderate", new BigDecimal("2.5")),
    LIGHT("light", new BigDecimal("0.01")),
    NONE("none", BigDecimal.ZERO);

    private final String apiName;
    private final BigDecimal from;

    @JsonValue
    public String apiName() {
        return apiName;
    }

    public static RainIntensity of(final BigDecimal rate) {
        return Arrays.stream(values())
            .filter(intensity -> rate.compareTo(intensity.from) >= 0)
            .findFirst()
            .orElse(NONE);
    }
}
