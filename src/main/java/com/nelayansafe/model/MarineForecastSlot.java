package com.nelayansafe.model;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;

public class MarineForecastSlot {
    /** BMKG slot timestamp format, e.g. "2026-11-21 04:00 UTC". */
    public static final DateTimeFormatter TIME_UTC_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'");

    private String timeUtc;
    private String timeLocal;
    private String weather;
    private double tempAvg;
    private double rhAvg;
    private String windFrom;
    private double windSpeed;
    private double windGust;
    private String waveCat;
    private double waveHeight;
    private String currentTo;
    private double currentSpeed;

    public MarineForecastSlot(String timeUtc, String timeLocal, String weather,
                              double tempAvg, double rhAvg, String windFrom,
                              double windSpeed, double windGust, String waveCat,
                              double waveHeight, String currentTo, double currentSpeed) {
        if (waveHeight < 0 || windSpeed < 0 || windGust < 0 || currentSpeed < 0) {
            throw new IllegalArgumentException("Weather measurements cannot be negative.");
        }
        this.timeUtc = timeUtc;
        this.timeLocal = timeLocal;
        this.weather = weather;
        this.tempAvg = tempAvg;
        this.rhAvg = rhAvg;
        this.windFrom = windFrom;
        this.windSpeed = windSpeed;
        this.windGust = windGust;
        this.waveCat = waveCat;
        this.waveHeight = waveHeight;
        this.currentTo = currentTo;
        this.currentSpeed = currentSpeed;
    }

    /** Parses {@link #getTimeUtc()} into an Instant; empty when the timestamp is missing or malformed. */
    public Optional<Instant> parseTimeUtc() {
        if (timeUtc == null || timeUtc.isBlank()) return Optional.empty();
        try {
            return Optional.of(LocalDateTime.parse(timeUtc.trim(), TIME_UTC_FORMAT).toInstant(ZoneOffset.UTC));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    public String getTimeUtc() { return timeUtc; }
    public String getTimeLocal() { return timeLocal; }
    public String getWeather() { return weather; }
    public double getTempAvg() { return tempAvg; }
    public double getRhAvg() { return rhAvg; }
    public String getWindFrom() { return windFrom; }
    public double getWindSpeed() { return windSpeed; }
    public double getWindGust() { return windGust; }
    public String getWaveCat() { return waveCat; }
    public double getWaveHeight() { return waveHeight; }
    public String getCurrentTo() { return currentTo; }
    public double getCurrentSpeed() { return currentSpeed; }
}
