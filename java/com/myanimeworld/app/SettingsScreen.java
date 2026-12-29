package com.myanimeworld.app;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.myanimeworld.app.diagnostics.DiagnosticsScreen;
import com.myanimeworld.app.ui.Theme;
import com.myanimeworld.app.winter.GarlandView;
import com.myanimeworld.app.winter.NewYearTreeView;

import java.util.List;
import java.util.Locale;

/** Settings tab: ad blocking, playback preferences, local data, about. */
public class SettingsScreen extends BaseScreen {
    private static final String[] QUALITY_LABELS = {"Авто", "360p", "720p", "1080p"};
    private static final String[] QUALITY_KEYS = {"auto", "360p", "720p", "1080p"};
    private static final String[] PLAYER_LABELS = {"Авто", "Наш плеер", "CDN", "Kodik", "Alloha"};
    private static final String[] PLAYER_KEYS = {"auto", "main", "cdnvh", "kodik", "alloha"};

    private Switch adblockSwitch;
    private Switch autoplaySwitch;
    private TextView blockedText;
    private TextView cacheText;
    private Switch notifySwitch;
    private TextView notifyStatus;
    private TextView notifyPerm;
    private boolean notifCheckRunning = false;
    private FlowLayout qualityFlow;
    private FlowLayout playerFlow;

    // Appearance / winter theme
    private Switch winterSwitch;
    private boolean bindingWinterSwitch = false;
    private LinearLayout darkThemeCard;
    private LinearLayout winterThemeCard;
    private TextView darkThemeLabel;
    private TextView winterThemeLabel;
    private TextView themeStatusText;

    private static final int REQ_BACKUP_STORAGE = 9101;
    private static final int PENDING_NONE = 0;
    private static final int PENDING_EXPORT = 1;
    private static final int PENDING_IMPORT = 2;
    private int pendingBackupAction = PENDING_NONE;
    private boolean waitingAllFilesSettings = false;

    // App self-update (GitHub Releases)
    private TextView updateStatusText;
    private TextView updateVersionText;
    private TextView updateNotesText;
    private TextView updateActionBtn;
    private TextView updateDetailsBtn;
    private TextView updateCheckBtn;
    private TextView updateCancelBtn;
    private android.widget.ProgressBar updateProgressBar;
    private final AppUpdateManager.Listener appUpdateListener = new AppUpdateManager.Listener() {
        @Override public void onAppUpdateChanged() { refreshUpdateUi(); }
    };

    public SettingsScreen(MainActivity act) {
        super(act);
    }

    @Override protected View build() {
        LinearLayout root = Theme.linear(act, LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.COLOR_BG);
        root.addView(buildHeader());

        ScrollView sv = new ScrollView(act);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout content = Theme.linear(act, LinearLayout.VERTICAL);
        content.setPadding(Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 8),
                Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 32));
        sv.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        content.addView(buildAppearanceCard());

        content.addView(sectionLabel("Основное"));
        content.addView(buildAdblockCard());
        content.addView(buildPlaybackCard());
        content.addView(buildNotificationsCard());

        content.addView(sectionLabel("Приложение"));
        content.addView(buildUpdateCard());
        content.addView(buildDataCard());
        content.addView(buildBackupCard());
        content.addView(buildDiagnosticsCard());

        content.addView(sectionLabel("Сброс и информация"));
        content.addView(buildResetCard());
        content.addView(buildAboutCard());
        return root;
    }

    private LinearLayout buildHeader() {
        LinearLayout header = Theme.linear(act, LinearLayout.VERTICAL);
        header.setPadding(Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 16),
                Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 8));
        TextView kicker = Theme.text(act, "ANIWORLD", Theme.TEXT_CAPTION, Theme.COLOR_PRIMARY, true);
        kicker.setLetterSpacing(0.14f);
        header.addView(kicker, Theme.match());
        TextView title = Theme.title(act, "Настройки", Theme.TEXT_HEADLINE);
        LinearLayout.LayoutParams tlp = Theme.match();
        tlp.topMargin = Theme.dp(act, 2);
        header.addView(title, tlp);
        TextView hs = Theme.text(act, "Тема, плеер, уведомления и локальные данные",
                Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        LinearLayout.LayoutParams hslp = Theme.match();
        hslp.topMargin = Theme.dp(act, 4);
        header.addView(hs, hslp);
        return header;
    }

    private TextView sectionLabel(String text) {
        TextView t = Theme.text(act, text.toUpperCase(new Locale("ru")), Theme.TEXT_CAPTION,
                Theme.COLOR_ON_SURFACE_DISABLED, true);
        t.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams lp = Theme.match();
        lp.leftMargin = Theme.dp(act, 4);
        lp.topMargin = Theme.dp(act, 10);
        lp.bottomMargin = Theme.dp(act, 8);
        t.setLayoutParams(lp);
        return t;
    }

    /**
     * Appearance card: prominent winter-theme switch plus tappable dark / winter
     * palette previews. Toggling applies the theme to the whole app immediately.
     */
    private LinearLayout buildAppearanceCard() {
        LinearLayout c = Theme.linear(act, LinearLayout.VERTICAL);
        GradientDrawable bg = Theme.gradientV(Theme.COLOR_SURFACE_2, Theme.COLOR_SURFACE, 22, act);
        bg.setStroke(Math.max(1, Theme.dp(act, 1)), Theme.COLOR_PRIMARY_STROKE);
        c.setBackground(bg);
        c.setPadding(Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 16),
                Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 16));
        LinearLayout.LayoutParams clp = Theme.match();
        clp.bottomMargin = Theme.dp(act, 14);
        c.setLayoutParams(clp);

        if (Theme.isWinterMode()) {
            GarlandView garland = new GarlandView(act);
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(act, 26));
            glp.bottomMargin = Theme.dp(act, 8);
            c.addView(garland, glp);
        }

        LinearLayout top = Theme.linear(act, LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout badge = new FrameLayout(act);
        badge.setBackground(Theme.rounded(Theme.COLOR_PRIMARY_SOFT, 12, act));
        TextView glyph = Theme.text(act, "❄", 20, Theme.COLOR_PRIMARY, true);
        glyph.setGravity(Gravity.CENTER);
        glyph.setIncludeFontPadding(false);
        badge.addView(glyph, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        top.addView(badge, new LinearLayout.LayoutParams(Theme.dp(act, 40), Theme.dp(act, 40)));

        LinearLayout col = Theme.linear(act, LinearLayout.VERTICAL);
        col.addView(Theme.text(act, "Оформление", Theme.TEXT_TITLE_SMALL, Theme.COLOR_ON_BG, true));
        TextView sub = Theme.text(act, "Зимняя тема для всех экранов приложения",
                Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        LinearLayout.LayoutParams slp = Theme.match();
        slp.topMargin = Theme.dp(act, 2);
        col.addView(sub, slp);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.leftMargin = Theme.dp(act, 12);
        colLp.rightMargin = Theme.dp(act, 8);
        top.addView(col, colLp);

        winterSwitch = makeSwitch(Theme.isWinterMode());
        winterSwitch.setContentDescription("Зимняя тема");
        winterSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                if (bindingWinterSwitch) return;
                applyWinterTheme(checked);
            }
        });
        top.addView(winterSwitch, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        c.addView(top, Theme.match());

        LinearLayout previews = Theme.linear(act, LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams plp = Theme.match();
        plp.topMargin = Theme.dp(act, 14);
        previews.setLayoutParams(plp);
        previews.addView(themePreview(true), Theme.matchWeight(1f));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wlp.leftMargin = Theme.dp(act, 8);
        previews.addView(themePreview(false), wlp);
        c.addView(previews, Theme.match());

        themeStatusText = Theme.text(act, "", Theme.TEXT_CAPTION, Theme.COLOR_ON_SURFACE_DISABLED, false);
        LinearLayout.LayoutParams stlp = Theme.match();
        stlp.topMargin = Theme.dp(act, 10);
        c.addView(themeStatusText, stlp);

        if (Theme.isWinterMode()) c.addView(buildNewYearWish());

        updateThemeUi();
        return c;
    }

    /** Winter-only greeting block with the decorated New Year tree. */
    private LinearLayout buildNewYearWish() {
        LinearLayout row = Theme.linear(act, LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Theme.roundedStroke(withAlpha(Theme.COLOR_PRIMARY, 0x26),
                Theme.COLOR_PRIMARY_STROKE, 1, 16, act));
        row.setPadding(Theme.dp(act, 12), Theme.dp(act, 10), Theme.dp(act, 12), Theme.dp(act, 10));
        LinearLayout.LayoutParams rowLp = Theme.match();
        rowLp.topMargin = Theme.dp(act, 12);
        row.setLayoutParams(rowLp);

        NewYearTreeView tree = new NewYearTreeView(act);
        row.addView(tree, new LinearLayout.LayoutParams(Theme.dp(act, 46), Theme.dp(act, 64)));

        LinearLayout col = Theme.linear(act, LinearLayout.VERTICAL);
        col.addView(Theme.text(act, "С Новым годом!", Theme.TEXT_TITLE_SMALL, Theme.COLOR_ON_BG, true));
        TextView sub = Theme.text(act,
                "Снегопад, гирлянды и ёлка — часть зимней темы и отключаются вместе с ней.",
                Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        sub.setLineSpacing(Theme.dp(act, 1.5f), 1.12f);
        LinearLayout.LayoutParams slp = Theme.match();
        slp.topMargin = Theme.dp(act, 3);
        col.addView(sub, slp);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.leftMargin = Theme.dp(act, 10);
        row.addView(col, colLp);
        row.setContentDescription("С Новым годом! Снегопад, гирлянды и ёлка — часть зимней темы.");
        return row;
    }

    private LinearLayout themePreview(boolean dark) {
        LinearLayout tile = Theme.linear(act, LinearLayout.VERTICAL);
        tile.setPadding(Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10));
        tile.setClickable(true);
        tile.setFocusable(true);
        tile.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean wantWinter = !dark;
                if (winterSwitch != null && winterSwitch.isChecked() != wantWinter) {
                    winterSwitch.setChecked(wantWinter);
                } else {
                    applyWinterTheme(wantWinter);
                }
            }
        });

        FrameLayout mini = new FrameLayout(act);
        mini.setBackground(Theme.rounded(dark ? 0xFF141018 : 0xFF0A1522, 10, act));
        View accentBar = new View(act);
        accentBar.setBackground(Theme.rounded(dark ? 0xFFA86DFF : 0xFF7CC8FF, 3, act));
        mini.addView(accentBar, new FrameLayout.LayoutParams(Theme.dp(act, 34), Theme.dp(act, 6), Gravity.CENTER));
        View dot = new View(act);
        dot.setBackground(Theme.rounded(dark ? 0xFFFF7EB6 : 0xFFB9DEFF, 4, act));
        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(Theme.dp(act, 8), Theme.dp(act, 8),
                Gravity.TOP | Gravity.END);
        dotLp.topMargin = Theme.dp(act, 5);
        dotLp.rightMargin = Theme.dp(act, 5);
        mini.addView(dot, dotLp);
        tile.addView(mini, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(act, 46)));

        TextView label = Theme.text(act, dark ? "Тёмная" : "Зимняя", Theme.TEXT_CAPTION,
                Theme.COLOR_ON_SURFACE_VARIANT, true);
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams llp = Theme.match();
        llp.topMargin = Theme.dp(act, 6);
        tile.addView(label, llp);
        if (dark) {
            darkThemeCard = tile;
            darkThemeLabel = label;
        } else {
            winterThemeCard = tile;
            winterThemeLabel = label;
        }
        return tile;
    }

    private void applyWinterTheme(boolean winter) {
        if (Theme.isWinterMode() == winter) {
            updateThemeUi();
            return;
        }
        Theme.setWinterMode(act, winter);
        updateThemeUi();
        act.applyThemeChange();
    }

    private void updateThemeUi() {
        boolean winter = Theme.isWinterMode();
        if (winterSwitch != null) {
            bindingWinterSwitch = true;
            winterSwitch.setChecked(winter);
            bindingWinterSwitch = false;
        }
        styleThemePreview(darkThemeCard, darkThemeLabel, "Тёмная тема", !winter);
        styleThemePreview(winterThemeCard, winterThemeLabel, "Зимняя тема", winter);
        if (themeStatusText != null) {
            themeStatusText.setText(winter
                    ? "Сейчас: зимняя тема · снегопад, гирлянды и ёлка включены"
                    : "Сейчас: тёмная тема · новогодние эффекты выключены");
        }
    }

    private void styleThemePreview(LinearLayout tile, TextView label, String description, boolean selected) {
        if (tile == null) return;
        tile.setBackground(Theme.roundedStroke(
                selected ? Theme.COLOR_SURFACE_2 : Theme.COLOR_SURFACE,
                selected ? Theme.COLOR_PRIMARY : Theme.COLOR_DIVIDER,
                selected ? 2 : 1, 16, act));
        tile.setSelected(selected);
        tile.setContentDescription(description + (selected ? ", выбрана" : ""));
        if (label != null) {
            label.setTextColor(selected ? Theme.COLOR_PRIMARY : Theme.COLOR_ON_SURFACE_VARIANT);
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private LinearLayout buildNotificationsCard() {
        LinearLayout c = card("Уведомления о новых сериях", R.drawable.ic_notifications, Theme.COLOR_INFO);
        notifySwitch = makeSwitch(Store.newEpisodeNotifications());
        notifySwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                Store.setNewEpisodeNotifications(checked);
                ReleaseScheduler.ensureScheduled(act);
                if (checked && act instanceof MainActivity) ((MainActivity) act).requestNotificationPermission();
                refreshNotifyUi();
            }
        });
        c.addView(switchRow("Уведомлять о новых сериях", "Для тайтлов со статусом «Смотрю» в библиотеке", notifySwitch));
        final String notifDetails = "Приложение сравнивает список эпизодов на странице тайтла с сохранённым ранее: уведомление приходит только когда на сайте действительно появилась новая серия.\n\n" +
                "Проверка идёт примерно раз в 30 минут системным планировщиком/будильником Android и при открытии приложения; проверяются до 60 тайтлов. Для каждого тайтла уведомления можно отключить на его странице. Расписание выхода серий не используется.";
        TextView details = Theme.button(act, "Подробнее", false, new View.OnClickListener() {
            @Override public void onClick(View v) { Ui.infoDialog(act, "Уведомления о новых сериях", notifDetails); }
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        c.addView(details, dlp);

        notifyStatus = Theme.text(act, "", Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        LinearLayout.LayoutParams slp = Theme.match();
        slp.topMargin = Theme.dp(act, 10);
        c.addView(notifyStatus, slp);

        notifyPerm = Theme.button(act, "Разрешить уведомления", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (act instanceof MainActivity) ((MainActivity) act).requestNotificationPermission();
            }
        });
        LinearLayout.LayoutParams pmlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pmlp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        c.addView(notifyPerm, pmlp);

        TextView checkNow = Theme.button(act, "Проверить сейчас", false, new View.OnClickListener() {
            @Override public void onClick(View v) { checkNowClicked(); }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Theme.dp(act, 10);
        c.addView(checkNow, clp);
        return c;
    }

    private void checkNowClicked() {
        if (notifCheckRunning) return;
        notifCheckRunning = true;
        if (notifyStatus != null) notifyStatus.setText("Проверяем список серий…");
        ReleaseChecker.check(act, true, new ReleaseChecker.Callback() {
            @Override public void done(String summary, boolean error) {
                notifCheckRunning = false;
                refreshNotifyUi();
                if (summary != null && !summary.isEmpty()) {
                    if (error) Ui.toast(act, summary);
                    else if (notifyStatus != null) {
                        notifyStatus.setText("Последняя проверка: " + formatTs(Store.releaseCheckTs()) + "\n" + summary);
                    }
                }
            }
        });
    }

    private static String formatTs(long ts) {
        if (ts <= 0) return "ещё не было";
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", new java.util.Locale("ru"));
        return f.format(new java.util.Date(ts));
    }

    private void refreshNotifyUi() {
        if (notifySwitch != null) notifySwitch.setChecked(Store.newEpisodeNotifications());
        if (notifyStatus != null && !notifCheckRunning) {
            int watching = Store.libraryByStatus(Models.WatchStatus.WATCHING).size();
            notifyStatus.setText("Статус «Смотрю»: " + watching + " тайтл(ов) · последняя проверка: " + formatTs(Store.releaseCheckTs()));
        }
        boolean permOk = !(act instanceof MainActivity) || ((MainActivity) act).hasNotificationPermission();
        if (notifyPerm != null) notifyPerm.setVisibility(Store.newEpisodeNotifications() && !permOk ? View.VISIBLE : View.GONE);
    }

    private LinearLayout card(String titleText) {
        return card(titleText, 0, Theme.COLOR_PRIMARY);
    }

    private LinearLayout card(String titleText, int iconRes, int accent) {
        LinearLayout c = Theme.linear(act, LinearLayout.VERTICAL);
        c.setBackground(Theme.roundedStroke(Theme.COLOR_SURFACE, Theme.COLOR_DIVIDER, 1, 20, act));
        c.setPadding(Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 15),
                Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Theme.dp(act, 12);
        c.setLayoutParams(lp);

        LinearLayout head = Theme.linear(act, LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        if (iconRes != 0) {
            FrameLayout badge = new FrameLayout(act);
            badge.setBackground(Theme.rounded(withAlpha(accent, 0x2B), 11, act));
            ImageView icon = Theme.icon(act, iconRes, accent, 20);
            badge.addView(icon, new FrameLayout.LayoutParams(Theme.dp(act, 20), Theme.dp(act, 20), Gravity.CENTER));
            head.addView(badge, new LinearLayout.LayoutParams(Theme.dp(act, 36), Theme.dp(act, 36)));
        }
        TextView t = Theme.title(act, titleText, Theme.TEXT_TITLE_SMALL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (iconRes != 0) tlp.leftMargin = Theme.dp(act, 10);
        head.addView(t, tlp);
        LinearLayout.LayoutParams hlp = Theme.match();
        hlp.bottomMargin = Theme.dp(act, 12);
        c.addView(head, hlp);
        return c;
    }

    private Switch makeSwitch(boolean checked) {
        Switch sw = new Switch(act);
        sw.setChecked(checked);
        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new ColorStateList(states, new int[]{Theme.COLOR_PRIMARY, Theme.COLOR_SWITCH_THUMB}));
        sw.setTrackTintList(new ColorStateList(states, new int[]{Theme.COLOR_PRIMARY_TRACK, Theme.COLOR_RIPPLE}));
        return sw;
    }

    private LinearLayout switchRow(String titleText, String subText, Switch sw) {
        LinearLayout row = Theme.linear(act, LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Theme.dp(act, 6), 0, Theme.dp(act, 6));
        LinearLayout col = Theme.linear(act, LinearLayout.VERTICAL);
        col.addView(Theme.text(act, titleText, Theme.TEXT_BODY_LARGE, Theme.COLOR_ON_BG, true));
        if (subText != null) {
            TextView s = Theme.text(act, subText, Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, false);
            LinearLayout.LayoutParams slp = Theme.match();
            slp.topMargin = Theme.dp(act, 3);
            col.addView(s, slp);
        }
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.rightMargin = Theme.dp(act, 10);
        row.addView(col, clp);
        sw.setContentDescription(titleText);
        row.addView(sw, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private TextView paragraph(String s) {
        TextView t = Theme.text(act, s, Theme.TEXT_BODY_SMALL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        t.setLineSpacing(Theme.dp(act, 2), 1.15f);
        return t;
    }

    private TextView outlineButton(String label, boolean danger, View.OnClickListener click) {
        TextView t = Theme.text(act, label, Theme.TEXT_BODY,
                danger ? Theme.COLOR_ERROR : Theme.COLOR_ON_BG, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Theme.dp(act, 16), Theme.dp(act, 11), Theme.dp(act, 16), Theme.dp(act, 11));
        t.setSingleLine(true);
        t.setContentDescription(label);
        t.setBackground(Theme.rippleStroke(Theme.COLOR_SURFACE_2,
                danger ? Theme.COLOR_ERROR_STROKE : Theme.COLOR_DIVIDER, 1, Theme.RADIUS_BTN, act));
        t.setOnClickListener(click);
        return t;
    }

    private LinearLayout buildAdblockCard() {
        LinearLayout c = card("Блокировка рекламы", R.drawable.ic_block, Theme.COLOR_PRIMARY);
        adblockSwitch = makeSwitch(Store.adblockEnabled());
        adblockSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                Store.setAdblockEnabled(checked);
            }
        });
        c.addView(switchRow("Блокировать рекламу", "Работает в веб-плеерах на уровне сетевых запросов", adblockSwitch));

        LinearLayout statRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        statRow.setGravity(Gravity.CENTER_VERTICAL);
        statRow.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, 12, act));
        statRow.setPadding(Theme.dp(act, 12), Theme.dp(act, 2), Theme.dp(act, 6), Theme.dp(act, 2));
        blockedText = Theme.text(act, "", Theme.TEXT_LABEL, Theme.COLOR_PRIMARY, true);
        statRow.addView(blockedText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView reset = Theme.text(act, "Сбросить", Theme.TEXT_BODY_SMALL, Theme.COLOR_ON_SURFACE_VARIANT, true);
        reset.setPadding(Theme.dp(act, 10), Theme.dp(act, 6), Theme.dp(act, 10), Theme.dp(act, 6));
        reset.setBackground(Theme.ripple(Theme.COLOR_SURFACE_3, 10, act));
        reset.setContentDescription("Сбросить счётчик заблокированной рекламы");
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.resetBlocked();
                refreshStats();
                Ui.toast(act, "Счётчик сброшен");
            }
        });
        statRow.addView(reset);
        LinearLayout.LayoutParams statLp = Theme.match();
        statLp.topMargin = Theme.dp(act, 8);
        statLp.bottomMargin = Theme.dp(act, 10);
        c.addView(statRow, statLp);

        final String adblockDetails = "Блокируются рекламные и аналитические домены (Google Ads, Яндекс, popunder-сети, digitalcaramel, vak345 и др.), баннерные пути CDN-плеера и вспомогательные ad-скрипты. Запросы к ним перехватываются внутри WebView и не уходят в сеть.\n\n" +
                "Домены сайта, видео-CDN и плееры (CDN, Kodik, Alloha) остаются в белом списке. «Наш плеер» открывает сайт во встроенном WebView с блокировкой рекламы; когда доступен прямой HLS-поток, он воспроизводится напрямую без веб-рекламы.";
        TextView details = Theme.button(act, "Подробнее о блокировке", false, new View.OnClickListener() {
            @Override public void onClick(View v) { Ui.infoDialog(act, "Как работает блокировка", adblockDetails); }
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        dlp.bottomMargin = Theme.dp(act, Theme.SPACING_SM);
        c.addView(details, dlp);

        TextView test = Theme.button(act, "Проверить правила блокировки", false, new View.OnClickListener() {
            @Override public void onClick(View v) { showSelfTest(); }
        });
        c.addView(test, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return c;
    }

    private void showSelfTest() {
        List<AdBlocker.TestCase> cases = AdBlocker.selfTest();
        int passed = 0;
        StringBuilder sb = new StringBuilder();
        for (AdBlocker.TestCase tc : cases) {
            boolean ok = tc.passed();
            if (ok) passed++;
            sb.append(ok ? "✓ " : "✗ ").append(tc.label).append(" — ");
            if (tc.expectBlocked) sb.append(tc.allowedNow ? "ПРОПУЩЕН (должен блокироваться)" : "блокируется");
            else sb.append(tc.allowedNow ? "доступен" : "ЗАБЛОКИРОВАН (должен быть доступен)");
            sb.append('\n');
        }
        sb.append("\nПравил блокировки доменов: ").append(AdBlocker.hostRuleCount())
                .append(", исключений по путям: ").append(AdBlocker.pathRuleCount())
                .append(".\nПримечание: проверка не зависит от переключателя, она тестирует сам набор правил.");
        Ui.infoDialog(act, "Проверка правил: " + passed + " из " + cases.size(), sb.toString());
    }

    private LinearLayout buildPlaybackCard() {
        LinearLayout c = card("Воспроизведение", R.drawable.ic_play, Theme.COLOR_PRIMARY);
        TextView qLabel = Theme.text(act, "Качество «Нашего плеера»", Theme.TEXT_BODY_LARGE, Theme.COLOR_ON_BG, true);
        c.addView(qLabel, Theme.match());
        TextView qSub = Theme.text(act, "Работает только для прямого HLS-потока (когда он доступен). В веб-плеере качество выбирается внутри самого плеера.", Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        LinearLayout.LayoutParams qslp = Theme.match();
        qslp.topMargin = Theme.dp(act, 2);
        qslp.bottomMargin = Theme.dp(act, Theme.SPACING_SM);
        c.addView(qSub, qslp);
        qualityFlow = new FlowLayout(act);
        c.addView(qualityFlow, Theme.match());
        rebuildQualityChips();

        c.addView(Theme.vSpace(act, 10));

        autoplaySwitch = makeSwitch(Store.autoplayNext());
        autoplaySwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                Store.setAutoplayNext(checked);
            }
        });
        c.addView(switchRow("Следующая серия автоматически", "Включать следующий эпизод после окончания текущего", autoplaySwitch));

        TextView pLabel = Theme.text(act, "Плеер по умолчанию", Theme.TEXT_BODY_LARGE, Theme.COLOR_ON_BG, true);
        LinearLayout.LayoutParams plp = Theme.match();
        plp.topMargin = Theme.dp(act, Theme.SPACING_MD);
        c.addView(pLabel, plp);
        TextView pSub = Theme.text(act, "«Авто» выбирает «Наш плеер», если он доступен для тайтла.", Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        LinearLayout.LayoutParams pslp = Theme.match();
        pslp.topMargin = Theme.dp(act, 2);
        pslp.bottomMargin = Theme.dp(act, Theme.SPACING_SM);
        c.addView(pSub, pslp);
        playerFlow = new FlowLayout(act);
        c.addView(playerFlow, Theme.match());
        rebuildPlayerChips();
        return c;
    }

    private void rebuildQualityChips() {
        qualityFlow.removeAllViews();
        final String cur = Store.quality();
        for (int i = 0; i < QUALITY_LABELS.length; i++) {
            final String key = QUALITY_KEYS[i];
            TextView chip = Theme.chip(act, QUALITY_LABELS[i], key.equalsIgnoreCase(cur));
            chip.setContentDescription(chip.getText());
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Store.setQuality(key);
                    rebuildQualityChips();
                }
            });
            qualityFlow.addView(chip);
        }
    }

    private void rebuildPlayerChips() {
        playerFlow.removeAllViews();
        final String cur = Store.playerPref();
        for (int i = 0; i < PLAYER_LABELS.length; i++) {
            final String key = PLAYER_KEYS[i];
            TextView chip = Theme.chip(act, PLAYER_LABELS[i], key.equalsIgnoreCase(cur));
            chip.setContentDescription(chip.getText());
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Store.setPlayerPref(key);
                    rebuildPlayerChips();
                }
            });
            playerFlow.addView(chip);
        }
    }

    private LinearLayout buildUpdateCard() {
        LinearLayout c = card("Обновление приложения", R.drawable.ic_refresh, Theme.COLOR_SUCCESS);

        String ver = "?";
        int vc = 0;
        try {
            android.content.pm.PackageInfo pi = act.getPackageManager().getPackageInfo(act.getPackageName(), 0);
            ver = pi.versionName;
            vc = Build.VERSION.SDK_INT >= 28 ? (int) pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception ignored) {}
        updateVersionText = Theme.text(act, "Текущая версия: " + ver + " (код " + vc + ")", Theme.TEXT_BODY, Theme.COLOR_ON_BG, true);
        c.addView(updateVersionText, Theme.match());

        updateStatusText = Theme.text(act, "Проверка ещё не выполнялась", Theme.TEXT_BODY_SMALL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        LinearLayout.LayoutParams slp = Theme.match();
        slp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        c.addView(updateStatusText, slp);

        updateNotesText = Theme.text(act, "", Theme.TEXT_BODY_SMALL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        updateNotesText.setVisibility(View.GONE);
        LinearLayout.LayoutParams nlp = Theme.match();
        nlp.topMargin = Theme.dp(act, 6);
        c.addView(updateNotesText, nlp);

        updateProgressBar = new android.widget.ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        updateProgressBar.setIndeterminate(false);
        updateProgressBar.setMax(100);
        updateProgressBar.setProgress(0);
        updateProgressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams plp = Theme.match();
        plp.topMargin = Theme.dp(act, 10);
        c.addView(updateProgressBar, plp);

        updateCheckBtn = Theme.button(act, "Проверить обновления", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                AppUpdateManager.get(act).requestCheck(true);
                refreshUpdateUi();
            }
        });
        LinearLayout.LayoutParams clp = Theme.match();
        clp.topMargin = Theme.dp(act, 10);
        c.addView(updateCheckBtn, clp);

        updateActionBtn = Theme.button(act, "Скачать обновление", true, new View.OnClickListener() {
            @Override public void onClick(View v) { onUpdateActionClicked(); }
        });
        updateActionBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams alp = Theme.match();
        alp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        c.addView(updateActionBtn, alp);

        updateDetailsBtn = Theme.button(act, "Подробнее", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (act instanceof MainActivity) ((MainActivity) act).showUpdateDetailsDialog();
                else Ui.toast(act, "Откройте главный экран приложения");
            }
        });
        updateDetailsBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams dlp = Theme.match();
        dlp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        c.addView(updateDetailsBtn, dlp);

        updateCancelBtn = Theme.button(act, "Отменить загрузку", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                AppUpdateManager.get(act).cancelDownload();
            }
        });
        updateCancelBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams xlp = Theme.match();
        xlp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        c.addView(updateCancelBtn, xlp);
        return c;
    }

    private void onUpdateActionClicked() {
        AppUpdateManager mgr = AppUpdateManager.get(act);
        AppUpdateManager.Snapshot s = mgr.snapshot();
        if (s.update == null) {
            Ui.toast(act, "Нет доступного обновления");
            return;
        }
        if (s.downloadState == AppUpdateManager.DownloadState.READY) {
            if (!mgr.canInstallPackages()) {
                if (act instanceof MainActivity) ((MainActivity) act).showInstallPermissionDialog();
                else mgr.openUnknownAppSources(act);
                return;
            }
            AppUpdateManager.InstallStartResult r = mgr.startInstall(act);
            Ui.toast(act, r.message);
            if (!r.started && !mgr.canInstallPackages()) {
                if (act instanceof MainActivity) ((MainActivity) act).showInstallPermissionDialog();
                else mgr.openUnknownAppSources(act);
            }
            return;
        }
        if (s.downloadState == AppUpdateManager.DownloadState.DOWNLOADING) {
            Ui.toast(act, "Загрузка уже выполняется");
            return;
        }
        mgr.startDownload();
    }

    private void refreshUpdateUi() {
        if (updateStatusText == null) return;
        AppUpdateManager mgr = AppUpdateManager.get(act);
        AppUpdateManager.Snapshot s = mgr.snapshot();

        if (updateCheckBtn != null) {
            boolean checkingNow = s.status == AppUpdateManager.Status.CHECKING;
            updateCheckBtn.setEnabled(!checkingNow);
            updateCheckBtn.setAlpha(checkingNow ? 0.6f : 1f);
            updateCheckBtn.setText(checkingNow ? "Проверка…" : "Проверить обновления");
        }
        if (s.status == AppUpdateManager.Status.CHECKING) {
            updateStatusText.setText("Проверка выполняется…");
        } else if (s.status == AppUpdateManager.Status.UPDATE_AVAILABLE && s.update != null) {
            updateStatusText.setText("Доступно обновление: " + s.update.versionName + " (код " + s.update.versionCode + ") · " + s.update.importanceLabel());
        } else if (s.status == AppUpdateManager.Status.UP_TO_DATE) {
            updateStatusText.setText("Установлена последняя версия");
        } else if (s.status == AppUpdateManager.Status.ERROR) {
            updateStatusText.setText(s.message == null || s.message.isEmpty() ? "Не удалось проверить обновления" : s.message);
        } else {
            // IDLE
            if (s.lastCheckTs > 0) {
                updateStatusText.setText("Последняя проверка: " + formatTs(s.lastCheckTs));
            } else {
                updateStatusText.setText("Проверка ещё не выполнялась");
            }
        }

        if (s.update != null) {
            String notes = s.update.releaseNotes == null ? "" : s.update.releaseNotes.trim();
            String shortNotes = notes;
            if (shortNotes.length() > 280) shortNotes = shortNotes.substring(0, 277) + "…";
            updateNotesText.setText("Что нового: " + (shortNotes.isEmpty() ? "описание отсутствует" : shortNotes));
            updateNotesText.setVisibility(View.VISIBLE);
        } else {
            updateNotesText.setVisibility(View.GONE);
        }

        boolean hasUpdate = s.update != null;
        boolean downloading = s.downloadState == AppUpdateManager.DownloadState.DOWNLOADING;
        boolean ready = s.downloadState == AppUpdateManager.DownloadState.READY;

        if (updateDetailsBtn != null) updateDetailsBtn.setVisibility(hasUpdate ? View.VISIBLE : View.GONE);
        if (updateCancelBtn != null) updateCancelBtn.setVisibility(downloading ? View.VISIBLE : View.GONE);

        if (updateActionBtn != null) {
            if (!hasUpdate) {
                updateActionBtn.setVisibility(View.GONE);
            } else {
                updateActionBtn.setVisibility(View.VISIBLE);
                if (downloading) {
                    updateActionBtn.setText("Загрузка…");
                    updateActionBtn.setEnabled(false);
                    updateActionBtn.setAlpha(0.6f);
                } else if (ready) {
                    updateActionBtn.setText(mgr.canInstallPackages() ? "Установить" : "Разрешить установку");
                    updateActionBtn.setEnabled(true);
                    updateActionBtn.setAlpha(1f);
                } else {
                    updateActionBtn.setText("Скачать обновление");
                    updateActionBtn.setEnabled(true);
                    updateActionBtn.setAlpha(1f);
                }
            }
        }

        if (updateProgressBar != null) {
            if (downloading) {
                updateProgressBar.setVisibility(View.VISIBLE);
                if (s.downloadProgress >= 0) {
                    updateProgressBar.setIndeterminate(false);
                    updateProgressBar.setMax(100);
                    updateProgressBar.setProgress(s.downloadProgress);
                } else {
                    updateProgressBar.setIndeterminate(true);
                }
            } else if (ready) {
                updateProgressBar.setVisibility(View.VISIBLE);
                updateProgressBar.setIndeterminate(false);
                updateProgressBar.setMax(100);
                updateProgressBar.setProgress(100);
            } else {
                updateProgressBar.setVisibility(View.GONE);
            }
        }

        // Show download/error/cancel status line under main status when relevant.
        if (hasUpdate && s.downloadState == AppUpdateManager.DownloadState.DOWNLOADING) {
            String prog = s.downloadMessage == null ? "" : s.downloadMessage;
            updateStatusText.setText("Доступно обновление: " + s.update.versionName + " · " + prog);
        } else if (hasUpdate && s.downloadState == AppUpdateManager.DownloadState.READY) {
            updateStatusText.setText("Доступно обновление: " + s.update.versionName + " (код " + s.update.versionCode + ") · файл загружен и проверен");
        } else if (hasUpdate && s.downloadState == AppUpdateManager.DownloadState.FAILED && s.downloadMessage != null && !s.downloadMessage.isEmpty()) {
            updateStatusText.setText("Доступно обновление: " + s.update.versionName + " · ошибка загрузки: " + s.downloadMessage);
        } else if (hasUpdate && s.downloadState == AppUpdateManager.DownloadState.CANCELLED) {
            updateStatusText.setText("Доступно обновление: " + s.update.versionName + " · загрузка отменена");
        }
    }

    private LinearLayout buildDataCard() {
        LinearLayout c = card("Данные и память", R.drawable.ic_delete, Theme.COLOR_CHART_WARM);
        LinearLayout cacheRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        cacheRow.setGravity(Gravity.CENTER_VERTICAL);
        cacheRow.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, 12, act));
        cacheRow.setPadding(Theme.dp(act, 12), Theme.dp(act, 10), Theme.dp(act, 12), Theme.dp(act, 10));
        TextView ct = Theme.text(act, "Кэш изображений и страниц", Theme.TEXT_BODY, Theme.COLOR_ON_BG, true);
        cacheRow.addView(ct, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cacheText = Theme.text(act, "…", Theme.TEXT_LABEL, Theme.COLOR_PRIMARY, true);
        cacheRow.addView(cacheText);
        LinearLayout.LayoutParams cacheLp = Theme.match();
        cacheLp.bottomMargin = Theme.dp(act, 10);
        c.addView(cacheRow, cacheLp);

        TextView clearCache = outlineButton("Очистить кэш", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Repo.clearCache();
                refreshStats();
                Ui.toast(act, "Кэш очищен");
            }
        });
        LinearLayout.LayoutParams c1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        c1.bottomMargin = Theme.dp(act, Theme.SPACING_SM);
        c.addView(clearCache, c1);

        TextView clearHistory = outlineButton("Очистить историю просмотров", true, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Ui.confirm(act, "Очистить историю?", "Все записи о просмотре и открытых страницах будут удалены.", "Очистить", new Runnable() {
                    @Override public void run() {
                        Store.clearHistory();
                        Ui.toast(act, "История очищена");
                    }
                });
            }
        });
        LinearLayout.LayoutParams c2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        c2.bottomMargin = Theme.dp(act, Theme.SPACING_SM);
        c.addView(clearHistory, c2);

        TextView clearFavs = outlineButton("Очистить избранное", true, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Ui.confirm(act, "Очистить избранное?", "Список сохранённых тайтлов будет удалён.", "Очистить", new Runnable() {
                    @Override public void run() {
                        Store.clearFavorites();
                        Ui.toast(act, "Избранное очищено");
                    }
                });
            }
        });
        LinearLayout.LayoutParams c3 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        c3.bottomMargin = Theme.dp(act, Theme.SPACING_SM);
        c.addView(clearFavs, c3);

        return c;
    }

    private LinearLayout buildDiagnosticsCard() {
        LinearLayout c = card("Диагностика", R.drawable.ic_stats, Theme.COLOR_INFO);
        c.addView(paragraph("Локальная проверка состояния приложения. Отчёт сохраняется на устройстве и не отправляется в интернет."));
        TextView open = Theme.button(act, "Открыть диагностику", false, new View.OnClickListener() {
            @Override public void onClick(View v) { act.push(new DiagnosticsScreen(act)); }
        });
        LinearLayout.LayoutParams lp = Theme.match();
        lp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        c.addView(open, lp);
        return c;
    }

    private LinearLayout buildResetCard() {
        LinearLayout c = card("Сброс настроек", R.drawable.ic_refresh, Theme.COLOR_WARNING);
        c.addView(paragraph("Вернёт настройки приложения к значениям по умолчанию: блокировка рекламы, качество, плеер, автопереход, уведомления и тёмная тема. Избранное, история, библиотека и загрузки не удаляются."));
        TextView reset = outlineButton("Сбросить настройки", true, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Ui.confirm(act, "Сбросить настройки?", "Будут сброшены только настройки приложения (блокировка рекламы, качество, плеер, автопереход, уведомления, тёмная тема). Избранное, история, библиотека и загрузки останутся.", "Сбросить", new Runnable() {
                    @Override public void run() {
                        boolean wasWinter = Theme.isWinterMode();
                        Store.resetSettings();
                        if (wasWinter) Theme.setWinterMode(act, false);
                        refreshControls();
                        refreshNotifyUi();
                        Ui.toast(act, "Настройки сброшены");
                        if (wasWinter) act.applyThemeChange();
                    }
                });
            }
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Theme.dp(act, 12);
        c.addView(reset, rlp);
        return c;
    }

    private LinearLayout buildBackupCard() {
        LinearLayout c = card("Резервная копия", R.drawable.ic_check, Theme.COLOR_SUCCESS);
        c.addView(paragraph("Экспорт/импорт библиотеки, истории, избранного, оценок и настроек (без видеофайлов)."));
        View sp = new View(act);
        LinearLayout.LayoutParams splp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(act, 10));
        c.addView(sp, splp);

        TextView exportBtn = Theme.button(act, "Экспорт в Downloads/Buddy", false, new View.OnClickListener() {
            @Override public void onClick(View v) { startBackupAction(PENDING_EXPORT); }
        });
        c.addView(exportBtn, Theme.match());

        TextView importBtn = Theme.button(act, "Импорт из Downloads/Buddy", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Ui.confirm(act, "Импорт резервной копии?", "Текущие данные библиотеки, истории, избранного, настроек и фильтров будут заменены данными из файла myanimeworld-backup.json. Отсутствующие разделы будут сброшены к значениям по умолчанию.", "Импортировать", new Runnable() {
                    @Override public void run() { startBackupAction(PENDING_IMPORT); }
                });
            }
        });
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        c.addView(importBtn, ilp);

        final TextView pathTv = Theme.text(act, "Файл: Downloads/Buddy/myanimeworld-backup.json", Theme.TEXT_CAPTION, Theme.COLOR_ON_SURFACE_DISABLED, false);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Theme.dp(act, 10);
        c.addView(pathTv, plp);

        TextView statsBtn = Theme.button(act, "Статистика просмотра", false, new View.OnClickListener() {
            @Override public void onClick(View v) { act.openStats(); }
        });
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.topMargin = Theme.dp(act, 10);
        c.addView(statsBtn, stlp);
        return c;
    }

    private void startBackupAction(int action) {
        if (hasBackupStorageAccess()) {
            pendingBackupAction = PENDING_NONE;
            waitingAllFilesSettings = false;
            runBackupAction(action);
            return;
        }
        pendingBackupAction = action;
        requestBackupStorageAccess();
    }

    private void runBackupAction(int action) {
        if (action == PENDING_EXPORT) doExportBackup();
        else if (action == PENDING_IMPORT) doImportBackup();
    }

    private boolean hasBackupStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try { return Environment.isExternalStorageManager(); } catch (Throwable t) { return false; }
        }
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                return act.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
            } catch (Throwable t) { return false; }
        }
        return true;
    }

    private void requestBackupStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            waitingAllFilesSettings = true;
            Ui.toast(act, "Нужно разрешение на доступ к файлам, чтобы сохранить/открыть резервную копию в Downloads/Buddy.");
            Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            i.setData(Uri.parse("package:" + act.getPackageName()));
            try {
                act.startActivity(i);
                return;
            } catch (Throwable ignored) {}
            try {
                act.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                return;
            } catch (Throwable e) {
                waitingAllFilesSettings = false;
                pendingBackupAction = PENDING_NONE;
                Ui.toast(act, "Не удалось открыть настройки доступа к файлам");
                return;
            }
        }
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                act.requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE, android.Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_BACKUP_STORAGE);
            } catch (Throwable t) {
                pendingBackupAction = PENDING_NONE;
                Ui.toast(act, "Не удалось запросить разрешение на доступ к файлам");
            }
            return;
        }
        // Should not happen (minSdk 26), but keep safe.
        int action = pendingBackupAction;
        pendingBackupAction = PENDING_NONE;
        runBackupAction(action);
    }

    public void onHostResume() {
        refreshUpdateUi();
        if (!waitingAllFilesSettings || pendingBackupAction == PENDING_NONE) return;
        if (hasBackupStorageAccess()) {
            int action = pendingBackupAction;
            pendingBackupAction = PENDING_NONE;
            waitingAllFilesSettings = false;
            runBackupAction(action);
        } else {
            // User came back without granting; keep no pending action to avoid loops, but inform once.
            waitingAllFilesSettings = false;
            int action = pendingBackupAction;
            pendingBackupAction = PENDING_NONE;
            if (action == PENDING_IMPORT) {
                // Try import candidates anyway (internal copy may be available) without crashing.
                doImportBackup();
            } else {
                Ui.toast(act, "Доступ к файлам не выдан. Экспорт сохранён во внутреннюю папку приложения, если возможно.");
                doExportBackup();
            }
        }
    }

    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode != REQ_BACKUP_STORAGE) return;
        boolean granted = false;
        if (grantResults != null) {
            for (int i = 0; i < grantResults.length; i++) {
                if (grantResults[i] == PackageManager.PERMISSION_GRANTED) { granted = true; break; }
            }
        }
        int action = pendingBackupAction;
        pendingBackupAction = PENDING_NONE;
        waitingAllFilesSettings = false;
        if (granted || hasBackupStorageAccess()) {
            runBackupAction(action);
        } else {
            if (action == PENDING_IMPORT) {
                Ui.toast(act, "Разрешение на файлы не выдано. Попробую найти резервную копию в доступных папках приложения.");
                doImportBackup();
            } else {
                Ui.toast(act, "Разрешение на файлы не выдано. Попробую сохранить резервную копию во внутреннюю папку приложения.");
                doExportBackup();
            }
        }
    }

    private void doExportBackup() {
        try {
            org.json.JSONObject obj = Store.exportBackup();
            final byte[] bytes = obj.toString(2).getBytes("UTF-8");
            if (bytes.length > Store.BACKUP_MAX_BYTES) {
                throw new Exception("Резервная копия превышает допустимый размер (макс. 2 МБ)");
            }
            java.io.File out = null;
            // try Downloads/Buddy
            try {
                java.io.File dir = new java.io.File("/storage/emulated/0/Download/Buddy");
                if (!dir.exists()) dir.mkdirs();
                java.io.File f = new java.io.File(dir, "myanimeworld-backup.json");
                writeFileSafely(f, bytes);
                out = f;
            } catch (Exception ignored) {}
            // fallback to app external dir
            if (out == null) {
                try {
                    java.io.File dir = act.getExternalFilesDir(null);
                    if (dir != null) {
                        java.io.File f = new java.io.File(dir, "myanimeworld-backup.json");
                        writeFileSafely(f, bytes);
                        out = f;
                    }
                } catch (Exception ignored) {}
            }
            // always internal copy
            try {
                java.io.File internal = new java.io.File(act.getFilesDir(), "myanimeworld-backup.json");
                writeFileSafely(internal, bytes);
                if (out == null) out = internal;
            } catch (Exception ignored) {}
            if (out == null) throw new Exception("Не удалось сохранить файл");
            Ui.toast(act, "Экспорт сохранён: " + out.getAbsolutePath());
        } catch (Exception e) {
            String msg = e.getMessage();
            Ui.toast(act, "Ошибка экспорта: " + (msg == null || msg.trim().isEmpty() ? "не удалось создать резервную копию" : msg));
        }
    }

    private static void writeFileSafely(java.io.File target, byte[] bytes) throws Exception {
        java.io.File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.exists()) {
            throw new Exception("Не удалось создать каталог для резервной копии");
        }
        java.io.File tmp = new java.io.File(parent, target.getName() + ".tmp");
        java.io.File bak = new java.io.File(parent, target.getName() + ".bak");
        java.io.FileOutputStream fos = null;
        try {
            fos = new java.io.FileOutputStream(tmp);
            fos.write(bytes);
            fos.flush();
            try { fos.getFD().sync(); } catch (Exception ignored) { /* best effort sync */ }
            fos.close();
            fos = null;

            // Preferred path: atomic/OS-level replace when available.
            if (tmp.renameTo(target)) {
                deleteQuietly(bak);
                return;
            }

            // Fallback: do not delete existing target before a fully written replacement exists.
            if (target.exists()) {
                deleteQuietly(bak);
                if (!target.renameTo(bak)) {
                    throw new Exception("Не удалось безопасно заменить существующий файл резервной копии");
                }
            }
            try {
                if (!tmp.renameTo(target)) {
                    // Last resort: non-atomic copy, but only from fully written tmp and with bak preserved.
                    copyFileFully(tmp, target);
                }
                deleteQuietly(tmp);
                deleteQuietly(bak);
            } catch (Exception e) {
                deleteQuietly(target); // may be partial from failed non-atomic copy
                if (bak.exists() && !target.exists()) {
                    try {
                        if (!bak.renameTo(target)) {
                            // leave .bak for recovery; report original error
                        }
                    } catch (Exception ignored) { /* leave .bak for recovery */ }
                }
                throw e;
            }
        } catch (Exception e) {
            deleteQuietly(tmp);
            throw e;
        } finally {
            if (fos != null) try { fos.close(); } catch (Exception ignored) {}
        }
    }

    private static void copyFileFully(java.io.File src, java.io.File dst) throws Exception {
        java.io.FileInputStream fis = null;
        java.io.FileOutputStream fos = null;
        java.io.File tmp = new java.io.File(dst.getParentFile(), dst.getName() + ".copytmp");
        try {
            fis = new java.io.FileInputStream(src);
            fos = new java.io.FileOutputStream(tmp);
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) {
                fos.write(buf, 0, n);
            }
            fos.flush();
            try { fos.getFD().sync(); } catch (Exception ignored) { /* best effort sync */ }
            fos.close();
            fos = null;
            fis.close();
            fis = null;
            if (!tmp.renameTo(dst)) {
                // final non-atomic write only as last resort; caller keeps bak for recovery
                java.io.FileInputStream fis2 = null;
                java.io.FileOutputStream fos2 = null;
                try {
                    fis2 = new java.io.FileInputStream(src);
                    fos2 = new java.io.FileOutputStream(dst);
                    byte[] buf2 = new byte[8192];
                    int m;
                    while ((m = fis2.read(buf2)) > 0) {
                        fos2.write(buf2, 0, m);
                    }
                    fos2.flush();
                    try { fos2.getFD().sync(); } catch (Exception ignored) { /* best effort sync */ }
                } finally {
                    if (fos2 != null) try { fos2.close(); } catch (Exception ignored) {}
                    if (fis2 != null) try { fis2.close(); } catch (Exception ignored) {}
                }
                deleteQuietly(tmp);
            } else {
                deleteQuietly(tmp);
            }
        } catch (Exception e) {
            deleteQuietly(tmp);
            deleteQuietly(dst); // avoid leaving partial target
            throw e;
        } finally {
            if (fos != null) try { fos.close(); } catch (Exception ignored) {}
            if (fis != null) try { fis.close(); } catch (Exception ignored) {}
        }
    }

    private static void deleteQuietly(java.io.File f) {
        try {
            if (f != null && f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Exception ignored) {}
    }

    private void doImportBackup() {
        try {
            java.io.File[] candidates = new java.io.File[] {
                    new java.io.File("/storage/emulated/0/Download/Buddy/myanimeworld-backup.json"),
                    act.getExternalFilesDir(null) == null ? null : new java.io.File(act.getExternalFilesDir(null), "myanimeworld-backup.json"),
                    new java.io.File(act.getFilesDir(), "myanimeworld-backup.json")
            };
            String lastAccessError = null;
            boolean foundAny = false;
            for (java.io.File f : candidates) {
                if (f == null) continue;
                java.io.FileInputStream fis = null;
                java.io.ByteArrayOutputStream bos = null;
                try {
                    boolean exists;
                    try {
                        exists = f.exists() && f.isFile();
                    } catch (SecurityException se) {
                        lastAccessError = "Нет доступа к " + f.getAbsolutePath();
                        continue;
                    }
                    if (!exists) continue;
                    foundAny = true;
                    long len;
                    try { len = f.length(); } catch (SecurityException se) { lastAccessError = "Нет доступа к " + f.getAbsolutePath(); continue; }
                    if (len < 0 || len > Store.BACKUP_MAX_BYTES) {
                        Ui.toast(act, "Ошибка импорта: превышен размер файла (макс. 2 МБ)");
                        return;
                    }
                    fis = new java.io.FileInputStream(f);
                    bos = new java.io.ByteArrayOutputStream(len > 0 && len <= Integer.MAX_VALUE ? (int) len : 8192);
                    byte[] buf = new byte[8192];
                    int n;
                    int total = 0;
                    while ((n = fis.read(buf)) > 0) {
                        total += n;
                        if (total > Store.BACKUP_MAX_BYTES) {
                            throw new Exception("Превышен размер файла резервной копии (макс. 2 МБ)");
                        }
                        bos.write(buf, 0, n);
                    }
                    final String json;
                    try {
                        java.nio.charset.CharsetDecoder dec = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
                        json = dec.decode(java.nio.ByteBuffer.wrap(bos.toByteArray())).toString();
                    } catch (Exception e) {
                        throw new Exception("Файл резервной копии имеет некорректную кодировку UTF-8");
                    }
                    String msg = Store.importBackup(json);
                    Ui.toast(act, msg);
                    return;
                } catch (SecurityException se) {
                    lastAccessError = "Нет доступа к " + f.getAbsolutePath();
                    // try next candidate
                } catch (java.io.FileNotFoundException fnf) {
                    String m = fnf.getMessage();
                    if (m != null && m.toLowerCase(java.util.Locale.US).contains("eacces")) {
                        lastAccessError = "Нет доступа к " + f.getAbsolutePath();
                        continue;
                    }
                    // file disappeared / not readable - try next
                    lastAccessError = "Не удалось открыть " + f.getAbsolutePath();
                } catch (Exception e) {
                    String m = e.getMessage();
                    // For permission-like I/O errors, try next candidate.
                    if (m != null && m.toLowerCase(java.util.Locale.US).contains("eacces")) {
                        lastAccessError = "Нет доступа к " + f.getAbsolutePath();
                        continue;
                    }
                    Ui.toast(act, "Ошибка импорта: " + (m == null || m.trim().isEmpty() ? "не удалось прочитать файл" : m));
                    return;
                } finally {
                    try { if (bos != null) bos.close(); } catch (Exception ignored) {}
                    try { if (fis != null) fis.close(); } catch (Exception ignored) {}
                }
            }
            if (!foundAny && lastAccessError != null) {
                Ui.toast(act, "Нет доступа к файлу резервной копии. Разрешите доступ к файлам и повторите импорт.");
            } else if (lastAccessError != null) {
                Ui.toast(act, "Файл резервной копии найден, но нет доступа. Разрешите доступ к файлам и повторите импорт.");
            } else {
                Ui.toast(act, "Файл резервной копии не найден");
            }
        } catch (Exception e) {
            String m = e.getMessage();
            Ui.toast(act, "Ошибка импорта: " + (m == null || m.trim().isEmpty() ? "не удалось прочитать файл" : m));
        }
    }

    private LinearLayout buildAboutCard() {
        LinearLayout c = card("О приложении", R.drawable.ic_info, Theme.COLOR_PRIMARY);
        c.addView(aboutRow("Название", "AniWorld"));
        String ver = "1.5.0";
        try {
            ver = act.getPackageManager().getPackageInfo(act.getPackageName(), 0).versionName;
        } catch (Exception ignored) {}
        c.addView(aboutRow("Версия", ver));
        c.addView(aboutRow("Источники контента", "animakima.ru, animego.me, animefox.org"));
        LinearLayout p = new LinearLayout(act);
        p.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams plp = Theme.match();
        plp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        p.addView(paragraph("Неофициальный клиент для удобного просмотра аниме с поддерживаемых источников. Приложение не хранит и не распространяет видеоматериалы: страницы, изображения и видеопотоки загружаются напрямую с источников (animakima.ru, animego.me, animefox.org) и их CDN. " +
                "Приложение не обходит авторизацию, платные подписки и ограничения правообладателей, не копирует видео и не содержит секретов. " +
                "Реклама в веб-плеерах блокируется на сетевом уровне внутри приложения."));
        c.addView(p);
        return c;
    }

    private LinearLayout aboutRow(String k, String v) {
        LinearLayout row = Theme.linear(act, LinearLayout.VERTICAL);
        row.setPadding(0, Theme.dp(act, 5), 0, Theme.dp(act, 5));
        TextView kt = Theme.text(act, k, Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        row.addView(kt, Theme.match());
        TextView vt = Theme.text(act, v, Theme.TEXT_BODY, Theme.COLOR_ON_BG, true);
        vt.setLineSpacing(Theme.dp(act, 2), 1f);
        LinearLayout.LayoutParams vlp = Theme.match();
        vlp.topMargin = Theme.dp(act, 2);
        row.addView(vt, vlp);
        return row;
    }

    private void refreshStats() {
        if (blockedText != null) {
            blockedText.setText("Заблокировано запросов: " + Store.blockedCount());
        }
        Repo.bg(new Runnable() {
            @Override public void run() {
                final long size = Repo.cacheSize();
                Repo.ui(new Runnable() {
                    @Override public void run() {
                        if (cacheText != null) cacheText.setText(formatSize(size));
                    }
                });
            }
        });
    }

    private void refreshControls() {
        if (adblockSwitch != null) adblockSwitch.setChecked(Store.adblockEnabled());
        if (autoplaySwitch != null) autoplaySwitch.setChecked(Store.autoplayNext());
        updateThemeUi();
        rebuildQualityChips();
        rebuildPlayerChips();
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " Б";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.0f КБ", bytes / 1024.0);
        return String.format(Locale.US, "%.1f МБ", bytes / (1024.0 * 1024.0));
    }

    @Override public void onShow() {
        AppUpdateManager.get(act).addListener(appUpdateListener);
        refreshControls();
        refreshStats();
        refreshNotifyUi();
        refreshUpdateUi();
    }

    @Override public void onHide() {
        try { AppUpdateManager.get(act).removeListener(appUpdateListener); } catch (Throwable ignored) {}
        super.onHide();
    }

    @Override public void destroy() {
        try { AppUpdateManager.get(act).removeListener(appUpdateListener); } catch (Throwable ignored) {}
        super.destroy();
    }

}
