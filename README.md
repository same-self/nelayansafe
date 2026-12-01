# NelayanSafe: Maritime Sailing Safety and Departure Window System

A Java web app that checks whether it is safe for a vessel to leave port in Indonesian waters. It
reads BMKG marine forecasts, applies BMKG wind and wave limits for the selected vessel class,
finds the calmest departure window in the next 24 hours, flags the riskiest zone on a multi-zone
route, and issues harbor sailing clearances with a saved log.

Group 3, Advanced Programming (Offering INT).

## What's in the app

| Tab | What it does |
|---|---|
| Live Zone and 24h Window | Verdict (SAFE, CAUTION or DO NOT SAIL) and 0–100 risk score for the current forecast hour, plus a 24-hour chart that recommends the best departure window |
| Multi-Zone Route Checker | Evaluates several sea zones along a voyage and names the bottleneck zone |
| Harbor Clearance and Logs | Runs the capacity, safety gear and weather checks, issues a clearance, and shows the clearance log with CSV export |
| BMKG Rules and OOP Reference | The vessel limits, decision rules and class diagram behind the evaluation |

The vessel profile at the top (class, crew, safety gear and class-specific fields such as cargo or
passengers) applies to every tab. Four demo presets cover a safe trip, overcapacity, missing gear
and a simulated storm.

## Run it

Requires Java 17 or newer and Maven.

```bash
mvn test
```

```bash
mvn -q package && java -jar target/nelayansafe.jar
```

Then open http://localhost:8080. Set the `PORT` environment variable to use another port.

With Docker:

```bash
docker build -t nelayansafe . && docker run -p 8080:8080 nelayansafe
```

## How safety is decided

Each vessel class is a subclass of the abstract `Vessel` class, with its own BMKG limits and its
own risk modifier:

| Class | Unsafe at wind ≥ | Unsafe at wave ≥ | Modifier (0–15 points) based on |
|---|---|---|---|
| `SmallFishingBoat` | 15 kt | 1.25 m | gusts, current against the boat's drift limit, small hull (under 10 GT) |
| `BargeVessel` | 16 kt | 1.50 m | current drag, gusts, cargo load |
| `PassengerFerry` | 21 kt | 2.50 m | rolling in waves × passenger load, gusts |
| `CargoShip` | 27 kt | 4.00 m | wind exposure from container capacity (TEU), gusts |

- **DO NOT SAIL** when wind or wave height is at or above the vessel's limit.
- **CAUTION** when wind or wave height reaches 75% of the limit, gusts reach the wind limit,
  surface current reaches 2 kt, or (fishing boats only) current reaches the boat's own lower drift
  limit.
- **SAFE** otherwise.
- **Risk score** = `85 × max(wind / wind limit, wave / wave limit)` + modifier, rounded and kept
  between 0 and 100.

A clearance is refused when:

- crew, cargo or passengers exceed capacity (`VesselOvercapacityException`)
- life jackets or the marine radio are missing (`MissingSafetyGearException`)
- any zone on the route is DO NOT SAIL, or is CAUTION without the captain's acknowledgment
  (`UnsafeSeaConditionException`)

Invalid inputs, such as zero crew or negative cargo, are rejected with HTTP 400.

## Forecast data

Forecasts come from BMKG (`maritim.bmkg.go.id`). Each request tries these sources in order and uses
the first that works:

1. Disk cache in `cache/`, if it is recent: 15 minutes for zone forecasts, 6 hours for the zone list
2. Live BMKG
3. Older disk cache
4. Files bundled in `src/main/resources/fallback/`, available only for `P.A.05` (Aceh),
   `P.AE.09` (Sulawesi Selatan) and `P.AL.04` (Papua)

The bundled files can be weeks old. When a forecast is more than 24 hours old, the app picks the
slot with the closest time of day so the demo still works offline. Because that data does not
describe today's sea, the app marks it as outdated:

- The verdict, the 24-hour window, the route zones and the clearance weather check all show a
  warning when the forecast is more than 3 hours from now.
- A clearance issued on outdated or simulated data is saved as **PROVISIONAL**, with the reason.
  Each clearance also records its forecast source and age (`forecastSource`, `forecastAgeHours`,
  `provisionalReason`), which appear in the log and the CSV export.

The storm simulation toggle replaces real data with a synthetic 24-hour profile: 9 hours of high
waves and wind, 3 hours easing off, then 12 calm hours.

Times are shown in the zone's local time zone (WIB, WITA or WIT).

## HTTP API

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/zones?refresh=true` | Sea zone list grouped by province |
| GET | `/api/vessels/rules` | BMKG limits per vessel class |
| GET | `/api/evaluate?areaCode=P.AE.09&vesselType=SmallFishingBoat` | Verdict for the current hour and 24-hour window analysis for one zone |
| POST | `/api/route` | Evaluate a multi-zone route |
| POST | `/api/clearance` | Request a sailing clearance |
| GET | `/api/clearances` | Issued clearances, newest first |
| GET | `/api/clearances/export` | Clearance log as CSV |

`/api/route` and `/api/clearance` take a JSON body with `areaCodes` and the vessel fields.
`/api/clearance` also takes `crewCount` and `cautionAcknowledged`. Add `simulate=true` (or
`"simulate": true` in the body) to any evaluation endpoint to use the storm simulation.

Example:

```bash
curl -X POST http://localhost:8080/api/clearance -H "Content-Type: application/json" -d '{"vesselType":"SmallFishingBoat","vesselName":"KM Nelayan Sejahtera","maxCrew":6,"crewCount":4,"areaCodes":["P.AE.09"],"cautionAcknowledged":true}'
```

## Project layout

```
src/main/java/com/nelayansafe/
  model/       Vessel and its four subclasses, forecast slots, evaluations, clearances
  service/     BMKG client and caching, 24-hour window and route analysis, clearances, time zones
  exception/   The four custom exceptions
  web/         HTTP server and API handlers
src/main/resources/
  public/      Frontend (index.html, app.js, styles.css)
  fallback/    Bundled offline forecasts
src/test/java/ JUnit 5 tests for vessel rules, exceptions, caching, time zones and routes
```

The server writes clearances to `data/clearances.json` and `data/clearances.csv`, and caches
forecasts in `cache/`. Both folders are created in the directory the app is started from.
