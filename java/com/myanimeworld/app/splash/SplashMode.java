package com.myanimeworld.app.splash;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

/**
 * Central, deterministic selection of the splash scene variant.
 *
 * Time of day and season are always derived in Moscow time (Europe/Moscow),
 * independent of the device timezone. No location, network or permissions are used.
 *
 * Day: 07:00–18:59, Night: 19:00–06:59 (crossing midnight belongs to the night of
 * the current Moscow calendar day, so the season follows that day's month).
 */
public final class SplashMode {
    public enum Season {
        WINTER("Зима"),
        SPRING("Весна"),
        SUMMER("Лето"),
        AUTUMN("Осень");

        public final String ruLabel;

        Season(String ruLabel) { this.ruLabel = ruLabel; }
    }

    public enum Phase {
        DAY("день"),
        NIGHT("ночь");

        public final String ruLabel;

        Phase(String ruLabel) { this.ruLabel = ruLabel; }
    }

    public static final String MOSCOW_ZONE_ID = "Europe/Moscow";
    private static final ZoneId MOSCOW_ZONE = ZoneId.of(MOSCOW_ZONE_ID);

    public final Season season;
    public final Phase phase;

    public SplashMode(Season season, Phase phase) {
        if (season == null) season = Season.WINTER;
        if (phase == null) phase = Phase.DAY;
        this.season = season;
        this.phase = phase;
    }

    /** Season by the Moscow calendar month: Dec–Feb winter, Mar–May spring, Jun–Aug summer, Sep–Nov autumn. */
    public static Season seasonForMonth(int month) {
        if (month < 1 || month > 12) throw new IllegalArgumentException("month must be 1..12: " + month);
        if (month == 12 || month <= 2) return Season.WINTER;
        if (month <= 5) return Season.SPRING;
        if (month <= 8) return Season.SUMMER;
        return Season.AUTUMN;
    }

    /** Day 07:00–18:59, night 19:00–06:59. */
    public static Phase phaseForHour(int hour) {
        if (hour < 0 || hour > 23) throw new IllegalArgumentException("hour must be 0..23: " + hour);
        return (hour >= 7 && hour <= 18) ? Phase.DAY : Phase.NIGHT;
    }

    /** Resolves the mode for an instant in the given timezone. */
    public static SplashMode resolve(long epochMs, ZoneId zone) {
        if (zone == null) throw new IllegalArgumentException("zone");
        ZonedDateTime dt = Instant.ofEpochMilli(epochMs).atZone(zone);
        return new SplashMode(seasonForMonth(dt.getMonthValue()), phaseForHour(dt.getHour()));
    }

    /**
     * Resolves for the given epoch in Moscow time, falling back to a safe DAYTIME
     * mode if the Moscow timezone or instant cannot be resolved for any reason.
     */
    public static SplashMode resolveOrFallback(long epochMs, ZoneId zone) {
        try {
            return resolve(epochMs, zone);
        } catch (Throwable ignored) {
            // Fallback: keep the season from UTC if possible, but always force daytime.
            try {
                ZonedDateTime utc = Instant.ofEpochMilli(epochMs).atZone(ZoneOffset.UTC);
                return new SplashMode(seasonForMonth(utc.getMonthValue()), Phase.DAY);
            } catch (Throwable alsoIgnored) {
                return new SplashMode(Season.WINTER, Phase.DAY);
            }
        }
    }

    /**
     * Resolves the mode for an epoch timestamp in Moscow time. The result never
     * depends on the JVM/device default timezone. Safe fallback: daytime.
     */
    public static SplashMode resolveForMoscow(long epochMs) {
        return resolveOrFallback(epochMs, MOSCOW_ZONE);
    }

    /** Resolves the mode for the current moment in Moscow time. Safe fallback: daytime. */
    public static SplashMode resolveNow() {
        long now;
        try {
            now = System.currentTimeMillis();
        } catch (Throwable ignored) {
            return new SplashMode(Season.WINTER, Phase.DAY);
        }
        return resolveForMoscow(now);
    }

    public boolean isDay() { return phase == Phase.DAY; }

    /** Human-readable Russian label, e.g. «Зимний день» / «Летняя ночь». */
    public String titleRu() {
        boolean night = phase == Phase.NIGHT;
        switch (season) {
            case WINTER: return (night ? "Зимняя ночь" : "Зимний день");
            case SPRING: return (night ? "Весенняя ночь" : "Весенний день");
            case SUMMER: return (night ? "Летняя ночь" : "Летний день");
            case AUTUMN: return (night ? "Осенняя ночь" : "Осенний день");
            default: return night ? "Зимняя ночь" : "Зимний день";
        }
    }

    public String key() { return season.name().toLowerCase() + "_" + phase.name().toLowerCase(); }

    @Override public String toString() { return season + "_" + phase; }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SplashMode)) return false;
        SplashMode other = (SplashMode) o;
        return season == other.season && phase == other.phase;
    }

    @Override public int hashCode() {
        return 31 * season.hashCode() + phase.hashCode();
    }
}
