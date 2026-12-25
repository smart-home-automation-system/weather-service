package cloud.cholewa.weather.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * When it rains, by the counter of the rain gauge (HAS-632).<br>
 * {@code startAmount} - how many mm open an episode; the gauge counts in steps of 0.1 mm, and one step alone
 * (0.1) would take the dew or a shaken mast for rain.<br>
 * {@code startWithin} - the time those mm have to come within.<br>
 * {@code overAfter} - how long nothing may rise before the episode is over.<br>
 * {@code notifications.enabled} - whether the start and the end of the rain (HAS-638) and the openings open in it
 * (HAS-639) are told.<br>
 * {@code openings.sensors} - the registry ids of the opening sensors whose windows and doors are named when the rain
 * starts and told when open while it goes on; 20 is what one message takes.<br>
 * A bare number of a duration is minutes: without the unit it would bind as milliseconds, and every rise would
 * be an episode of its own.
 */
@Validated
@ConfigurationProperties(prefix = "weather.rain")
public record RainProperties(
    @NotNull @DecimalMin("0.1") @DecimalMax("5.0") @DefaultValue("0.2") BigDecimal startAmount,
    @NotNull @DurationMin(minutes = 5) @DurationMax(hours = 2) @DurationUnit(ChronoUnit.MINUTES)
    @DefaultValue("15m") Duration startWithin,
    @NotNull @DurationMin(minutes = 10) @DurationMax(hours = 6) @DurationUnit(ChronoUnit.MINUTES)
    @DefaultValue("30m") Duration overAfter,
    @NotNull @Valid @DefaultValue Notifications notifications,
    @NotNull @Valid Openings openings
) {

    public record Notifications(@DefaultValue("true") boolean enabled) {
    }

    public record Openings(@NotNull @Size(min = 1, max = 20) List<@NotNull @Positive Long> sensors) {
    }
}
