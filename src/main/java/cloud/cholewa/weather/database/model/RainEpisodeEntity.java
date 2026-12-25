package cloud.cholewa.weather.database.model;

import lombok.Builder;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

//A row of rain_episode (V7): the first and the latest rise of the rain gauge, when it ended (the latest rise; null
//while open), the mm so far, the highest rate (mm/h) and the counter of the gauge at the latest rise; since V8 when
//its start and its end were told - the marks of RainNotifier, written by themselves and never by the store of an episode;
//since V9 the sensors of the openings told as open in it, null while none could be (see V9)
@Builder(toBuilder = true)
@Table("rain_episode")
public record RainEpisodeEntity(
    @Id
    Long id,
    Instant since,
    Instant lastRiseAt,
    Instant endedAt,
    BigDecimal amount,
    BigDecimal peakRate,
    BigDecimal counter,
    Instant startedToldAt,
    Instant overToldAt,
    List<Long> openingsTold
) {

    public boolean isOpen() {
        return endedAt == null;
    }
}
