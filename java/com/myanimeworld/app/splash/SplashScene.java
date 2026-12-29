package com.myanimeworld.app.splash;

/**
 * Pure-data visual specifications for the eight seasonal day/night splash scenes.
 *
 * Kept free of Android imports so palettes, particle types and densities can be
 * checked in plain JVM tests and reused by the demo preview. The Android renderer
 * ({@code SplashSceneView}) owns all drawing and animation.
 */
public final class SplashScene {
    private SplashScene() {}

    public enum ParticleKind {
        /** Winter snowflakes. */
        SNOW,
        /** Spring cherry-blossom petals. */
        PETALS,
        /** Summer drifting green leaves / autumn falling golden leaves. */
        LEAVES,
        /** Summer-night glowing fireflies. */
        FIREFLIES
    }

    /** Immutable palette + scene parameters for one (season, day-phase) combination. */
    public static final class Spec {
        public final SplashMode mode;
        public final ParticleKind particles;

        // Sky & atmosphere
        public final int skyTop;
        public final int skyMid;
        public final int skyHorizon;
        public final int hazeColor;
        public final int cloudColor;
        public final int starColor;

        // Landscape layers (far -> foreground)
        public final int farColor;
        public final int midColor;
        public final int nearColor;
        public final int foreColor;

        // Sun / moon
        public final int bodyColor;
        public final int bodyHaloColor;
        public final int bodyCoreColor;

        // Seasonal particles
        public final int particleColorA;
        public final int particleColorB;
        public final int particleColorC;
        public final int fireflyGlowColor;

        // Tree / winter details
        public final int canopyColorA;
        public final int canopyColorB;
        public final int canopyColorC;
        public final int trunkColor;
        public final int snowCapColor;

        // Geometry & density control
        public final float horizon;      // fraction of view height
        public final float bodyX;        // sun/moon center X, fraction of width
        public final float bodyY;        // sun/moon center Y, fraction of height
        public final float speedScale;   // overall ambient motion speed
        public final int starCount;
        public final int cloudCount;
        public final int particleCount;
        public final float particleSizeScale;
        public final boolean pines;
        public final boolean snowCaps;
        public final boolean blossoms;

        Spec(SplashMode mode, ParticleKind particles,
             int skyTop, int skyMid, int skyHorizon, int hazeColor, int cloudColor, int starColor,
             int farColor, int midColor, int nearColor, int foreColor,
             int bodyColor, int bodyHaloColor, int bodyCoreColor,
             int particleColorA, int particleColorB, int particleColorC, int fireflyGlowColor,
             int canopyColorA, int canopyColorB, int canopyColorC, int trunkColor, int snowCapColor,
             float horizon, float bodyX, float bodyY, float speedScale,
             int starCount, int cloudCount, int particleCount, float particleSizeScale,
             boolean pines, boolean snowCaps, boolean blossoms) {
            this.mode = mode;
            this.particles = particles;
            this.skyTop = skyTop;
            this.skyMid = skyMid;
            this.skyHorizon = skyHorizon;
            this.hazeColor = hazeColor;
            this.cloudColor = cloudColor;
            this.starColor = starColor;
            this.farColor = farColor;
            this.midColor = midColor;
            this.nearColor = nearColor;
            this.foreColor = foreColor;
            this.bodyColor = bodyColor;
            this.bodyHaloColor = bodyHaloColor;
            this.bodyCoreColor = bodyCoreColor;
            this.particleColorA = particleColorA;
            this.particleColorB = particleColorB;
            this.particleColorC = particleColorC;
            this.fireflyGlowColor = fireflyGlowColor;
            this.canopyColorA = canopyColorA;
            this.canopyColorB = canopyColorB;
            this.canopyColorC = canopyColorC;
            this.trunkColor = trunkColor;
            this.snowCapColor = snowCapColor;
            this.horizon = horizon;
            this.bodyX = bodyX;
            this.bodyY = bodyY;
            this.speedScale = speedScale;
            this.starCount = starCount;
            this.cloudCount = cloudCount;
            this.particleCount = particleCount;
            this.particleSizeScale = particleSizeScale;
            this.pines = pines;
            this.snowCaps = snowCaps;
            this.blossoms = blossoms;
        }
    }

    private static final SplashMode W_DAY = new SplashMode(SplashMode.Season.WINTER, SplashMode.Phase.DAY);
    private static final SplashMode W_NIGHT = new SplashMode(SplashMode.Season.WINTER, SplashMode.Phase.NIGHT);
    private static final SplashMode SP_DAY = new SplashMode(SplashMode.Season.SPRING, SplashMode.Phase.DAY);
    private static final SplashMode SP_NIGHT = new SplashMode(SplashMode.Season.SPRING, SplashMode.Phase.NIGHT);
    private static final SplashMode SU_DAY = new SplashMode(SplashMode.Season.SUMMER, SplashMode.Phase.DAY);
    private static final SplashMode SU_NIGHT = new SplashMode(SplashMode.Season.SUMMER, SplashMode.Phase.NIGHT);
    private static final SplashMode A_DAY = new SplashMode(SplashMode.Season.AUTUMN, SplashMode.Phase.DAY);
    private static final SplashMode A_NIGHT = new SplashMode(SplashMode.Season.AUTUMN, SplashMode.Phase.NIGHT);

    private static final Spec WINTER_DAY = new Spec(W_DAY, ParticleKind.SNOW,
            0xFF35557C, 0xFF7C9DBC, 0xFFD3E1ED, 0x55E8F2FF, 0x66F2F6FF, 0xFFF4F8FF,
            0xFF7C99B6, 0xFF9CB4CD, 0xFFD2E0EE, 0xFF141826,
            0xFFFFF2D6, 0x99FFE9C4, 0x66FFFFFF,
            0xFFFFFFFF, 0xFFE6F0FF, 0xFFC9DAEE, 0x00FFFFFF,
            0xFFD2E0EE, 0xFFF2F7FF, 0xFFA9BFD4, 0xFF1B2233, 0xFFEAF2FF,
            0.69f, 0.72f, 0.28f, 0.90f,
            0, 4, 44, 1.0f, true, true, false);

    private static final Spec WINTER_NIGHT = new Spec(W_NIGHT, ParticleKind.SNOW,
            0xFF0C1730, 0xFF1B2E4E, 0xFF3A5675, 0x44A9C8E8, 0x3399B4D6, 0xFFEAF0FF,
            0xFF1F3552, 0xFF2A4564, 0xFF4F6E90, 0xFF0B1020,
            0xFFF3F0DE, 0x7799BCFF, 0x33FFFFFF,
            0xFFEAF2FF, 0xFFB8CCE6, 0xFF9FB9D9, 0x00FFFFFF,
            0xFF4F6E90, 0xFFDCE8FA, 0xFF8CA6C4, 0xFF0F1626, 0xFFDCE8FA,
            0.69f, 0.70f, 0.22f, 0.72f,
            46, 3, 50, 1.05f, true, true, false);

    private static final Spec SPRING_DAY = new Spec(SP_DAY, ParticleKind.PETALS,
            0xFF4A82A8, 0xFF8AB6C8, 0xFFF2DAD3, 0x55FFE8DE, 0x77FFF6F2, 0xFFFFFFFF,
            0xFF7998A0, 0xFF6F9B78, 0xFF4F7D5B, 0xFF141A1C,
            0xFFFFF0CC, 0x99FFE2B0, 0x66FFFFFF,
            0xFFFFD1E0, 0xFFF2A9C5, 0xFFFFEAF1, 0x00FFFFFF,
            0xFFF2A9C5, 0xFFFFD3E2, 0xFFD984AA, 0xFF2E2435, 0xFFF0DCE6,
            0.70f, 0.71f, 0.24f, 1.00f,
            0, 4, 20, 1.15f, false, false, true);

    private static final Spec SPRING_NIGHT = new Spec(SP_NIGHT, ParticleKind.PETALS,
            0xFF101735, 0xFF252B53, 0xFF57486C, 0x44E2B8D4, 0x338E9BC4, 0xFFF0ECFF,
            0xFF2A3055, 0xFF2C3D55, 0xFF233141, 0xFF0E0D1A,
            0xFFF4ECFF, 0x77C8B4FF, 0x33FFFFFF,
            0xFFE3BCD0, 0xFFC994B0, 0xFFF0DCE8, 0x00FFFFFF,
            0xFFC994B0, 0xFFE3BCD0, 0xFFA97898, 0xFF1A1526, 0xFFE3BCD0,
            0.70f, 0.71f, 0.22f, 0.72f,
            38, 3, 11, 1.10f, false, false, true);

    private static final Spec SUMMER_DAY = new Spec(SU_DAY, ParticleKind.LEAVES,
            0xFF22669E, 0xFF5AA3CC, 0xFFF4D9A4, 0x55FFE8B0, 0x77FFF8EE, 0xFFFFFFFF,
            0xFF5D8FA4, 0xFF4A8660, 0xFF33694A, 0xFF101B18,
            0xFFFFF7D4, 0x99FFE6A8, 0x66FFFFFF,
            0xFFB8DE8E, 0xFFE7EBA2, 0xFF7FBF6E, 0x00FFFFFF,
            0xFF4E9160, 0xFF6EAC6C, 0xFF2F6648, 0xFF241E2A, 0xFFE0F0D0,
            0.69f, 0.70f, 0.20f, 1.08f,
            0, 4, 14, 1.05f, false, false, false);

    private static final Spec SUMMER_NIGHT = new Spec(SU_NIGHT, ParticleKind.FIREFLIES,
            0xFF08132C, 0xFF12284E, 0xFF2C4A70, 0x44A8C4E4, 0x33879FCC, 0xFFF2F4FF,
            0xFF1A3252, 0xFF1B3C4A, 0xFF152F37, 0xFF081015,
            0xFFF7EED2, 0x66C8D8E8, 0x33FFFFFF,
            0xFFF2F59A, 0xFFD8E87A, 0xFFBFE36A, 0x55F0F28A,
            0xFF1E473C, 0xFF2A5A48, 0xFF15332C, 0xFF0E1820, 0xFFC8DCE8,
            0.69f, 0.68f, 0.20f, 0.85f,
            80, 2, 16, 1.0f, false, false, false);

    private static final Spec AUTUMN_DAY = new Spec(A_DAY, ParticleKind.LEAVES,
            0xFF5F6F98, 0xFFB98768, 0xFFF3C98A, 0x55FFD69A, 0x66FFEAD0, 0xFFFFFFFF,
            0xFF8A6E6E, 0xFF966443, 0xFF744832, 0xFF1A1216,
            0xFFFFE9B8, 0x99FFD08A, 0x66FFFFFF,
            0xFFE8B65C, 0xFFD98B3A, 0xFFC86A32, 0x00FFFFFF,
            0xFFD98B3A, 0xFFE8B65C, 0xFFB85F32, 0xFF2A1D1E, 0xFFF2D8B8,
            0.71f, 0.73f, 0.27f, 0.95f,
            0, 3, 15, 1.05f, false, false, false);

    private static final Spec AUTUMN_NIGHT = new Spec(A_NIGHT, ParticleKind.LEAVES,
            0xFF171322, 0xFF2C2138, 0xFF59403F, 0x44E0B078, 0x336E5870, 0xFFEDE4D2,
            0xFF312A42, 0xFF432F36, 0xFF2C222A, 0xFF100D15,
            0xFFF4E0C2, 0x66E8C08A, 0x33FFFFFF,
            0xFFC08A46, 0xFF9A5C30, 0xFFD8A85C, 0x00FFFFFF,
            0xFF8A5A32, 0xFFA9783E, 0xFF6E422B, 0xFF171018, 0xFFD8B890,
            0.71f, 0.72f, 0.24f, 0.70f,
            44, 2, 11, 1.0f, false, false, false);

    /** Returns the immutable specification for a resolved mode. Never null. */
    public static Spec spec(SplashMode mode) {
        if (mode == null) return WINTER_DAY;
        switch (mode.season) {
            case WINTER:
                return mode.phase == SplashMode.Phase.DAY ? WINTER_DAY : WINTER_NIGHT;
            case SPRING:
                return mode.phase == SplashMode.Phase.DAY ? SPRING_DAY : SPRING_NIGHT;
            case SUMMER:
                return mode.phase == SplashMode.Phase.DAY ? SUMMER_DAY : SUMMER_NIGHT;
            case AUTUMN:
                return mode.phase == SplashMode.Phase.DAY ? AUTUMN_DAY : AUTUMN_NIGHT;
            default:
                return WINTER_DAY;
        }
    }

    /** All eight specs in stable order: winter/spring/summer/autumn × day/night. */
    public static Spec[] allSpecs() {
        return new Spec[]{
                WINTER_DAY, WINTER_NIGHT, SPRING_DAY, SPRING_NIGHT,
                SUMMER_DAY, SUMMER_NIGHT, AUTUMN_DAY, AUTUMN_NIGHT
        };
    }
}
