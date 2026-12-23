-- The rain gauge in millimetres (HAS-631). Up to 0.8.0 the counter of the station was stored as the gateway
-- reports it, and one unit of it is 0.1 mm (checked on 2026-12-23 against 68 days of history); from this
-- release on a reading is converted before it is stored (SensorReadings), so every row holds mm. The
-- counter moves in whole units, so nothing is lost at the scale of the column (NUMERIC(6, 1)) and
-- precipitation * 10 gives the raw values back.
-- No rollback below this release: an older build would write raw units next to the millimetres
UPDATE weather_reading
SET precipitation = precipitation / 10
WHERE precipitation IS NOT NULL;
