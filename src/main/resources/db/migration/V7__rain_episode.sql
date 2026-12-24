-- The episodes of rain (HAS-632, epic HAS-630), told from the counter of the rain gauge and never from the flag of
-- the station, which only says that its sensor is wet: enough mm within a quarter of an hour open one, half an hour
-- without a rise closes it (weather.rain.*). since is the first rise, last_rise_at the latest one, ended_at the
-- last rise once it is over - empty while open; amount in mm, peak_rate the highest mm/h over ten minutes.
-- counter is the running total of the gauge at last_rise_at: after a restart the rises of weather_reading above it
-- are the ones this row does not have yet - by the time alone a rise on the edge would be counted twice.
-- An episode is written by its since (an upsert), so a write repeated after a lost answer is the same row.
-- Instants (timestamptz), as air_quality_alert; the rows stay as the history of the rain - the retention of
-- weather_reading does not touch them
CREATE TABLE rain_episode
(
    id           BIGINT PRIMARY KEY NOT NULL GENERATED ALWAYS AS IDENTITY,
    since        TIMESTAMPTZ        NOT NULL UNIQUE,
    last_rise_at TIMESTAMPTZ        NOT NULL,
    ended_at     TIMESTAMPTZ,
    amount       NUMERIC(6, 1)      NOT NULL,
    peak_rate    NUMERIC(6, 1)      NOT NULL,
    counter      NUMERIC(6, 1)      NOT NULL
);

-- one episode open at a time
CREATE UNIQUE INDEX rain_episode_one_open_uq ON rain_episode ((ended_at IS NULL)) WHERE ended_at IS NULL;
