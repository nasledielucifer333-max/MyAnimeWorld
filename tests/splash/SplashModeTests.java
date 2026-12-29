package com.myanimeworld.app.splash;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.TimeZone;

/** Pure-JVM checks for Moscow-time seasonal variant selection. */
public final class SplashModeTests {
    private static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        testMonthToSeason();
        testHourToPhase();
        testDayBoundaries();
        testSeasonBoundaries();
        testMidnightWrapAndLeapDay();
        testTimezoneIndependence();
        testSafeFallback();
        testModeValueHelpers();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static long msk(int y, int month, int d, int h, int min, int sec) {
        return ZonedDateTime.of(y, month, d, h, min, sec, 0, MOSCOW).toInstant().toEpochMilli();
    }

    private static void testMonthToSeason() {
        SplashMode.Season[] expected = {
                SplashMode.Season.WINTER, SplashMode.Season.WINTER, SplashMode.Season.SPRING,
                SplashMode.Season.SPRING, SplashMode.Season.SPRING, SplashMode.Season.SUMMER,
                SplashMode.Season.SUMMER, SplashMode.Season.SUMMER, SplashMode.Season.AUTUMN,
                SplashMode.Season.AUTUMN, SplashMode.Season.AUTUMN, SplashMode.Season.WINTER
        };
        for (int m = 1; m <= 12; m++) {
            check("month " + m + " -> " + expected[m - 1],
                    SplashMode.seasonForMonth(m) == expected[m - 1]);
        }
        check("month 0 rejected", throwsIllegal(() -> SplashMode.seasonForMonth(0)));
        check("month 13 rejected", throwsIllegal(() -> SplashMode.seasonForMonth(13)));
    }

    private static void testHourToPhase() {
        for (int h = 0; h < 24; h++) {
            SplashMode.Phase expected = (h >= 7 && h <= 18) ? SplashMode.Phase.DAY : SplashMode.Phase.NIGHT;
            check("hour " + h + " -> " + expected, SplashMode.phaseForHour(h) == expected);
        }
        check("hour -1 rejected", throwsIllegal(() -> SplashMode.phaseForHour(-1)));
        check("hour 24 rejected", throwsIllegal(() -> SplashMode.phaseForHour(24)));
    }

    private static void testDayBoundaries() {
        check("06:59:59 MSK is night", SplashMode.resolveForMoscow(msk(2026, 7, 15, 6, 59, 59)).phase
                == SplashMode.Phase.NIGHT);
        check("07:00:00 MSK is day", SplashMode.resolveForMoscow(msk(2026, 7, 15, 7, 0, 0)).phase
                == SplashMode.Phase.DAY);
        check("18:59:59 MSK is day", SplashMode.resolveForMoscow(msk(2026, 7, 15, 18, 59, 59)).phase
                == SplashMode.Phase.DAY);
        check("19:00:00 MSK is night", SplashMode.resolveForMoscow(msk(2026, 7, 15, 19, 0, 0)).phase
                == SplashMode.Phase.NIGHT);
        check("23:59:59 MSK is night", SplashMode.resolveForMoscow(msk(2026, 7, 15, 23, 59, 59)).phase
                == SplashMode.Phase.NIGHT);
        check("00:00:00 MSK is night", SplashMode.resolveForMoscow(msk(2026, 7, 15, 0, 0, 0)).phase
                == SplashMode.Phase.NIGHT);
    }

    private static void testSeasonBoundaries() {
        SplashMode winterLast = SplashMode.resolveForMoscow(msk(2026, 2, 28, 23, 59, 59));
        check("Feb 28 23:59 MSK -> winter night",
                winterLast.season == SplashMode.Season.WINTER && winterLast.phase == SplashMode.Phase.NIGHT);

        SplashMode springFirst = SplashMode.resolveForMoscow(msk(2026, 3, 1, 0, 0, 0));
        check("Mar 1 00:00 MSK -> spring night",
                springFirst.season == SplashMode.Season.SPRING && springFirst.phase == SplashMode.Phase.NIGHT);

        SplashMode springDay = SplashMode.resolveForMoscow(msk(2026, 3, 1, 7, 0, 0));
        check("Mar 1 07:00 MSK -> spring day",
                springDay.equals(new SplashMode(SplashMode.Season.SPRING, SplashMode.Phase.DAY)));

        SplashMode springLast = SplashMode.resolveForMoscow(msk(2026, 5, 31, 23, 59, 59));
        check("May 31 23:59 MSK -> spring night", springLast.season == SplashMode.Season.SPRING
                && springLast.phase == SplashMode.Phase.NIGHT);

        SplashMode summerFirst = SplashMode.resolveForMoscow(msk(2026, 6, 1, 0, 0, 0));
        check("Jun 1 00:00 MSK -> summer night", summerFirst.season == SplashMode.Season.SUMMER
                && summerFirst.phase == SplashMode.Phase.NIGHT);

        SplashMode summerLast = SplashMode.resolveForMoscow(msk(2026, 8, 31, 23, 59, 59));
        check("Aug 31 23:59 MSK -> summer night", summerLast.season == SplashMode.Season.SUMMER
                && summerLast.phase == SplashMode.Phase.NIGHT);

        SplashMode autumnFirst = SplashMode.resolveForMoscow(msk(2026, 9, 1, 0, 0, 0));
        check("Sep 1 00:00 MSK -> autumn night", autumnFirst.season == SplashMode.Season.AUTUMN
                && autumnFirst.phase == SplashMode.Phase.NIGHT);

        SplashMode autumnLast = SplashMode.resolveForMoscow(msk(2026, 11, 30, 23, 59, 59));
        check("Nov 30 23:59 MSK -> autumn night", autumnLast.season == SplashMode.Season.AUTUMN
                && autumnLast.phase == SplashMode.Phase.NIGHT);

        SplashMode winterFirst = SplashMode.resolveForMoscow(msk(2026, 12, 1, 0, 0, 0));
        check("Dec 1 00:00 MSK -> winter night", winterFirst.season == SplashMode.Season.WINTER
                && winterFirst.phase == SplashMode.Phase.NIGHT);
    }

    private static void testMidnightWrapAndLeapDay() {
        SplashMode lateAug = SplashMode.resolveForMoscow(msk(2026, 8, 31, 23, 59, 0));
        SplashMode earlySep = SplashMode.resolveForMoscow(msk(2026, 9, 1, 1, 30, 0));
        check("night crossing midnight stays night, season follows calendar day",
                lateAug.equals(new SplashMode(SplashMode.Season.SUMMER, SplashMode.Phase.NIGHT))
                        && earlySep.equals(new SplashMode(SplashMode.Season.AUTUMN, SplashMode.Phase.NIGHT)));

        SplashMode leap = SplashMode.resolveForMoscow(msk(2028, 2, 29, 12, 0, 0));
        check("leap day Feb 29 noon MSK -> winter day",
                leap.equals(new SplashMode(SplashMode.Season.WINTER, SplashMode.Phase.DAY)));
    }

    private static void testTimezoneIndependence() {
        long epoch = msk(2026, 7, 15, 19, 30, 0);
        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));
            SplashMode la = SplashMode.resolveForMoscow(epoch);
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
            SplashMode tokyo = SplashMode.resolveForMoscow(epoch);
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            SplashMode utc = SplashMode.resolveForMoscow(epoch);
            SplashMode expected = new SplashMode(SplashMode.Season.SUMMER, SplashMode.Phase.NIGHT);
            check("device timezone does not affect Moscow mode",
                    la.equals(expected) && tokyo.equals(expected) && utc.equals(expected));
        } finally {
            TimeZone.setDefault(original);
        }
        SplashMode explicit = SplashMode.resolve(epoch, MOSCOW);
        check("resolve(epoch, Moscow) matches Moscow resolver", explicit.equals(
                new SplashMode(SplashMode.Season.SUMMER, SplashMode.Phase.NIGHT)));
    }

    private static void testSafeFallback() {
        SplashMode fallback = SplashMode.resolveOrFallback(0L, null);
        check("null zone falls back without throwing", fallback != null);
        check("fallback forces daytime", fallback.phase == SplashMode.Phase.DAY);
        SplashMode huge = SplashMode.resolveOrFallback(Long.MAX_VALUE, MOSCOW);
        check("extreme epoch resolves or falls back safely", huge != null);
        SplashMode now = SplashMode.resolveNow();
        check("resolveNow is non-null", now != null && now.season != null && now.phase != null);
        check("resolve(null zone) rejected explicitly",
                throwsIllegal(() -> SplashMode.resolve(0L, null)));
    }

    private static void testModeValueHelpers() {
        SplashMode wd = new SplashMode(SplashMode.Season.WINTER, SplashMode.Phase.DAY);
        SplashMode wd2 = new SplashMode(SplashMode.Season.WINTER, SplashMode.Phase.DAY);
        SplashMode sn = new SplashMode(SplashMode.Season.SUMMER, SplashMode.Phase.NIGHT);
        check("equality and hashCode", wd.equals(wd2) && wd.hashCode() == wd2.hashCode() && !wd.equals(sn));
        check("key format", "winter_day".equals(wd.key()) && "summer_night".equals(sn.key()));
        check("Russian labels", "Зимний день".equals(wd.titleRu()) && "Летняя ночь".equals(sn.titleRu())
                && "Весенний день".equals(new SplashMode(SplashMode.Season.SPRING, SplashMode.Phase.DAY).titleRu())
                && "Осенняя ночь".equals(new SplashMode(SplashMode.Season.AUTUMN, SplashMode.Phase.NIGHT).titleRu()));
        SplashMode nulls = new SplashMode(null, null);
        check("null components default safely", nulls.season == SplashMode.Season.WINTER
                && nulls.phase == SplashMode.Phase.DAY && nulls.isDay());
    }

    private static boolean throwsIllegal(Runnable r) {
        try {
            r.run();
            return false;
        } catch (IllegalArgumentException expected) {
            return true;
        }
    }

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
            System.out.println("OK   " + name);
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }
}
