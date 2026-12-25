package cloud.cholewa.weather.database.repository;

import cloud.cholewa.weather.database.model.RainEpisodeEntity;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.r2dbc.repository.R2dbcRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Instant;

public interface RainEpisodeRepository extends R2dbcRepository<RainEpisodeEntity, Long> {

    //the open episode, or the last one when none is open
    Mono<RainEpisodeEntity> findFirstByOrderBySinceDesc();

    default Mono<Long> store(final RainEpisodeEntity episode) {
        return store(episode.since(), episode.lastRiseAt(), episode.endedAt(), episode.amount(), episode.peakRate(),
            episode.counter());
    }

    //by since, not by id: a write cut off by its bound may have been carried out, and the next one is the same row
    //again instead of a second open episode the unique index would refuse for good. The marks of what was told stay as
    //they are. PostgreSQL only
    @Modifying
    @Query("""
        INSERT INTO rain_episode (since, last_rise_at, ended_at, amount, peak_rate, counter)
        VALUES (:since, :lastRiseAt, :endedAt, :amount, :peakRate, :counter)
        ON CONFLICT (since) DO UPDATE
            SET last_rise_at = excluded.last_rise_at,
                ended_at     = excluded.ended_at,
                amount       = excluded.amount,
                peak_rate    = excluded.peak_rate,
                counter      = excluded.counter
        """)
    Mono<Long> store(Instant since, Instant lastRiseAt, Instant endedAt, BigDecimal amount, BigDecimal peakRate,
                     BigDecimal counter);

    //the starts not told yet of a rain that goes on, and the ends not told yet of the ones whose start was told; the
    //oldest first
    @Query("""
        SELECT *
        FROM rain_episode
        WHERE (ended_at IS NULL AND started_told_at IS NULL AND last_rise_at > :risenAfter)
           OR (started_told_at IS NOT NULL AND over_told_at IS NULL AND ended_at > :endedAfter)
        ORDER BY since
        """)
    Flux<RainEpisodeEntity> findToTell(Instant risenAfter, Instant endedAfter);

    @Modifying
    @Query("UPDATE rain_episode SET started_told_at = :at WHERE id = :id")
    Mono<Long> markStartedTold(long id, Instant at);

    @Modifying
    @Query("UPDATE rain_episode SET over_told_at = :at WHERE id = :id")
    Mono<Long> markOverTold(long id, Instant at);
}
