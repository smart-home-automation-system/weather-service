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

    //HAS-638: the nine openings of the Shelly rain scenes, by their registry id
    @Test
    void should_tell_the_rain_with_the_watched_openings() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home")
            .run(context -> {
                final RainProperties properties = context.getBean(RainProperties.class);

                assertThat(properties.notifications().enabled()).isTrue();
                assertThat(properties.openings().sensors()).containsExactly(56L, 57L, 58L, 59L, 60L, 61L, 64L, 67L, 68L);
            });
    }

    //a local run works on the production database: it would mark the rain as told and the pod would tell nobody
    @Test
    void should_not_tell_the_rain_from_a_workstation() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home,local")
            .run(context -> {
                final RainProperties properties = context.getBean(RainProperties.class);

                assertThat(properties.notifications().enabled()).isFalse();
                assertThat(properties.openings().sensors()).hasSize(9);
            });
    }

    @Test
    void should_switch_the_notifications_off() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "weather.rain.notifications.enabled=false")
            .run(context -> assertThat(context.getBean(RainProperties.class).notifications().enabled()).isFalse());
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
        "weather.rain.over-after=361",
        "weather.rain.openings.sensors=",
        "weather.rain.openings.sensors=56,0"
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
