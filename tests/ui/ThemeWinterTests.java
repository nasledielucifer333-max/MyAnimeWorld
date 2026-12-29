package com.myanimeworld.app.ui;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.Map;

/** Pure-JVM checks for the runtime dark/winter palette switch and its UI contracts. */
public final class ThemeWinterTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testPaletteSwitchAndRestore();
        testWinterPaletteIsCold();
        testUiAliasesStayInSync();
        testSourceContracts();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static Map<String, Integer> snapshotColors() throws Exception {
        Map<String, Integer> out = new LinkedHashMap<String, Integer>();
        for (Field f : Theme.class.getDeclaredFields()) {
            int mods = f.getModifiers();
            if (Modifier.isPublic(mods) && Modifier.isStatic(mods) && f.getType() == int.class
                    && f.getName().startsWith("COLOR_")) {
                out.put(f.getName(), f.getInt(null));
            }
        }
        return out;
    }

    private static void testPaletteSwitchAndRestore() throws Exception {
        Theme.setWinterMode(false);
        check("theme: dark mode is default after explicit reset",
                !Theme.isWinterMode() && "Тёмная".equals(Theme.modeLabelRu()));
        Map<String, Integer> dark = snapshotColors();
        check("theme: dark palette keeps base brand colors",
                dark.get("COLOR_BG") == 0xFF141018
                        && dark.get("COLOR_SURFACE") == 0xFF1E1828
                        && dark.get("COLOR_PRIMARY") == 0xFFA86DFF
                        && dark.get("COLOR_SECONDARY") == 0xFFFF7EB6);

        Theme.setWinterMode(true);
        check("theme: setWinterMode(true) activates winter mode",
                Theme.isWinterMode() && "Зимняя".equals(Theme.modeLabelRu()));
        Map<String, Integer> winter = snapshotColors();
        int changed = 0;
        for (String key : dark.keySet()) {
            if (!dark.get(key).equals(winter.get(key))) changed++;
        }
        check("theme: winter palette replaces a substantial set of tokens", changed >= 40);
        check("theme: core surfaces and accents change in winter",
                !dark.get("COLOR_BG").equals(winter.get("COLOR_BG"))
                        && !dark.get("COLOR_SURFACE").equals(winter.get("COLOR_SURFACE"))
                        && !dark.get("COLOR_SURFACE_2").equals(winter.get("COLOR_SURFACE_2"))
                        && !dark.get("COLOR_SURFACE_3").equals(winter.get("COLOR_SURFACE_3"))
                        && !dark.get("COLOR_NAV").equals(winter.get("COLOR_NAV"))
                        && !dark.get("COLOR_PRIMARY").equals(winter.get("COLOR_PRIMARY"))
                        && !dark.get("COLOR_PRIMARY_DEEP").equals(winter.get("COLOR_PRIMARY_DEEP"))
                        && !dark.get("COLOR_PRIMARY_LIGHT").equals(winter.get("COLOR_PRIMARY_LIGHT"))
                        && !dark.get("COLOR_SECONDARY").equals(winter.get("COLOR_SECONDARY"))
                        && !dark.get("COLOR_ON_PRIMARY").equals(winter.get("COLOR_ON_PRIMARY"))
                        && !dark.get("COLOR_DIVIDER").equals(winter.get("COLOR_DIVIDER"))
                        && !dark.get("COLOR_SWITCH_THUMB").equals(winter.get("COLOR_SWITCH_THUMB"))
                        && !dark.get("COLOR_LOGO_BACKGROUND").equals(winter.get("COLOR_LOGO_BACKGROUND")));
        check("theme: splash logo/halo tokens are mode-aware",
                !dark.get("COLOR_LOGO_TOP").equals(winter.get("COLOR_LOGO_TOP"))
                        && !dark.get("COLOR_LOGO_BOTTOM").equals(winter.get("COLOR_LOGO_BOTTOM"))
                        && !dark.get("COLOR_SPLASH_HALO_CENTER").equals(winter.get("COLOR_SPLASH_HALO_CENTER"))
                        && !dark.get("COLOR_SPLASH_HALO_MID").equals(winter.get("COLOR_SPLASH_HALO_MID"))
                        && !dark.get("COLOR_SPLASH_HALO_EDGE").equals(winter.get("COLOR_SPLASH_HALO_EDGE")));

        Theme.setWinterMode(true);
        check("theme: enabling winter twice is idempotent", snapshotColors().equals(winter));
        Theme.setWinterMode(false);
        check("theme: switching back restores every dark token exactly", snapshotColors().equals(dark));
        check("theme: mode label switches back", !Theme.isWinterMode() && "Тёмная".equals(Theme.modeLabelRu()));
    }

    private static int red(int color) { return (color >> 16) & 0xFF; }
    private static int green(int color) { return (color >> 8) & 0xFF; }
    private static int blue(int color) { return color & 0xFF; }
    private static int luma(int color) {
        return (red(color) * 299 + green(color) * 587 + blue(color) * 114) / 1000;
    }

    private static boolean isCold(int color) {
        return blue(color) >= red(color) && green(color) >= red(color);
    }

    private static double contrast(int a, int b) {
        double la = relativeLuminance(a);
        double lb = relativeLuminance(b);
        double hi = Math.max(la, lb);
        double lo = Math.min(la, lb);
        return (hi + 0.05) / (lo + 0.05);
    }

    private static double relativeLuminance(int color) {
        double r = channel(red(color) / 255.0);
        double g = channel(green(color) / 255.0);
        double b = channel(blue(color) / 255.0);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double channel(double c) {
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static void testWinterPaletteIsCold() {
        Theme.setWinterMode(true);
        try {
            check("winter: background/surfaces are cold dark blues",
                    blue(Theme.COLOR_BG) > green(Theme.COLOR_BG)
                            && green(Theme.COLOR_BG) > red(Theme.COLOR_BG)
                            && blue(Theme.COLOR_SURFACE) > green(Theme.COLOR_SURFACE)
                            && green(Theme.COLOR_SURFACE) > red(Theme.COLOR_SURFACE)
                            && blue(Theme.COLOR_SURFACE_2) > green(Theme.COLOR_SURFACE_2)
                            && green(Theme.COLOR_SURFACE_2) > red(Theme.COLOR_SURFACE_2)
                            && blue(Theme.COLOR_SURFACE_3) > green(Theme.COLOR_SURFACE_3)
                            && green(Theme.COLOR_SURFACE_3) > red(Theme.COLOR_SURFACE_3)
                            && isCold(Theme.COLOR_NAV));
            check("winter: primary accent is frosty sky blue",
                    isCold(Theme.COLOR_PRIMARY) && blue(Theme.COLOR_PRIMARY) >= 240
                            && luma(Theme.COLOR_PRIMARY) > 140);
            check("winter: secondary accent is icy silver-blue",
                    isCold(Theme.COLOR_SECONDARY) && luma(Theme.COLOR_SECONDARY) > 180);
            check("winter: text is cool white / silver-blue",
                    isCold(Theme.COLOR_ON_BG) && luma(Theme.COLOR_ON_BG) > 235
                            && isCold(Theme.COLOR_ON_SURFACE) && isCold(Theme.COLOR_ON_SURFACE_VARIANT));
            check("winter: primary text contrast on bg/surface is readable",
                    contrast(Theme.COLOR_ON_BG, Theme.COLOR_BG) >= 7.0
                            && contrast(Theme.COLOR_ON_BG, Theme.COLOR_SURFACE) >= 7.0);
            check("winter: secondary text contrast on bg/surface is readable",
                    contrast(Theme.COLOR_ON_SURFACE_VARIANT, Theme.COLOR_BG) >= 4.5
                            && contrast(Theme.COLOR_ON_SURFACE_VARIANT, Theme.COLOR_SURFACE) >= 4.5);
            check("winter: button label contrast on primary accent is readable",
                    contrast(Theme.COLOR_ON_PRIMARY, Theme.COLOR_PRIMARY) >= 4.5);
            check("winter: divider and switch track remain visible",
                    luma(Theme.COLOR_DIVIDER) > luma(Theme.COLOR_BG)
                            && ((Theme.COLOR_PRIMARY_TRACK >>> 24) & 0xFF) >= 0x55);
            check("winter: semantic statuses stay distinguishable",
                    Theme.COLOR_ERROR != Theme.COLOR_PRIMARY
                            && Theme.COLOR_SUCCESS != Theme.COLOR_PRIMARY
                            && Theme.COLOR_STATUS_PLANNED != Theme.COLOR_PRIMARY
                            && Theme.COLOR_STATUS_ON_HOLD != Theme.COLOR_PRIMARY);
            check("winter: palette stays dark (not light theme)",
                    luma(Theme.COLOR_BG) < 40 && luma(Theme.COLOR_SURFACE) < 55);
        } finally {
            Theme.setWinterMode(false);
        }
    }

    private static void testUiAliasesStayInSync() {
        Theme.setWinterMode(true);
        check("ui: legacy aliases mirror winter palette",
                com.myanimeworld.app.Ui.BG == Theme.COLOR_BG
                        && com.myanimeworld.app.Ui.SURFACE == Theme.COLOR_SURFACE
                        && com.myanimeworld.app.Ui.SURFACE2 == Theme.COLOR_SURFACE_2
                        && com.myanimeworld.app.Ui.ACCENT == Theme.COLOR_PRIMARY
                        && com.myanimeworld.app.Ui.PINK == Theme.COLOR_SECONDARY
                        && com.myanimeworld.app.Ui.TEXT == Theme.COLOR_ON_BG
                        && com.myanimeworld.app.Ui.NAV == Theme.COLOR_NAV
                        && com.myanimeworld.app.Ui.DIVIDER == Theme.COLOR_DIVIDER);
        Theme.setWinterMode(false);
        check("ui: legacy aliases restore dark palette",
                com.myanimeworld.app.Ui.BG == Theme.COLOR_BG
                        && com.myanimeworld.app.Ui.ACCENT == Theme.COLOR_PRIMARY
                        && com.myanimeworld.app.Ui.BG == 0xFF141018);
    }

    private static void testSourceContracts() throws Exception {
        String theme = read(new File("java/com/myanimeworld/app/ui/Theme.java"));
        check("source: theme exposes setter/getter and persists via context overload",
                theme.contains("public static synchronized void setWinterMode(boolean winter)")
                        && theme.contains("public static synchronized void setWinterMode(Context c, boolean winter)")
                        && theme.contains("public static boolean isWinterMode()")
                        && theme.contains("private static void applyPalette(boolean winter)")
                        && theme.contains("getSharedPreferences(UI_PREFS")
                        && theme.contains("putBoolean(KEY_WINTER, winter)"));
        check("source: theme palette tokens are runtime-mutable",
                !theme.contains("public static final int COLOR_BG")
                        && !theme.contains("public static final int COLOR_PRIMARY ")
                        && theme.contains("public static int COLOR_BG = 0xFF141018;")
                        && theme.contains("COLOR_BG = 0xFF0A1522;")
                        && theme.contains("COLOR_BG = 0xFF141018;"));
        check("source: theme includes cold winter values (blue/white/silver)",
                theme.contains("0xFF0A1522") && theme.contains("0xFF7CC8FF")
                        && theme.contains("0xFFB9DEFF") && theme.contains("0xFFF3FAFF"));
        check("source: palette apply syncs legacy Ui aliases",
                theme.contains("com.myanimeworld.app.Ui.syncThemeColors();"));
        String ui = read(new File("java/com/myanimeworld/app/Ui.java"));
        check("source: Ui aliases are mutable and have sync helper",
                ui.contains("public static int BG = Theme.COLOR_BG;")
                        && ui.contains("public static void syncThemeColors()")
                        && !ui.contains("public static final int BG = Theme.COLOR_BG;"));

        String main = read(new File("java/com/myanimeworld/app/MainActivity.java"));
        check("source: MainActivity restores theme on start and applies window chrome",
                main.contains("Theme.init(this);") && main.contains("applyWindowTheme();")
                        && main.contains("setStatusBarColor(Theme.COLOR_BG)")
                        && main.contains("setNavigationBarColor(Theme.COLOR_NAV)"));
        check("source: MainActivity has global theme rebuild",
                main.contains("public void applyThemeChange()")
                        && main.contains("buildNav();") && main.contains("buildUpdateBanner();")
                        && main.contains("switchTab(target);")
                        && main.contains("Theme.COLOR_BG"));
        String app = read(new File("java/com/myanimeworld/app/App.java"));
        check("source: Application restores theme before UI",
                app.contains("Theme.init(this);"));
        String player = read(new File("java/com/myanimeworld/app/PlayerActivity.java"));
        check("source: PlayerActivity restores theme before building UI",
                player.contains("Theme.init(this);"));

        String settings = read(new File("java/com/myanimeworld/app/SettingsScreen.java"));
        check("source: settings has appearance card with winter switch",
                settings.contains("buildAppearanceCard()")
                        && settings.contains("winterSwitch = makeSwitch(Theme.isWinterMode())")
                        && settings.contains("Theme.setWinterMode(act, winter)")
                        && settings.contains("act.applyThemeChange()")
                        && settings.contains("Тёмная") && settings.contains("Зимняя")
                        && settings.contains("❄"));
        check("source: settings redesign still uses Theme and keeps business logic",
                settings.contains("import com.myanimeworld.app.ui.Theme;")
                        && settings.contains("Theme.setWinterMode(act, false)")
                        && settings.contains("Store.setAdblockEnabled(checked)")
                        && settings.contains("Store.setQuality(key)")
                        && settings.contains("Store.setPlayerPref(key)")
                        && settings.contains("Store.setAutoplayNext(checked)")
                        && settings.contains("Store.setNewEpisodeNotifications(checked)")
                        && settings.contains("Store.resetSettings()")
                        && settings.contains("Store.resetBlocked()")
                        && settings.contains("Store.clearHistory()")
                        && settings.contains("Store.clearFavorites()")
                        && settings.contains("Repo.clearCache()")
                        && settings.contains("checkNowClicked()")
                        && settings.contains("new DiagnosticsScreen(act)")
                        && settings.contains("doExportBackup()") && settings.contains("doImportBackup()")
                        && settings.contains("AppUpdateManager.get(act).requestCheck(true)"));
        check("source: settings has section grouping and modern card icons",
                settings.contains("sectionLabel(\"Основное\")")
                        && settings.contains("sectionLabel(\"Приложение\")")
                        && settings.contains("sectionLabel(\"Сброс и информация\")")
                        && settings.contains("card(\"Блокировка рекламы\", R.drawable.ic_block")
                        && settings.contains("card(\"Воспроизведение\", R.drawable.ic_play")
                        && settings.contains("outlineButton(")
                        && settings.contains("updateThemeUi()"));

        String splash = read(new File("java/com/myanimeworld/app/SplashOverlay.java"));
        check("source: splash chrome follows active palette",
                splash.contains("Theme.COLOR_SPLASH_HALO_CENTER")
                        && splash.contains("Theme.COLOR_LOGO_TOP")
                        && splash.contains("Theme.COLOR_LOGO_BOTTOM"));
        String loader = read(new File("java/com/myanimeworld/app/splash/SplashLoaderView.java"));
        check("source: splash loader dots are built from current Theme tokens",
                !loader.contains("DOT_COLORS") && loader.contains("dotColors[0] = Theme.COLOR_PRIMARY")
                        && loader.contains("dotColors[2] = Theme.COLOR_SECONDARY"));
        String chart = read(new File("java/com/myanimeworld/app/BarChartView.java"));
        check("source: chart bar colors are resolved from Theme at draw time",
                !chart.contains("BAR_COLORS") && chart.contains("private static int barColor(int index)")
                        && chart.contains("int accent = barColor(i);"));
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
