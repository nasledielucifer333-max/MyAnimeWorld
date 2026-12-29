package com.myanimeworld.app.ui;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure-JVM source/runtime contracts for the winter New Year decor (snow, garlands, tree). */
public final class WinterDecorTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testSnowfallView();
        testGarlandView();
        testNewYearTreeView();
        testMainActivityWiring();
        testScreensIntegrateDecorInWinterOnly();
        testRuntimeToggle();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testSnowfallView() throws Exception {
        String src = read(new File("java/com/myanimeworld/app/winter/SnowfallView.java"));
        check("snow: is a lightweight custom View", src.contains("public final class SnowfallView extends View")
                && src.contains("setWillNotDraw(false)"));
        int maxFlakes = intConst(src, "MAX_FLAKES");
        check("snow: flake table is bounded and modest", maxFlakes >= 16 && maxFlakes <= 32
                && src.contains("static final int MAX_FLAKES = 26;"));
        long frameMs = longConst(src, "FRAME_MS");
        check("snow: frame rate is smooth and capped", frameMs >= 14L && frameMs <= 50L
                && src.contains("postDelayed(frameRunnable, FRAME_MS)"));
        check("snow: never consumes touches", src.contains("setClickable(false)")
                && src.contains("setFocusable(false)")
                && src.contains("setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO)")
                && src.contains("public boolean onTouchEvent(MotionEvent event)")
                && src.contains("return false;"));
        check("snow: frame loop pauses on hide/detach and is lifecycle-safe",
                src.contains("@Override protected void onAttachedToWindow()")
                        && src.contains("@Override protected void onDetachedFromWindow()")
                        && src.contains("onWindowVisibilityChanged(int visibility)")
                        && src.contains("cancelTick();")
                        && src.contains("removeCallbacks(frameRunnable);")
                        && src.contains("if (!running || reducedMotion || scheduled) return;")
                        && src.contains("if (!isAttachedToWindow() || getWindowVisibility() != VISIBLE) return;")
                        && src.contains("running = false;"));
        check("snow: honors system reduced motion with a static frame",
                src.contains("ValueAnimator.areAnimatorsEnabled()")
                        && src.contains("setReducedMotion(boolean reduced)")
                        && src.contains("if (reducedMotion) return 0L;"));
        String onDraw = between(src,
                "@Override protected void onDraw(Canvas canvas)", "\n}");
        check("snow: onDraw allocates no objects", onDraw.length() > 0 && onDraw.indexOf("new ") < 0);
        check("snow: uses pre-allocated paints and arrays",
                src.contains("private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);")
                        && src.contains("private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);")
                        && src.contains("private final float[] x0 = new float[MAX_FLAKES];")
                        && src.contains("private final float[] speed = new float[MAX_FLAKES];")
                        && src.contains("private final float[] sway = new float[MAX_FLAKES];")
                        && src.contains("private final float[] alpha = new float[MAX_FLAKES];"));
        check("snow: has depth layers and gentle motion",
                src.contains("Far layer") && src.contains("Middle layer") && src.contains("Near layer")
                        && src.contains("float swayX = (float) Math.sin(")
                        && src.contains("haloPaint.setAlpha(a / 4);")
                        && src.contains("twinkle"));
        check("snow: detailed shapes and smooth time-based motion",
                src.contains("SHAPE_DOT") && src.contains("SHAPE_CRYSTAL") && src.contains("SHAPE_SPARK")
                        && src.contains("drawLine(")
                        && src.contains("tSec * swayFreq[i]") && src.contains("tSec * drift[i]")
                        && src.contains("speed[i]"));
        check("snow: takes flake colours from Theme tokens",
                src.contains("Theme.COLOR_ON_BG") && src.contains("Theme.COLOR_SECONDARY")
                        && src.contains("Theme.COLOR_PRIMARY_LIGHT"));
        check("snow: has no blocking sleeps or resource ids",
                !src.contains("Thread.sleep") && !src.contains("SystemClock.sleep")
                        && !src.contains("R.drawable") && !src.contains("R.id"));
    }

    private static void testGarlandView() throws Exception {
        String src = read(new File("java/com/myanimeworld/app/winter/GarlandView.java"));
        check("garland: is a lightweight custom View", src.contains("public final class GarlandView extends View")
                && src.contains("setWillNotDraw(false)"));
        check("garland: never consumes touches or accessibility focus",
                src.contains("setClickable(false)") && src.contains("setFocusable(false)")
                        && src.contains("setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO)"));
        check("garland: twinkles with a safe capped animation loop",
                src.contains("postDelayed(frameRunnable, FRAME_MS)")
                        && src.contains("removeCallbacks(frameRunnable);")
                        && src.contains("if (!running || reducedMotion || scheduled) return;")
                        && src.contains("onWindowVisibilityChanged(int visibility)")
                        && src.contains("onDetachedFromWindow()")
                        && src.contains("animationsEnabled()")
                        && src.contains("invalidate();"));
        String onDraw = between(src,
                "@Override protected void onDraw(Canvas canvas)", "\n}");
        check("garland: onDraw allocates no objects", onDraw.length() > 0 && onDraw.indexOf("new ") < 0);
        check("garland: draws swags and glowing bulbs",
                src.contains("private static final int SWAGS = 3;")
                        && src.contains("private static final int BULBS_PER_SWAG = 4;")
                        && src.contains("wirePath.quadTo(cx, cy, xb, y0);")
                        && onDraw.contains("canvas.drawPath(wirePath, wirePaint);")
                        && onDraw.contains("canvas.drawCircle(bulbX[i], bulbY[i], glowR, glowPaint);")
                        && onDraw.contains("canvas.drawCircle(bulbX[i], bulbY[i], bulbR, bulbPaint);"));
        check("garland: twinkle uses per-bulb phase/speed and Theme palette",
                src.contains("phase[i]") && src.contains("speed[i]")
                        && src.contains("Math.sin(")
                        && src.contains("Theme.COLOR_CHART_WARM") && src.contains("Theme.COLOR_PRIMARY")
                        && src.contains("Theme.COLOR_SECONDARY") && src.contains("Theme.COLOR_ERROR")
                        && src.contains("Theme.COLOR_SUCCESS") && src.contains("Theme.COLOR_ON_BG"));
        check("garland: has no resource ids or blocking calls",
                !src.contains("R.drawable") && !src.contains("R.id")
                        && !src.contains("Thread.sleep") && !src.contains("SystemClock.sleep"));
    }

    private static void testNewYearTreeView() throws Exception {
        String src = read(new File("java/com/myanimeworld/app/winter/NewYearTreeView.java"));
        check("tree: is a static custom View", src.contains("public final class NewYearTreeView extends View")
                && src.contains("setWillNotDraw(false)"));
        check("tree: never consumes touches or accessibility focus",
                src.contains("setClickable(false)") && src.contains("setFocusable(false)")
                        && src.contains("setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO)"));
        check("tree: has no animation loop or timers",
                !src.contains("postDelayed") && !src.contains("postOnAnimation")
                        && !src.contains("ValueAnimator") && !src.contains("Choreographer")
                        && !src.contains("invalidate()"));
        String onDraw = between(src,
                "@Override protected void onDraw(Canvas canvas)", "private void drawTier");
        check("tree: onDraw allocates no objects", onDraw.length() > 0 && onDraw.indexOf("new ") < 0);
        check("tree: draws three tiers, star, garland and ornaments",
                src.contains("drawTier(canvas, cx, h * 0.40f, h * 0.84f, w * 0.42f, 140);")
                        && src.contains("drawTier(canvas, cx, h * 0.26f, h * 0.65f, w * 0.34f, 185);")
                        && src.contains("drawTier(canvas, cx, h * 0.13f, h * 0.48f, w * 0.25f, 235);")
                        && onDraw.contains("starPath.lineTo(px, py);")
                        && onDraw.contains("canvas.drawCircle(cx, starCy, starR * 1.8f, fillPaint);")
                        && onDraw.contains("garlandPath.quadTo(cx, gcy, gx2, gy);")
                        && src.contains("private void drawBulb(Canvas canvas, float x, float y, float radius, int color)"));
        check("tree: uses Theme palette only",
                src.contains("treeColor = Theme.COLOR_SUCCESS;")
                        && src.contains("starColor = Theme.COLOR_CHART_WARM;")
                        && src.contains("snowColor = Theme.COLOR_ON_BG;")
                        && src.contains("Theme.COLOR_ERROR") && src.contains("Theme.COLOR_SECONDARY")
                        && src.contains("Theme.COLOR_PRIMARY"));
        check("tree: has no resource ids or blocking calls",
                !src.contains("R.drawable") && !src.contains("R.id")
                        && !src.contains("Thread.sleep") && !src.contains("SystemClock.sleep"));
    }

    private static void testMainActivityWiring() throws Exception {
        String main = read(new File("java/com/myanimeworld/app/MainActivity.java"));
        check("main: snow overlay field and import",
                main.contains("import com.myanimeworld.app.winter.SnowfallView;")
                        && main.contains("private SnowfallView snowfall;"));
        String sync = between(main, "private void syncWinterDecor()", "public void push(BaseScreen s)");
        check("main: snow layer is added only in winter mode above content",
                sync.contains("if (Theme.isWinterMode())")
                        && sync.contains("snowfall = new SnowfallView(this);")
                        && sync.contains("root.addView(snowfall, Math.min(1, root.getChildCount()), lp);")
                        && sync.contains("if (started) snowfall.start();"));
        check("main: snow layer is removed and stopped in dark mode",
                sync.contains("} else if (snowfall != null) {")
                        && sync.contains("snowfall.stop();")
                        && sync.contains("root.removeView(snowfall);")
                        && sync.contains("snowfall = null;"));
        String onCreate = between(main, "@Override protected void onCreate(Bundle savedInstanceState)",
                "private void initializeAsync()");
        int syncCall = onCreate.indexOf("syncWinterDecor();");
        int splashCall = onCreate.indexOf("if (savedInstanceState == null) showSplash();");
        check("main: snow is attached at startup below the splash overlay",
                syncCall > 0 && splashCall > syncCall);
        String themeChange = between(main, "public void applyThemeChange()", "private boolean isCachedTab");
        check("main: theme switch re-syncs snow decor",
                themeChange.contains("applyWindowTheme();")
                        && themeChange.indexOf("syncWinterDecor();") > themeChange.indexOf("applyWindowTheme();")
                        && themeChange.indexOf("buildNav();") > themeChange.indexOf("syncWinterDecor();"));
        check("main: snow lifecycle follows activity visibility",
                main.contains("if (snowfall != null && splash == null) snowfall.start();")
                        && main.contains("if (snowfall != null && started) snowfall.start();")
                        && main.contains("if (snowfall != null) snowfall.stop();")
                        && main.contains("if (root != null && snowfall.getParent() == root) root.removeView(snowfall);"));
    }

    private static void testScreensIntegrateDecorInWinterOnly() throws Exception {
        String home = read(new File("java/com/myanimeworld/app/HomeScreen.java"));
        check("home: winter tree and garland are imported",
                home.contains("import com.myanimeworld.app.winter.GarlandView;")
                        && home.contains("import com.myanimeworld.app.winter.NewYearTreeView;"));
        check("home: decorations are created only in winter mode",
                home.contains("final boolean winterDecor = Theme.isWinterMode();")
                        && home.contains("if (winterDecor) {\n            NewYearTreeView miniTree = new NewYearTreeView(act);")
                        && home.contains("if (winterDecor) {\n            GarlandView garland = new GarlandView(act);"));
        check("home: tree sits before the brand and garland below the header",
                home.indexOf("NewYearTreeView miniTree") > home.indexOf("final boolean winterDecor")
                        && home.indexOf("NewYearTreeView miniTree") < home.indexOf("TextView h1 = Theme.title")
                        && home.indexOf("GarlandView garland") > home.indexOf("col.addView(header);"));

        String settings = read(new File("java/com/myanimeworld/app/SettingsScreen.java"));
        check("settings: imports winter decor views",
                settings.contains("import com.myanimeworld.app.winter.GarlandView;")
                        && settings.contains("import com.myanimeworld.app.winter.NewYearTreeView;"));
        check("settings: garland and greeting tree appear only in winter mode",
                settings.contains("if (Theme.isWinterMode()) {\n            GarlandView garland = new GarlandView(act);")
                        && settings.contains("if (Theme.isWinterMode()) c.addView(buildNewYearWish());")
                        && settings.contains("private LinearLayout buildNewYearWish()")
                        && between(settings, "private LinearLayout buildNewYearWish()", "private LinearLayout themePreview")
                        .contains("new NewYearTreeView(act)"));
        check("settings: wish block explains the toggle",
                settings.contains("С Новым годом!")
                        && settings.contains("Снегопад, гирлянды и ёлка — часть зимней темы и отключаются вместе с ней."));
        check("settings: status text reflects enabled/disabled decor",
                settings.contains("снегопад, гирлянды и ёлка включены")
                        && settings.contains("новогодние эффекты выключены"));
        check("settings: toggling still applies theme through MainActivity rebuild",
                settings.contains("Theme.setWinterMode(act, winter);")
                        && settings.contains("act.applyThemeChange();"));
    }

    private static void testRuntimeToggle() {
        Theme.setWinterMode(true);
        boolean winterOn = Theme.isWinterMode();
        Theme.setWinterMode(false);
        boolean winterOff = !Theme.isWinterMode();
        Theme.setWinterMode(true);
        Theme.setWinterMode(false);
        check("runtime: winter mode switch drives the decor on/off flag", winterOn && winterOff);
    }

    private static int intConst(String src, String name) {
        Matcher m = Pattern.compile("static final int " + name + " = (\\d+);").matcher(src);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private static long longConst(String src, String name) {
        Matcher m = Pattern.compile("static final long " + name + " = (\\d+)L;").matcher(src);
        return m.find() ? Long.parseLong(m.group(1)) : -1L;
    }

    private static String between(String src, String startMarker, String endMarker) {
        int start = src.indexOf(startMarker);
        if (start < 0) return "";
        int from = start + startMarker.length();
        int end = src.indexOf(endMarker, from);
        if (end < 0) end = src.length();
        return src.substring(from, end);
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
