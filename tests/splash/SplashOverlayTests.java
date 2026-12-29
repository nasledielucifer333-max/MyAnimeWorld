package com.myanimeworld.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;

/** Source/lifecycle contracts for the non-blocking cold-start splash. */
public final class SplashOverlayTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testIndependentDismissal();
        testVisibleContentAndColdStartOrder();
        testDeferredMainThreadInitialization();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testIndependentDismissal() throws Exception {
        String source = read(new File("java/com/myanimeworld/app/SplashOverlay.java"));
        check("splash: dismissal uses main-looper timer", source.contains(
                "new Handler(Looper.getMainLooper())")
                && source.contains("handler.postDelayed(holdRunnable, HOLD_MS)"));
        check("splash: dismiss does not depend on animator end action",
                source.contains("void dismiss()") && source.contains("finish();")
                        && !source.contains("withEndAction") && !source.contains("ObjectAnimator"));
        check("splash: exit has an independent failsafe",
                source.contains("exitFallbackRunnable")
                        && source.contains("handler.postDelayed(exitFallbackRunnable, EXIT_FALLBACK_MS)"));
        check("splash: entrance has a visible final-state fallback",
                source.contains("entranceFallbackRunnable") && source.contains("showFinalEntranceState()")
                        && source.contains("handler.postDelayed(entranceFallbackRunnable, ENTRANCE_FALLBACK_MS)"));
        check("splash: no invisible initial entrance state", !source.contains("setAlpha(0f)")
                && source.contains("setAlpha(1f)") && source.contains("setVisibility(VISIBLE)"));
    }

    private static void testVisibleContentAndColdStartOrder() throws Exception {
        String main = read(new File("java/com/myanimeworld/app/MainActivity.java"));
        int content = main.indexOf("setContentView(root);");
        int splash = main.indexOf("if (savedInstanceState == null) showSplash();");
        int init = main.indexOf("initializeAsync();");
        check("splash: first content and overlay precede deferred initialization",
                content >= 0 && splash > content && init > splash);
        check("splash: loading content remains if initialization is slow", main.contains("Загрузка…"));
        check("splash: done callback removes overlay and clears reference",
                main.contains("root.removeView(overlay)") && main.contains("splash = null"));
    }

    private static void testDeferredMainThreadInitialization() throws Exception {
        String main = read(new File("java/com/myanimeworld/app/MainActivity.java"));
        int create = main.indexOf("protected void onCreate");
        int async = main.indexOf("private void initializeAsync");
        String onCreate = main.substring(create, async);
        check("cold start: no storage or screen initialization before first content view",
                !onCreate.contains("Store.init") && !onCreate.contains("Repo.init")
                        && !onCreate.contains("ImageLoader.init") && !onCreate.contains("switchTab")
                        && onCreate.contains("setContentView(root);"));
        check("cold start: dependencies run on a background thread",
                main.contains("new Thread") && main.contains("Store.init(app);")
                        && main.contains("DownloadQueue.get(app);") && main.contains("AppUpdateManager.get(app);"));
        String repo = read(new File("java/com/myanimeworld/app/Repo.java"));
        check("cold start: repo initialization is idempotent and thread-safe",
                repo.contains("public static synchronized void init(Context c)")
                        && repo.contains("if (app != null) return;"));
        int finish = main.indexOf("private void finishInitialization");
        int nav = main.indexOf("buildNav();", finish);
        int banner = main.indexOf("buildUpdateBanner();", finish);
        int ready = main.indexOf("initializationReady = true;", finish);
        int tab = main.indexOf("switchTab(pendingOpenTab);", finish);
        check("cold start: UI is built on main after dependencies are ready",
                finish >= 0 && nav > finish && banner > nav && ready > banner && tab > ready);
        check("cold start: lifecycle work waits for initialization",
                main.contains("if (!initializationReady) return;")
                        && main.contains("if (initializationReady) runStartActions();")
                        && main.contains("if (initializationReady) runResumeActions();"));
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
