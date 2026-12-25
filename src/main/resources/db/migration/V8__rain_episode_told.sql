-- When the administrators were told of an episode of rain (HAS-638): its start and its end, each once. Set only after
-- the broker confirmed the message, so a restart neither tells it twice nor forgets it.
-- The rows stored before stay empty, and that is enough to keep them quiet: an end is told only of an episode whose
-- start was told, and a start only while its rain goes on.
-- Nullable, without a default: 0.10.0 still starts on this table and writes it
ALTER TABLE rain_episode
    ADD COLUMN started_told_at TIMESTAMPTZ,
    ADD COLUMN over_told_at    TIMESTAMPTZ;
