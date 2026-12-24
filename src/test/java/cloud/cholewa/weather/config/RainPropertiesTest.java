package cloud.cholewa.weather.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

//application.yaml as the profiles read it, as AirPropertiesTest
class RainPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withInitializer(context -> context.getEnvironment().getPropertySources()
            .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Properties.class);

    //HAS-632: 0.2 mm within a quarter of an hour is rain, half an hour without a rise its end
    @Test
    void should_tell_the_rain_with_the_defaults() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home")
            .run(context -> {
                final RainProperties properties = context.getBean(RainProperties.class);

                assertThat(properties.startAmount()).isEqualByComparingTo("0.2");
                assertThat(properties.startWithin()).isEqualTo(Duration.ofMinutes(15));
                assertThat(properties.overAfter()).isEqualTo(Duration.ofMinutes(30));
            });
    }

    //without the unit a bare number would bind as milliseconds
    @Test
    void should_read_a_bare_number_as_minutes() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "weather.rain.start-within=20", "weather.rain.over-after=45")
            .run(context -> {
                final RainProperties properties = context.getBean(RainProperties.class);

                assertThat(properties.startWithin()).isEqualTo(Duration.ofMinutes(20));
                assertThat(properties.overAfter()).isEqualTo(Duration.ofMinutes(45));
            });
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "weather.rain.start-amount=0",
        "weather.rain.start-amount=5.1",
        "weather.rain.start-within=4m",
        "weather.rain.start-within=121",
        "weather.rain.over-after=9m",
        "weather.rain.over-after=361"
    })
    void should_refuse_a_value_out_of_its_bounds(final String property) {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", property)
            .run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(RainProperties.class)
    static class Properties {
    }
}
