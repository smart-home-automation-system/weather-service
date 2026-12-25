# weather-service

[![CI](https://github.com/smart-home-automation-system/weather-service/actions/workflows/CI.yml/badge.svg)](https://github.com/smart-home-automation-system/weather-service/actions/workflows/CI.yml)
[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=smart-home-automation-system_weather-service&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=smart-home-automation-system_weather-service)
[![Vulnerabilities](https://sonarcloud.io/api/project_badges/measure?project=smart-home-automation-system_weather-service&metric=vulnerabilities)](https://sonarcloud.io/summary/new_code?id=smart-home-automation-system_weather-service)

![GitHub Release Date - Published_At](https://img.shields.io/github/release-date/smart-home-automation-system/weather-service?style=plastic)
![GitHub Release](https://img.shields.io/github/v/release/smart-home-automation-system/weather-service?style=plastic)

---

![GitHub top language](https://img.shields.io/github/languages/top/smart-home-automation-system/weather-service?style=plastic)
![Java](https://img.shields.io/badge/java-21-yellow?style=plastic)
![SpringBoot](https://img.shields.io/badge/SpringBoot-4.2.1-blue?style=plastic)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=smart-home-automation-system_weather-service&metric=coverage)](https://sonarcloud.io/summary/new_code?id=smart-home-automation-system_weather-service)
[![Lines of Code](https://sonarcloud.io/api/project_badges/measure?project=smart-home-automation-system_weather-service&metric=ncloc)](https://sonarcloud.io/summary/new_code?id=smart-home-automation-system_weather-service)

![GitHub issues](https://img.shields.io/github/issues/smart-home-automation-system/weather-service?style=plastic)
![GitHub contributors](https://img.shields.io/github/contributors/smart-home-automation-system/weather-service?style=plastic)
![GitHub pull requests](https://img.shields.io/github/issues-pr-raw/smart-home-automation-system/weather-service?style=plastic)

![GitHub last commit](https://img.shields.io/github/last-commit/smart-home-automation-system/weather-service?style=plastic)
![GitHub commit activity](https://img.shields.io/github/commit-activity/m/smart-home-automation-system/weather-service?style=plastic)

---


# Description

The weather station of the house — a Shelly WS90 — read locally: its readings kept and served to
the dashboard, the blinds schedules and the overview (epic HAS-233). The station broadcasts
BTHome packets and has no Wi-Fi; a Shelly with the BTHome components adopts it and publishes the
readings over MQTT.

Since HAS-236 the service **takes in the readings and stores them**, since HAS-237 it **reconciles
with the gateway and tells the household when the station goes silent**, since HAS-238 it **serves
the current weather, the status of the station and the history** (reads only), and since HAS-427 it
**reads the air quality outside the house** - a BleBox airSensor polled over HTTP.

Everything is non-blocking (Spring WebFlux / Reactor):

- **The station and its gateway** come from the device registry of `database-service`: the
  switched-on device of kind `weather station` (its Bluetooth address) and the one of kind
  `bthome gateway` (the id it publishes under and its address), read at the start and every five
  minutes. The registry does not bind a Bluetooth device to a gateway, so the house has one of each;
  a second one is a WARN and the lowest id is taken. A failed read keeps the last station.
- **The map of the sensors** comes from the gateway: `Shelly.GetComponents` (dynamic components,
  page by page, through `shelly-client`) says which `bthomesensor:<id>` carries which BTHome object
  of the station - temperature, humidity, dew point, pressure, illuminance, UV index, wind speed and
  gust, wind direction, rain, precipitation, battery, voltage (13 metrics) - and which
  `bthomedevice:<id>` is the station. Read with every refresh, every five minutes - the
  **reconciliation with the gateway** (HAS-237): each read also brings what every sensor holds now
  into the current state when it is newer than the state, so a status the broker lost, a value that
  never changes (the battery, the rain for days - never published) and the first state after a
  deploy all come in within five minutes. A component the service cannot use is a WARN once, again
  only after a read without it.
- **Device events** arrive from RabbitMQ, virtual host `/device` (user `device`), queue
  `device.prod.weather` (`device.dev.weather` in the `local` profile). The queue is bound to
  `amq.topic` with `#` - every event of every device, about 130 a minute; the routing key decides
  before any body is read. `<gateway>.status.bthomesensor:<id>` of a sensor of the station updates
  the **current state in memory**: per metric the last value and when the station measured it. The
  gateway publishes a sensor only when its value changes, so the state is made of the changes; the
  same reading again or an older one changes nothing. A sensor of another Bluetooth device on the
  gateway is ignored without a word, one the map does not have is a WARN (once per map).
  `<gateway>.status.bthomedevice:<id>` gives the signal and the battery of the station.
- **The air quality sensor** (HAS-427, epic HAS-423) is the switched-on device of kind
  `air quality sensor` of the registry (its BleBox binding: the address and the id of `GET /info`), read
  with every refresh of the station - one is expected, a second is a WARN once and the lowest id is
  taken, a failed read keeps the last one, another sensor clears what the last one measured. The
  sensor pushes nothing, so the service reads `GET http://<address>/api/air/state` **every minute**
  (not configurable, 5 s response timeout; `/s/kick` - a measurement at once - is never sent, it
  shortens the life of the laser). PM1, PM2.5 and PM10 in µg/m³ and the level of the air: the device
  has no clock, so a reading is measured at the time of the read minus its `elapsedTimeS`; a sensor in
  error (`state` 3), without a measurement (`elapsedTimeS` -1) or without a value is no reading; the
  same value read again confirms it. Held in memory apart from the station (its silence is not the
  station's); stored in `weather_reading` beside the weather since HAS-428. A failed read keeps the readings and is one WARN an hour per kind
  of failure.
- **Once a minute** the state becomes a row of `weather_reading` - only when something changed since
  the last row; each row is logged at INFO. At the start the state is restored from the latest row
  before anything is stored, and when the pod stops the state is stored once more. **Every night at
  03:10** the rows older than `weather.retention` (default 730 days; a bare number is days, 30 days
  to 10 years) are deleted - never the latest one, which the state is restored from.
- **The watch over the air quality sensor and the smog** (HAS-429), after every read of the sensor (every
  minute): no valid reading for `weather.air.silent-after` (30 min; 10 min - 24 h, a bare number is minutes) is
  an alert on the technical channel, reminded every `weather.monitor.reminder-interval`, one info when a valid
  reading is back (the row of `station_alert` with the watch `AIR_SENSOR`). **Smog** is a level of the air at
  `weather.air.smog-level` (5 - bad; 2 - 6) or above held for `weather.air.smog-after` (30 min; 5 min - 6 h): it
  opens an episode with one household message (`smog warning`, the particles of the reading); a level at
  `weather.air.clear-level` (3 - moderate; below the smog level) or below held as long closes it (`smog over`).
  The hold is judged by the times the sensor measured; no reminders, no SMS (owner). The messages are the JSON
  `HouseholdNotification` of smart-home-sdk through the `household` category, worded by
  notification-service (which must read the two events first - HAS-430). The episodes are rows of
  `air_quality_alert` (V4), so a restart goes on with the open one.
- **The laser of the air quality sensor** (HAS-437): `GET /api/air/runtime` once an hour (not configurable) -
  the hours the laser has run, a whole number from 0 up (anything else is a failed read, a WARN, the last value
  kept). BleBox gives the measuring system about `weather.air.laser.life-hours` (8000; 1000 - 100 000); at
  `weather.air.laser.warn-at-hours` (7000; 500 - 100 000, below the life) the technical channel is told to order
  a new sensor (level `warn`), again every 500 h more; a counter that drops (a replaced or reset sensor) is one
  info, and the warnings start anew. Never the household, never an SMS. The counter and the step of the last
  warning are the row of the sensor in `air_sensor_runtime` (V5), written on a change only, so a restart neither
  forgets the counter nor repeats a warning.
- **The rain** (HAS-632) is judged once a minute from the counter of the gauge, never from the wet sensor of the
  station: `weather.rain.start-amount` (0.2 mm; 0.1 - 5.0) within `weather.rain.start-within` (15 min; 5 min - 2 h) opens
  an episode, dated by the first rise; `weather.rain.over-after` (30 min; 10 min - 6 h) without a rise closes it, dated by
  the last one (a bare number of a duration is minutes). A silent station closes nothing. A rise after more than 10 min
  without the gauge counts as an amount, never as a rate; a counter lower than before (a reset, a new battery) is a new
  baseline and one WARN. The rises of the last day and the last episode are read back at the start, so a restart goes on
  with a rain. Snow is not counted.
- **The start and the end of a rain are told** (HAS-638), each once, as `rain started` and `rain over` of
  smart-home-sdk in the `household` category; notification-service sends them to the administrators alone, never by SMS.
  The start names the watched windows and doors that are not closed: when it is told, `heating-service` is asked for its
  rooms (`GET /home/heating/rooms`) and the opening sensors of `weather.rain.openings.sensors` (registry ids) are looked
  up. A sensor of unknown state, or one heating-service does not list, is named with `(?)` - never taken for closed. A
  read that fails is repeated for 30 s at most, then the rain is told without the windows. A start is told only while its
  rain goes on, an end only when its start was told and it is less than 24 h old. `weather.rain.notifications.enabled`
  (`true`) switches both off, and the openings below too. A task of its own every 30 s: neither a slow heating-service nor a broker that is away
  holds up the readings or the judgement of the rain; what could not be sent is tried again.
- **A watched window or door open while it rains is told** (HAS-639) as `room opening open rain`, to the same
  administrators, once per opening and episode. While a rain whose start was told goes on, `heating-service` is asked
  every minute (a task of its own): an opening opened since, one named with `(?)` at the start that turns out to be open,
  or any that is open when the start could not read them. One the start named as open is not told again, nor is one closed
  and opened anew in the same rain. A state that is not known says nothing; a read that fails is made again with the next
  pass. What was told is stored, so a restart repeats nothing.
- **What differs from the Shelly scenes this replaces** (`RAIN ALERT ...`, disabled in the Shelly cloud with HAS-639): they
  warned from a **forecast**, often before the rain. This service tells once **it rains** - 0.2 mm counted by the gauge -
  so a window open at the start gets wet before anybody is told, and a rain that was forecast and never came tells nothing.
- **The watch over the station** (HAS-237), after every refresh: no reading from the station for
  `weather.monitor.silent-after` (default 30 min, 10 min - 24 h) is an **alert** (level `error`),
  repeated as a **reminder** (`warn`) every `weather.monitor.reminder-interval` (default 1 h,
  15 min - 7 days) while it lasts, and ends with one **info** when a reading comes again. A gateway
  that does not answer the read for the same time is a second alert of the same kind. "Heard" is the
  newest `last_updated_ts` of any reading of the station or of its `bthomedevice` (the gateway's
  clock; a time more than a minute ahead of the service is not taken); without one since the start the
  time counts from the start, and the alert says so. The open alerts are rows of `station_alert`, so
  a restart goes on with the reminders. A notification never fails or stalls the pass (cut off after
  30 s, logged, tried again with the next pass).
- **Notifications** go to the `notification` exchange of the virtual host `/notification` over a
  second connection (`NotificationPublisher` of `cholewa-commons`), named `<pod>/notification`;
  `env` is `prod`, `dev` in the `local` profile.

# Run locally

- Build: `mvn verify` (JDK 21) - needs a running Docker: the repository test runs on a PostgreSQL
  in Testcontainers, the migration included.
- Ports: local profile `6010` (management `8010`); in the deployed `home` profile the service
  listens on `6200` and Actuator on `8200` like every service in the cluster. The probes hit
  `/actuator/health/{readiness,liveness}` and Prometheus scrapes `/actuator/prometheus`.
- Profiles `home,local`. The broker is `localhost:5672`; without `rabbitmq-password` and
  `notification-rabbitmq-password` a local run starts with a dummy password and neither
  consumes nor publishes. In the `home` profile both variables are mandatory — without one
  the service does not start (`cholewa.required-properties` of `cholewa-commons`), and says
  which one to set.
- `database-service` is called on its local port 6005 and `heating-service` on 6002; a local run reads the real gateway named in
  the registry (`Shelly.GetComponents`, reads only).
- The database connection properties (`database-host`, `database-port`, `database-name`,
  `database-user`, `database-password`) are bound to the `database.*` prefix that
  `cholewa-commons` consumes; Flyway derives its JDBC URL from them (`--flyway-url=...`
  overrides it). Only `database.pool.max-size: 2` is pinned here, this service's share of the
  47 backend connections of the managed database. **With the real values a local run writes to the
  production database** - rehearse on a throwaway PostgreSQL instead (CLAUDE.md). That is why the rain is not told from
  a local run (`weather.rain.notifications.enabled` is `false` in `local`): it would mark the episode as told.

# API

Base path `/home/weather` (`spring.webflux.base-path`), reads only, routed by
`api-gateway-service` as an allowlist of paths (HAS-239, `/rain` with HAS-633) - a new one needs a release of the
gateway. Every date-time is house time without an offset.

| Method | Path | What |
|---|---|---|
| GET | `/current` | per metric `{value, measuredAt, stale}` |
| GET | `/status` | `gateway {deviceId, reachable, checkedAt}`, `lastReadingAt`, `silent`, `airSensor {address, reachable, checkedAt, lastReadingAt, silent, smog {since, level}, laser {hours, readAt, lifeHours, warn}}` (HAS-427, HAS-429, HAS-437) |
| GET | `/rain` | the rain by the counter of the gauge: `raining`, `since`, `lastRiseAt`, `endedAt`, `amount`, `rate`, `intensity`, `lastHour`, `last24Hours`, `today`, `sensorWet`, `measuredAt`, `stale` (HAS-632) |
| GET | `/history?metric=&from=&to=` | one metric over a range: `metric`, `from`, `to`, `bucketSeconds`, `points: [{at, avg, min, max}]` |

**Metrics** (the names of `/current` and of `metric`; the unit is the one the gateway reports,
except for `precipitation`, which the service converts):

| Metric | Unit | Notes |
|---|---|---|
| `temperature` | °C | |
| `humidity` | % | |
| `dewPoint` | °C | |
| `pressure` | hPa | at the station, not reduced to sea level |
| `illuminance` | lx | |
| `uv` | UV index | |
| `wind` | m/s | |
| `gust` | m/s | |
| `windDirection` | ° | history: the circular mean (350 and 10 average to 0), no `min` / `max` |
| `raining` | `true` / `false` | the flag of a wet sensor, not of rain that was measured (on for hours of fog); history: 1 / 0 - `avg` is the share of the readings with rain |
| `precipitation` | mm | the running total of the station, one decimal (HAS-631, below). History: `max - min` of a bucket is its rain. The gauge does not measure snow |
| `battery` | % | |
| `voltage` | V | |
| `pm1` | µg/m³ | the air quality sensor (HAS-427), a whole number; history since HAS-428 |
| `pm25` | µg/m³ | PM2.5, the same |
| `pm10` | µg/m³ | PM10, the same |
| `airQualityLevel` | 1 - 6 | the level the sensor gives (the GIOS scale, 1 very good ... 6 very bad), measured with the newest of the three |

- `precipitation`: the gateway reports a counter that moves in whole units, and one unit is **0.1 mm** -
  established on 2026-12-23 from 68 days of history (4311 -> 5362 = 105.1 mm) against Open-Meteo for
  Krakow-Balice: 14.2 against 12.5 mm on 22 October, 13.2 against 13.3 mm on 21 December. The service
  multiplies it by 0.1 when it takes a reading in (5362 -> 536.2), so it is stored and served in mm.
  **Snow is not counted**: nothing on the snowy days of 23-28 November 2026.
- `/current`: a metric never received is missing - never `null` or zero; `{}` before the first
  reading. `measuredAt` is the newest time the station is known to have had the value (a value that
  does not change is confirmed by every read of the gateway), `stale` is true when that is older
  than `weather.monitor.silent-after` (30 min), the threshold of the alerts.
- `/status`: what is not known yet is left out (`gateway` without a station in the registry,
  `reachable` / `checkedAt` before the first read of the gateway, `lastReadingAt` before anything
  was heard; `airSensor` without a sensor in the registry, its `reachable` / `checkedAt` before its first
  read, its `lastReadingAt` before it measured, its `laser` before the counter was first read - or brought back
  from its row). `laser.warn` is true from `weather.air.laser.warn-at-hours`. `silent` - of the station alone - is true when nothing was heard for 30 min - or at all since the start, while
  the alert waits for the threshold.
- `/rain`: what is not known is left out - never 0 or false. Amounts in mm.
  - `raining` - an episode of rain is open; absent while `stale`. `since`, `lastRiseAt`, `amount` - the open episode or
    the last one, `endedAt` (its last rise) once it is over; absent when there was none.
  - `rate` - mm/h over the last 10 min; `intensity` - `none` (0), `light` (below 2.5 mm/h), `moderate` (2.5 to below 10),
    `heavy` (10 to below 50), `violent` (50 and more). Absent when the gauge was not heard in those 10 min; 0 and
    `none` also in a pause of an open episode.
  - `lastHour`, `last24Hours`, `today` (since 00:00 house time) - counted up to `measuredAt`; absent when the gauge was
    not heard in that time or its readings do not reach back to its start.
  - `sensorWet` - the flag of the station, the `raining` of `/current`: a **wet sensor**, not rain.
  - `stale` - `measuredAt` is older than `weather.monitor.silent-after` (30 min).
- `/history`: the rules of the hot-water history of water-service. `from` and `to` are local
  date-times without an offset (`2026-10-16T00:00:00`), `from` before `to`, the start included
  and the end not, at most 31 days, years 2000-9999 - anything else is a 400 without a code. The
  **buckets** are chosen by the service and named in `bucketSeconds`: **5 min** for up to 2 days,
  **30 min** up to 8 days, **2 h** beyond, aligned to the clock of the house; a bucket without a
  reading has no point. `avg` is rounded to 2 decimals. A `metric` outside the list is a 400 with
  the code `UNKNOWN_METRIC`. One range is queried at a time, each cut off after 10 s. The night the
  summer time begins has a gap of an hour, the night it ends puts the repeated hour into the same
  buckets.

# Database

- **Own database** `home-automation-weather` on the managed PostgreSQL, reactive access via
  `r2dbc-postgresql`, migrations by Flyway from `src/main/resources/db/migration`.
- `V1__weather_reading.sql` - `weather_reading`: a snapshot of the current state, at most one row a
  minute and only after a change. `measured_at` is the newest measurement in the row (house time);
  a metric never received is NULL; a value that does not fit its column is stored as NULL (WARN).
  Columns: `temperature` (°C, 0.1), `humidity` (%), `dew_point` (°C, 0.01), `pressure` (hPa at
  the station, 0.01), `illuminance` (lx), `uv` (0.1), `wind` and `gust` (m/s, 0.01),
  `wind_direction` (°), `raining`, `precipitation` (the running total of the station, mm, 0.1 -
  the raw counter before V6), `battery` (%), `voltage` (V, 0.01). Kept for `weather.retention` (730 days).
- `V3__air_quality.sql` (HAS-428) - the air quality on the same rows: `pm1`, `pm25`, `pm10` (µg/m³) and
  `air_quality_level` (1 - 6), whole numbers, nullable - a row written before V3, or while the sensor was
  never read, has none. A new reading of the sensor alone writes a row of the whole state; the retention
  deletes them with their rows.
- `V4__air_quality_alert.sql` (HAS-429) - `air_quality_alert`: the episodes of smog - the sensor (its registry
  id), `since`, `ended_at` (empty while open), the highest `level` and `peak_pm10` / `peak_pm25`; one open at a
  time (a partial unique index), the ended ones kept as history (`timestamptz`).
- `V5__air_sensor_runtime.sql` (HAS-437) - `air_sensor_runtime`: the hours the laser of a sensor has run, one
  row per sensor (its registry id, unique), `read_at` the read that changed it, `warned_at_hours` the step of the
  last warning to order a new sensor (empty before the first); written on a change only (`timestamptz`).
- `V6__precipitation_in_millimetres.sql` (HAS-631) - divides the stored `precipitation` by 10. **There is no
  rollback below 0.9.0 once it ran**: an older build starts on the migrated database and writes the raw counter
  next to the millimetres. Nothing is lost by it - the counter moves in whole units, so `precipitation * 10` gives
  the raw values back.
- `V7__rain_episode.sql` (HAS-632) - `rain_episode`: `since`, `last_rise_at`, `ended_at` (empty while open), `amount`
  (mm), `peak_rate` (mm/h) and `counter`, the total of the gauge at the last rise - where the count goes on after a
  restart. One open at a time (a partial unique index), written on a change, at most once a minute; kept as history
  (`timestamptz`).
- `V8__rain_episode_told.sql` (HAS-638) - `rain_episode.started_told_at` and `over_told_at`: when the start and the end
  were told, set once the broker confirmed the message; empty for the episodes stored before, which are never told. 0.10.0
  runs on the migrated table.
- `V9__rain_openings_told.sql` (HAS-639) - `rain_episode.openings_told`: the sensors (registry ids) of the openings told as
  open in the episode, by its start or since. `NULL` for an episode whose start was not told or was told by 0.11.0 - no
  opening is told in that one. 0.11.0 runs on the migrated table.
- `V2__station_alert.sql` - `station_alert`: the alerts of the watch that are open now, one row per
  watch (`STATION`, `GATEWAY`, `AIR_SENSOR` since HAS-429 - the id of the air quality sensor then) with the id of the station in the registry, since when and when the
  household was last told (`timestamptz`); removed when it is over. An alert about a station the
  registry no longer has is closed without a word.
