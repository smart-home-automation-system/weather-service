package cloud.cholewa.weather.database;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

//V6 (HAS-631) over the rows the releases up to 0.8.0 stored, in a PostgreSQL in Docker (Testcontainers):
//the raw rain counter becomes millimetres once, a row without it stays without it, and nothing else moves.
//Without a Docker the test fails, it is not skipped
@Testcontainers
class PrecipitationMigrationTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Test
    void should_turn_the_stored_rain_counter_into_millimetres_once() {
        final JdbcClient jdbcClient = JdbcClient.create(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        migrate("5");
        jdbcClient.sql("""
            INSERT INTO weather_reading (measured_at, temperature, raining, precipitation)
            VALUES ('2026-10-16 09:21:28', 4.4, true, 4311), ('2026-12-23 12:00:00', 2.1, false, 5362),
                   ('2026-12-23 12:01:00', 2.2, false, NULL), ('2026-12-23 12:02:00', 2.3, false, 0)
            """).update();

        migrate("6");
        migrate("6");

        assertThat(jdbcClient.sql("SELECT precipitation FROM weather_reading ORDER BY id").query(BigDecimal.class).list())
            .containsExactly(new BigDecimal("431.1"), new BigDecimal("536.2"), null, new BigDecimal("0.0"));
        assertThat(jdbcClient.sql("SELECT temperature FROM weather_reading ORDER BY id").query(BigDecimal.class).list())
            .containsExactly(new BigDecimal("4.4"), new BigDecimal("2.1"), new BigDecimal("2.2"), new BigDecimal("2.3"));
    }

    private static void migrate(final String target) {
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .target(target)
            .load()
            .migrate();
    }
}
