# NelayanSafe

A maritime sailing-safety and departure-window system for Indonesian waters. It reads BMKG marine
forecasts, evaluates them against per-vessel BMKG wind/wave limits, recommends the safest 24-hour
departure window, checks multi-zone routes for their bottleneck zone, and issues harbor sailing
clearances with a persistent audit log.

## Run it

Requires Java 17+ and Maven.

```bash
mvn test
```

```bash
mvn -q package && java -jar target/nelayansafe.jar
```

Then open http://localhost:8080 (override with the `PORT` environment variable).

Or with Docker:

```bash
docker build -t nelayansafe . && docker run -p 8080:8080 nelayansafe
```

## How safety is decided

Each vessel subclass carries BMKG limits and a polymorphic risk modifier:

| Class | Max wind | Max wave | Modifier (0–15 pts) driven by |
|---|---|---|---|
| `SmallFishingBoat` | 15 kt | 1.25 m | gusts, current vs. drift limit, small-hull GT |
| `BargeVessel` | 16 kt | 1.50 m | current drag, gusts, cargo load |
| `PassengerFerry` | 21 kt | 2.50 m | roll × passenger occupancy, gusts |
| `CargoShip` | 27 kt | 4.00 m | windage from TEU capacity, gusts |

- **DO NOT SAIL**: wind or wave at/above the limit.
- **CAUTION**: ≥ 75% of either limit, gusts at/above the wind limit, or current ≥ 2 kt.
- **Risk score** = `85 × max(wind/limit, wave/limit)` + modifier, clamped to 0–100.

A clearance is refused if crew/cargo/passengers exceed capacity (`VesselOvercapacityException`),
life jackets or radio are missing (`MissingSafetyGearException`), or any route zone is DO NOT SAIL
or CAUTION without captain acknowledgment (`UnsafeSeaConditionException`).

## Forecast data sources

Forecasts are fetched from `maritim.bmkg.go.id` through a fallback chain:
fresh disk cache (15 min) → live BMKG → stale disk cache → bundled files in
`src/main/resources/fallback/`. Bundled data exists only for `P.A.05`, `P.AE.09` and `P.AL.04`.

Every clearance records the data it was based on (`forecastSource`, `forecastAgeHours`). A clearance
is marked **PROVISIONAL**, with a `provisionalReason`, when it was issued on the simulated storm
profile or on a forecast slot more than 3 hours from the issue time (for example, old bundled
fallback data while BMKG is unreachable). This is shown in the UI and exported in the CSV.

## HTTP API

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/zones?refresh=` | Sea zone catalog grouped by province |
| GET | `/api/vessels/rules` | BMKG thresholds per vessel class |
| GET | `/api/evaluate?areaCode=&vesselType=&…` | Current verdict + 24h window analysis for one zone |
| POST | `/api/route` | Multi-zone route evaluation (`areaCodes`, vessel fields) |
| POST | `/api/clearance` | Request a sailing clearance (adds `crewCount`, `cautionAcknowledged`) |
| GET | `/api/clearances` | Issued clearances (newest first) |
| GET | `/api/clearances/export` | Clearance log as CSV |

Pass `simulate=true` to `/api/evaluate`, `/api/route` or `/api/clearance` to use the built-in
storm demo profile instead of real data.

Clearances persist to `data/clearances.json` and `data/clearances.csv`; forecast cache lives in
`cache/`. Both directories are created relative to the working directory.
