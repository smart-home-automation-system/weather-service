package cloud.cholewa.weather.database.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.time.LocalDateTime;

//The counter of the rain gauge as weather_reading has it from "from" on, oldest first, with the last row before
//"from" - what the first rise is counted from. The order is the one of the ids: measured_at is house time and runs
//backwards the night the clocks go back.
//Only the rows the station was heard for: since V3 a new reading of the air quality sensor alone writes a row too,
//with the values the station had before it fell silent, and a silence of the station would look like a gauge that
//stands still. PostgreSQL only: RainCounterRepositoryTest runs it in Docker
@Repository
@RequiredArgsConstructor
public class RainCounterRepository {

    private static final String COUNTER = """
        SELECT measured_at, precipitation
        FROM (SELECT id,
                     measured_at,
                     precipitation,
                     ROW (temperature, humidity, dew_point, pressure, illuminance, uv, wind, gust, wind_direction,
                         raining, precipitation, battery, voltage)
                         IS DISTINCT FROM
                     ROW (lag(temperature) OVER w, lag(humidity) OVER w, lag(dew_point) OVER w, lag(pressure) OVER w,
                         lag(illuminance) OVER w, lag(uv) OVER w, lag(wind) OVER w, lag(gust) OVER w,
                         lag(wind_direction) OVER w, lag(raining) OVER w, lag(precipitation) OVER w,
                         lag(battery) OVER w, lag(voltage) OVER w) AS heard
              FROM weather_reading
              WHERE id >= coalesce((SELECT max(id) FROM weather_reading WHERE measured_at < :from), 0)
              WINDOW w AS (ORDER BY id)) AS reading
        WHERE heard
          AND precipitation IS NOT NULL
        ORDER BY id
        """;

    public record CounterRow(LocalDateTime measuredAt, BigDecimal counter) {
    }

    private final DatabaseClient databaseClient;

    public Flux<CounterRow> findFrom(final LocalDateTime from) {
        return databaseClient.sql(COUNTER)
            .bind("from", from)
            .map(row -> new CounterRow(
                row.get("measured_at", LocalDateTime.class),
                row.get("precipitation", BigDecimal.class)))
            .all();
    }
}
