-- The openings the administrators know to be open in an episode of rain (HAS-639), by the registry id of their sensor:
-- the ones its start named as open, written together with started_told_at, and each one told since. An id is here once
-- the broker confirmed its message, so an opening is told once an episode and a restart tells none of them again.
-- Empty (not NULL) - the start was told and named none as open. NULL - the start was not told, or it was told by 0.11.0,
-- which did not keep what it named: no opening is told in that episode.
-- Nullable, without a default: 0.11.0 still starts on this table and writes it
ALTER TABLE rain_episode
    ADD COLUMN openings_told BIGINT[];
