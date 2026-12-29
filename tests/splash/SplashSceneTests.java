package com.myanimeworld.app.splash;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.HashSet;

/** Pure-JVM checks for the eight scene specs and renderer architecture contracts. */
public final class SplashSceneTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testEightUniqueVariants();
        testParticleRulesAndBounds();
        testPaletteAndGeometrySanity();
        testSourceContracts();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testEightUniqueVariants() {
        SplashScene.Spec[] all = SplashScene.allSpecs();
        check("exactly 8 scene specs", all.length == 8);
        HashSet<SplashMode> modes = new HashSet<SplashMode>();
        HashSet<String> palettes = new HashSet<String>();
        for (SplashScene.Spec spec : all) {
            modes.add(spec.mode);
            palettes.add(spec.skyTop + ":" + spec.skyMid + ":" + spec.skyHorizon + ":"
                    + spec.farColor + ":" + spec.nearColor + ":" + spec.bodyColor);
            check("spec(mode) returns matching singleton: " + spec.mode,
                    SplashScene.spec(spec.mode) == spec);
            check("mode label present: " + spec.mode, spec.mode.titleRu().length() > 3);
        }
        check("all 8 season x phase combinations present", modes.size() == 8);
        for (SplashMode.Season season : SplashMode.Season.values()) {
            for (SplashMode.Phase phase : SplashMode.Phase.values()) {
                check("covered " + season + "_" + phase,
                        modes.contains(new SplashMode(season, phase)));
            }
        }
        check("all 8 palettes are distinct", palettes.size() == 8);
        check("null mode falls back to a valid spec", SplashScene.spec(null) != null);
    }

    private static void testParticleRulesAndBounds() {
        for (SplashScene.Spec spec : SplashScene.allSpecs()) {
            String id = spec.mode.key();
            check(id + ": particle density bounded (<=60)", spec.particleCount > 0 && spec.particleCount <= 60);
            check(id + ": cloud count bounded (<=6)", spec.cloudCount >= 0 && spec.cloudCount <= 6);
            check(id + ": stars bounded (<=120)", spec.starCount >= 0 && spec.starCount <= 120);
            check(id + ": motion speed positive", spec.speedScale > 0f && spec.speedScale <= 1.3f);
            check(id + ": size scale sane", spec.particleSizeScale >= 0.8f && spec.particleSizeScale <= 1.3f);

            if (spec.mode.season == SplashMode.Season.WINTER) {
                check(id + ": uses snow particles", spec.particles == SplashScene.ParticleKind.SNOW
                        && spec.snowCaps && spec.pines && !spec.blossoms);
            } else if (spec.mode.season == SplashMode.Season.SPRING) {
                check(id + ": uses petals and blossoms", spec.particles == SplashScene.ParticleKind.PETALS
                        && spec.blossoms && !spec.pines && !spec.snowCaps);
            } else if (spec.mode.season == SplashMode.Season.SUMMER) {
                if (spec.mode.isDay()) {
                    check(id + ": summer day uses drifting leaves", spec.particles == SplashScene.ParticleKind.LEAVES);
                } else {
                    check(id + ": summer night uses fireflies", spec.particles == SplashScene.ParticleKind.FIREFLIES);
                }
                check(id + ": no winter/blossom flags", !spec.pines && !spec.snowCaps && !spec.blossoms);
            } else {
                check(id + ": autumn uses falling leaves", spec.particles == SplashScene.ParticleKind.LEAVES
                        && !spec.pines && !spec.snowCaps && !spec.blossoms);
            }

            if (spec.mode.isDay()) {
                check(id + ": daytime has no stars", spec.starCount == 0);
            } else {
                check(id + ": night has stars", spec.starCount > 0);
            }
        }
    }

    private static void testPaletteAndGeometrySanity() {
        for (SplashScene.Spec spec : SplashScene.allSpecs()) {
            String id = spec.mode.key();
            int[] colors = {
                    spec.skyTop, spec.skyMid, spec.skyHorizon, spec.hazeColor, spec.cloudColor, spec.starColor,
                    spec.farColor, spec.midColor, spec.nearColor, spec.foreColor,
                    spec.bodyColor, spec.bodyHaloColor, spec.bodyCoreColor,
                    spec.particleColorA, spec.particleColorB, spec.particleColorC, spec.fireflyGlowColor,
                    spec.canopyColorA, spec.canopyColorB, spec.canopyColorC, spec.trunkColor, spec.snowCapColor
            };
            boolean opaqueCore = (spec.skyTop >>> 24) == 0xFF && (spec.skyMid >>> 24) == 0xFF
                    && (spec.skyHorizon >>> 24) == 0xFF && (spec.farColor >>> 24) == 0xFF
                    && (spec.midColor >>> 24) == 0xFF && (spec.nearColor >>> 24) == 0xFF
                    && (spec.foreColor >>> 24) == 0xFF && (spec.bodyColor >>> 24) == 0xFF;
            // Every palette entry must carry some alpha, otherwise a layer/particle would be invisible.
            boolean allVisible = true;
            for (int c : colors) if ((c >>> 24) == 0 && c != spec.fireflyGlowColor) allVisible = false;
            check(id + ": opaque landscape and visible palette", opaqueCore && allVisible);
            check(id + ": horizon in mid-lower frame", spec.horizon >= 0.55f && spec.horizon <= 0.85f);
            check(id + ": celestial body in upper frame", spec.bodyX > 0.05f && spec.bodyX < 0.95f
                    && spec.bodyY > 0.08f && spec.bodyY < 0.45f);
            boolean bodyVisible = (spec.bodyColor & 0xFFFFFF) != (spec.skyMid & 0xFFFFFF);
            check(id + ": sun/moon contrasts with sky", bodyVisible);
        }
        SplashScene.Spec winterDay = SplashScene.spec(new SplashMode(SplashMode.Season.WINTER, SplashMode.Phase.DAY));
        SplashScene.Spec winterNight = SplashScene.spec(new SplashMode(SplashMode.Season.WINTER, SplashMode.Phase.NIGHT));
        int wdLum = luminance(winterDay.skyHorizon);
        int wnLum = luminance(winterNight.skyHorizon);
        check("winter day is brighter than winter night", wdLum > wnLum + 40);
        SplashScene.Spec summerDay = SplashScene.spec(new SplashMode(SplashMode.Season.SUMMER, SplashMode.Phase.DAY));
        SplashScene.Spec summerNight = SplashScene.spec(new SplashMode(SplashMode.Season.SUMMER, SplashMode.Phase.NIGHT));
        check("summer day is brighter than summer night",
                luminance(summerDay.skyMid) > luminance(summerNight.skyMid) + 40);
        SplashScene.Spec autumnDay = SplashScene.spec(new SplashMode(SplashMode.Season.AUTUMN, SplashMode.Phase.DAY));
        int r = (autumnDay.skyHorizon >> 16) & 0xFF, b = autumnDay.skyHorizon & 0xFF;
        check("autumn day sky is warm (red > blue)", r > b + 30);
    }

    private static int luminance(int color) {
        int r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF;
        return (r * 299 + g * 587 + b * 114) / 1000;
    }

    private static void testSourceContracts() throws Exception {
        String modeSrc = read(new File("java/com/myanimeworld/app/splash/SplashMode.java"));
        String sceneSrc = read(new File("java/com/myanimeworld/app/splash/SplashScene.java"));
        String viewSrc = read(new File("java/com/myanimeworld/app/splash/SplashSceneView.java"));
        String loaderSrc = read(new File("java/com/myanimeworld/app/splash/SplashLoaderView.java"));
        String overlaySrc = read(new File("java/com/myanimeworld/app/SplashOverlay.java"));
        String mainSrc = read(new File("java/com/myanimeworld/app/MainActivity.java"));

        check("mode layer is Android-free", !modeSrc.contains("import android."));
        check("scene spec layer is Android-free", !sceneSrc.contains("import android."));
        check("mode layer pins Europe/Moscow", modeSrc.contains("\"Europe/Moscow\"")
                && modeSrc.contains("ZoneId.of(MOSCOW_ZONE_ID)"));
        check("mode layer has no device-zone reads", !modeSrc.contains("ZoneId.systemDefault")
                && !modeSrc.contains("TimeZone.getDefault"));
        check("mode layer uses no network/location", !modeSrc.contains("Location")
                && !modeSrc.contains("HttpURLConnection") && !modeSrc.contains("java.net"));

        check("scene view allocates no objects in onDraw",
                onDrawBody(viewSrc, "@Override protected void onDraw(Canvas canvas)", "private void drawStars")
                        .indexOf("new ") < 0);
        check("scene view has bounded particle table", viewSrc.contains("pX0 = new float[pCount]")
                && viewSrc.contains("pSize = new float[pCount]") && viewSrc.contains("pAlpha = new float[pCount]"));
        check("scene view uses frame-synced postOnAnimation", viewSrc.contains("postOnAnimation(frameRunnable)"));
        check("scene view stops loop on detach", viewSrc.contains("@Override protected void onDetachedFromWindow()")
                && viewSrc.contains("cancelTick();"));
        check("scene view pauses when window hidden", viewSrc.contains("onWindowVisibilityChanged(int visibility)"));
        check("scene view supports reduced-motion static frame", viewSrc.contains("setReducedMotion(boolean reduced)")
                && viewSrc.contains("if (!running || reducedMotion || scheduled) return;"));
        check("scene view draws layered environment", viewSrc.contains("drawStars(") && viewSrc.contains("drawClouds(")
                && viewSrc.contains("drawPath(farPath") && viewSrc.contains("drawPath(midPath")
                && viewSrc.contains("drawPath(nearPath") && viewSrc.contains("drawTree(")
                && viewSrc.contains("drawParticles(") && viewSrc.contains("drawPath(forePath"));
        check("scene view has parallax layer offsets", viewSrc.contains("farDx") && viewSrc.contains("midDx")
                && viewSrc.contains("nearDx") && viewSrc.contains("foreDx"));
        check("scene view has four particle renderers", viewSrc.contains("ParticleKind.SNOW")
                && viewSrc.contains("ParticleKind.PETALS") && viewSrc.contains("ParticleKind.LEAVES")
                && viewSrc.contains("ParticleKind.FIREFLIES") && viewSrc.contains("drawPath(leafPath, pp)"));

        check("loader is bounded and allocation-light",
                onDrawBody(loaderSrc, "@Override protected void onDraw(Canvas canvas)", "}")
                        .indexOf("new ") < 0);
        check("loader respects reduced motion", loaderSrc.contains("setReducedMotion(boolean reduced)")
                && loaderSrc.contains("if (!running || reducedMotion) return;"));
        check("loader stops on detach", loaderSrc.contains("onDetachedFromWindow()") && loaderSrc.contains("cancelTick();"));

        check("overlay resolves mode through centralized resolver",
                overlaySrc.contains("SplashMode.resolveNow()") && overlaySrc.contains("SplashSceneView")
                && overlaySrc.contains("SplashLoaderView"));
        check("overlay dismisses on app readiness instead of fixed hold",
                overlaySrc.contains("void onAppReady()") && overlaySrc.contains("if (appReady) dismiss();"));
        check("overlay stops scene and loader on finish/cancel",
                overlaySrc.contains("sceneView.stop();") && overlaySrc.contains("loaderView.stop();"));
        check("overlay honors reduced motion", overlaySrc.contains("ValueAnimator.areAnimatorsEnabled()"));
        check("overlay has no blocking sleeps", !overlaySrc.contains("Thread.sleep")
                && !overlaySrc.contains("SystemClock.sleep"));
        check("overlay keeps timer-only exit failsafe", overlaySrc.contains("exitFallbackRunnable")
                && overlaySrc.contains("finish();") && !overlaySrc.contains("withEndAction"));

        int finishInit = mainSrc.indexOf("private void finishInitialization");
        int switchTab = mainSrc.indexOf("switchTab(pendingOpenTab);", finishInit);
        int ready = mainSrc.indexOf("splash.onAppReady();", finishInit);
        check("MainActivity reports readiness after home UI is built",
                finishInit > 0 && switchTab > finishInit && ready > switchTab);
        check("MainActivity initializes splash before async work",
                mainSrc.indexOf("if (savedInstanceState == null) showSplash();")
                        < mainSrc.indexOf("initializeAsync();"));
    }

    private static String onDrawBody(String src, String startMarker, String endMarker) {
        int start = src.indexOf(startMarker);
        if (start < 0) return "";
        int end = src.indexOf(endMarker, start + startMarker.length());
        if (end < 0) end = src.length();
        return src.substring(start + startMarker.length(), end);
    }

    private static String read(File file) throws Exception {
        FileInputStream in = new FileInputStream(file);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) >= 0) if (count > 0) out.write(buffer, 0, count);
            return new String(out.toByteArray(), "UTF-8");
        } finally {
            in.close();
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
