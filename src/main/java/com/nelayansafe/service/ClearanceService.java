package com.nelayansafe.service;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.nelayansafe.exception.MissingSafetyGearException;
import com.nelayansafe.exception.UnsafeSeaConditionException;
import com.nelayansafe.exception.VesselOvercapacityException;
import com.nelayansafe.model.RouteEvaluation;
import com.nelayansafe.model.SafetyStatus;
import com.nelayansafe.model.SailingClearance;
import com.nelayansafe.model.Vessel;
import com.nelayansafe.model.MarineForecastSlot;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

public class ClearanceService {
    private static final DateTimeFormatter ID_DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    /** A forecast slot further than this from the issue time is treated as outdated. */
    public static final long MAX_FORECAST_AGE_HOURS = 3L;

    private record ForecastProvenance(String source, Integer ageHours, String provisionalReason) {}

    private final Path dataDir;
    private final Path jsonFile;
    private final Path csvFile;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final List<SailingClearance> logs = new ArrayList<>();
    private final Clock clock;

    public ClearanceService() {
        this(Path.of("data"));
    }

    public ClearanceService(Path dataDir) {
        this(dataDir, Clock.systemUTC());
    }

    public ClearanceService(Path dataDir, Clock clock) {
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.dataDir = dataDir != null ? dataDir : Path.of("data");
        this.jsonFile = this.dataDir.resolve("clearances.json");
        this.csvFile = this.dataDir.resolve("clearances.csv");
        try {
            Files.createDirectories(this.dataDir);
            if (Files.exists(this.jsonFile)) {
                String json = Files.readString(this.jsonFile, StandardCharsets.UTF_8);
                Type listType = new TypeToken<List<SailingClearance>>() {}.getType();
                List<SailingClearance> loaded = gson.fromJson(json, listType);
                if (loaded != null) {
                    logs.addAll(loaded);
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[Clearance] Could not load existing clearance log from " + jsonFile + ": " + e);
        }
    }

    public synchronized SailingClearance requestClearance(
            Vessel vessel,
            int crewCount,
            RouteEvaluation routeEval,
            String recommendedWindow,
            boolean cautionAcknowledged)
            throws VesselOvercapacityException, MissingSafetyGearException, UnsafeSeaConditionException {

        // 1. Capacity & mandatory safety gear guardrails
        vessel.validateEquipmentAndCapacity(crewCount);

        // 2. Weather guardrail
        if (routeEval.getOverallStatus() == SafetyStatus.DO_NOT_SAIL) {
            throw new UnsafeSeaConditionException(
                String.format("Clearance DENIED due to DO_NOT_SAIL weather at %s (%s). Risk Score: %d/100. %s",
                    routeEval.getBottleneckAreaName(),
                    routeEval.getBottleneckAreaCode(),
                    routeEval.getHighestRiskScore(),
                    routeEval.getSummary()));
        }

        if (routeEval.getOverallStatus() == SafetyStatus.CAUTION && !cautionAcknowledged) {
            throw new UnsafeSeaConditionException(
                String.format("Clearance paused at CAUTION gate (%s, Risk Score %d/100). Captain must tick caution acknowledgment to proceed.",
                    routeEval.getBottleneckAreaName(), routeEval.getHighestRiskScore()));
        }

        List<String> codes = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (RouteEvaluation.ZoneSegment seg : routeEval.getSegments()) {
            codes.add(seg.getAreaCode());
            names.add(seg.getAreaName());
        }

        IndonesianTimezoneResolver.TimezoneInfo tz = IndonesianTimezoneResolver.WIB;
        if (!routeEval.getSegments().isEmpty()) {
            RouteEvaluation.ZoneSegment origin = routeEval.getSegments().get(0);
            tz = IndonesianTimezoneResolver.resolve(origin.getProvince(), origin.getAreaName());
        }

        ZonedDateTime nowLocal = ZonedDateTime.now(clock).withZoneSameInstant(tz.zoneId());
        String clearanceId = String.format("CLR-%s-%03d", nowLocal.format(ID_DATE_FMT), logs.size() + 1);
        SailingClearance clearance = new SailingClearance(
                clearanceId,
                vessel,
                crewCount,
                codes,
                names,
                routeEval.getHighestRiskScore(),
                routeEval.getOverallStatus(),
                recommendedWindow == null || recommendedWindow.isBlank() ? "Immediate window checked" : recommendedWindow,
                cautionAcknowledged,
                IndonesianTimezoneResolver.formatLog(nowLocal, tz),
                tz.displayLabel()
        );
        ForecastProvenance provenance = assessForecastProvenance(routeEval, clock.instant());
        clearance.setForecastProvenance(provenance.source(), provenance.ageHours(), provenance.provisionalReason());

        logs.add(0, clearance);
        persistAll();
        return clearance;
    }

    /**
     * Summarises which data the route decision was based on, so a clearance issued from
     * a simulated storm profile or an outdated offline forecast is never mistaken for a live one.
     */
    private ForecastProvenance assessForecastProvenance(RouteEvaluation routeEval, Instant now) {
        String source = "LIVE_BMKG";
        long maxAgeMinutes = 0;
        boolean undated = false;

        for (RouteEvaluation.ZoneSegment seg : routeEval.getSegments()) {
            String mode = seg.getDataSourceMode();
            if ("SIMULATED_STORM".equals(mode)) {
                source = "SIMULATED_STORM";
            } else if ("OFFLINE_CACHE".equals(mode) && !"SIMULATED_STORM".equals(source)) {
                source = "OFFLINE_CACHE";
            }

            MarineForecastSlot slot = seg.getCurrentSlot();
            Optional<Instant> slotTime = slot == null ? Optional.empty() : slot.parseTimeUtc();
            if (slotTime.isEmpty()) {
                undated = true;
            } else {
                maxAgeMinutes = Math.max(maxAgeMinutes, Math.abs(Duration.between(slotTime.get(), now).toMinutes()));
            }
        }

        Integer ageHours = undated ? null : (int) (maxAgeMinutes / 60);
        String reason = null;
        if ("SIMULATED_STORM".equals(source)) {
            reason = "Issued on the SIMULATED storm demo profile, not real BMKG data. Not valid for an actual departure.";
        } else if (undated) {
            reason = "Forecast slot time could not be verified. Re-check live BMKG data before departure.";
        } else if (maxAgeMinutes > MAX_FORECAST_AGE_HOURS * 60) {
            String age = ageHours >= 48 ? (ageHours / 24) + " days" : ageHours + " hours";
            reason = "Forecast data is " + age + " out of date (offline fallback). Re-check live BMKG data before departure.";
        }
        return new ForecastProvenance(source, ageHours, reason);
    }

    public synchronized List<SailingClearance> getAllClearances() {
        return Collections.unmodifiableList(new ArrayList<>(logs));
    }

    public synchronized String generateCsvContent() {
        StringBuilder sb = new StringBuilder();
        sb.append("clearance_id,vessel_id,vessel_name,vessel_type,crew_count,max_crew,life_jackets,working_radio,route_zones,risk_score,safety_status,caution_acknowledged,recommended_window,issued_local_time,forecast_source,forecast_age_hours,provisional_reason\n");
        for (SailingClearance c : logs) {
            sb.append(csv(c.getClearanceId())).append(',')
              .append(csv(c.getVesselId())).append(',')
              .append(csv(c.getVesselName())).append(',')
              .append(csv(c.getVesselType())).append(',')
              .append(c.getCrewCount()).append(',')
              .append(c.getMaxCrewCapacity()).append(',')
              .append(c.isHasLifeJackets()).append(',')
              .append(c.isHasWorkingRadio()).append(',')
              .append(csv(String.join(" -> ", c.getRouteZoneCodes()))).append(',')
              .append(c.getRiskScore()).append(',')
              .append(c.getSafetyStatus()).append(',')
              .append(c.isCautionAcknowledged()).append(',')
              .append(csv(c.getRecommendedWindow())).append(',')
              .append(csv(c.getIssuedTimestampLocal())).append(',')
              .append(csv(c.getForecastSource())).append(',')
              .append(c.getForecastAgeHours() == null ? "" : c.getForecastAgeHours()).append(',')
              .append(csv(c.getProvisionalReason())).append('\n');
        }
        return sb.toString();
    }

    private void persistAll() {
        try {
            Files.createDirectories(dataDir);
            Files.writeString(jsonFile, gson.toJson(logs), StandardCharsets.UTF_8);
            Files.writeString(csvFile, generateCsvContent(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("[Clearance] Failed to persist clearance log to " + dataDir + ": " + e);
        }
    }

    private String csv(String s) {
        if (s == null) return "\"\"";
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }
}
