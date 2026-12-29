package com.myanimeworld.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.myanimeworld.app.ui.Theme;
import com.myanimeworld.app.winter.SnowfallView;

import java.util.ArrayList;

/** Single activity hosting the tab UI and the pushed detail screens. */
public class MainActivity extends Activity {
    public FrameLayout content;
    private FrameLayout root;
    private SnowfallView snowfall;
    private LinearLayout navBar;
    private final ArrayList<BaseScreen> stack = new ArrayList<>();
    private final BaseScreen[] tabs = new BaseScreen[6];
    private static final int[] TAB_ICONS = {
            R.drawable.ic_home, R.drawable.ic_catalog, R.drawable.ic_heart, R.drawable.ic_history, R.drawable.ic_settings, R.drawable.ic_download
    };
    private static final String[] TAB_LABELS = {"Главная", "Каталог", "Библиотека", "История", "Настройки", "Загрузки"};
    private ImageView[] navIcons;
    private TextView[] navLabels;
    private int currentTab = 0;
    private int navH;
    private SplashOverlay splash;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Thread initializationThread;
    private boolean initializationReady;
    private boolean destroyed;
    private boolean started;
    private boolean resumed;
    private boolean startActionsDone;
    private boolean updateListenerAdded;
    private int pendingOpenTab;

    private View updateBanner;
    private TextView updateBannerTitle;
    private TextView updateBannerText;
    private TextView updateBannerBadge;
    private int dismissedUpdateVersionCode = -1;
    private boolean awaitingInstallPermission = false;
    private final AppUpdateManager.Listener appUpdateListener = new AppUpdateManager.Listener() {
        @Override public void onAppUpdateChanged() { refreshUpdateBanner(); }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Theme.init(this);
        applyWindowTheme();
        navH = Theme.dp(this, Theme.NAV_BAR_HEIGHT);
        root = new FrameLayout(this);
        root.setBackgroundColor(Theme.COLOR_BG);
        content = new FrameLayout(this);
        root.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Publish the first frame before touching storage, network or screen constructors.
        setContentView(root);
        // Winter-theme snow layer sits above content and below nav/banner/splash.
        syncWinterDecor();
        TextView loading = Theme.text(this, "Загрузка…", Theme.TEXT_BODY_LARGE,
                Theme.COLOR_ON_SURFACE_VARIANT, false);
        loading.setGravity(Gravity.CENTER);
        content.addView(loading, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                    v.setPadding(0, i.top, 0, i.bottom);
                    root.setClipToPadding(false);
                    if (splash != null) splash.setSystemBarInsets(i.left, i.top, i.right, i.bottom);
                    return insets;
                }
            });
        }
        int openTab = getIntent() == null ? -1 : getIntent().getIntExtra("open_tab", -1);
        pendingOpenTab = openTab == 2 ? 2 : (openTab == 5 ? 5 : 0);
        if (savedInstanceState == null) showSplash();
        initializeAsync();
    }

    /** Initialize storage and singletons away from the first-frame/main-thread path. */
    private void initializeAsync() {
        final Context app = getApplicationContext();
        initializationThread = new Thread(new Runnable() {
            @Override public void run() {
                Throwable failure = null;
                try {
                    // Application initialization runs off the main thread; wait without blocking UI.
                    App.awaitInitialization();
                    Store.init(app);
                    Repo.init(app);
                    ImageLoader.init(app);
                    // Restored downloads are NOT started automatically: the user resumes them explicitly
                    // from the Downloads tab ("Продолжить загрузки"). Restoring the singleton is enough.
                    DownloadQueue.get(app);
                    AppUpdateManager.get(app);
                } catch (Throwable t) {
                    failure = t;
                }
                final Throwable initFailure = failure;
                mainHandler.post(new Runnable() {
                    @Override public void run() { finishInitialization(initFailure); }
                });
            }
        }, "maw-cold-start");
        initializationThread.start();
    }

    /** Build all screens on the main thread only after their dependencies are ready. */
    private void finishInitialization(Throwable failure) {
        if (destroyed) return;
        if (failure == null) {
            try {
                buildNav();
                buildUpdateBanner();
                initializationReady = true;
                switchTab(pendingOpenTab);
                AppUpdateManager.get(this).addListener(appUpdateListener);
                updateListenerAdded = true;
                refreshUpdateBanner();
                if (splash != null) splash.onAppReady();
            } catch (Throwable t) {
                failure = t;
            }
        }
        if (failure != null) {
            initializationReady = false;
            android.util.Log.e("MawColdStart", "Application initialization failed", failure);
            showInitializationError();
            if (splash != null) splash.dismiss();
            return;
        }
        if (started) runStartActions();
        if (resumed) runResumeActions();
    }

    private void showInitializationError() {
        if (content == null) return;
        content.removeAllViews();
        TextView error = Theme.text(this, "Не удалось инициализировать приложение. Перезапустите его.",
                Theme.TEXT_BODY_LARGE, Theme.COLOR_ON_SURFACE_VARIANT, false);
        error.setGravity(Gravity.CENTER);
        content.addView(error, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** Cold-start splash overlay: purely visual, runs over the loading UI. */
    private void showSplash() {
        final SplashOverlay overlay = new SplashOverlay(this);
        splash = overlay;
        root.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.play(new Runnable() {
            @Override public void run() {
                if (overlay.getParent() == root) root.removeView(overlay);
                if (splash == overlay) splash = null;
                // Snow was idle under the splash; begin animating once it is gone.
                if (snowfall != null && started) snowfall.start();
            }
        });
    }

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null) {
            int tab = intent.getIntExtra("open_tab", -1);
            if (tab == 2) switchTab(2);
            else if (tab == 5) switchTab(5);
        }
    }

    /** True when notifications can be posted (Android 13+ requires the runtime permission). */
    public boolean hasNotificationPermission() {
        return Build.VERSION.SDK_INT < 33
                || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    public void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission()) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 9001);
        }
    }

    private void buildNav() {
        navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setBackgroundColor(Theme.COLOR_NAV);
        navBar.setElevation(Theme.dp(this, 10));
        navBar.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, navH, Gravity.BOTTOM));
        navIcons = new ImageView[TAB_ICONS.length];
        navLabels = new TextView[TAB_ICONS.length];
        for (int i = 0; i < TAB_ICONS.length; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(0, Theme.dp(this, 9), 0, Theme.dp(this, Theme.SPACING_XS));
            item.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Theme.COLOR_WHITE_LOW), null, null));
            ImageView iv = Theme.icon(this, TAB_ICONS[i], Theme.COLOR_ON_SURFACE_VARIANT, Theme.ICON_SIZE);
            item.addView(iv, new LinearLayout.LayoutParams(Theme.dp(this, 24), Theme.dp(this, 24)));
            TextView tv = Theme.text(this, TAB_LABELS[i], Theme.TEXT_CAPTION, Theme.COLOR_ON_SURFACE_VARIANT, false);
            tv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = Theme.dp(this, 3);
            item.addView(tv, tlp);
            item.setContentDescription(TAB_LABELS[idx]);
            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (stack.size() <= 1) switchTab(idx);
                }
            });
            navBar.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            navIcons[i] = iv;
            navLabels[i] = tv;
        }
        root.addView(navBar);
    }

    private void updateNav() {
        for (int i = 0; i < navIcons.length; i++) {
            boolean on = i == currentTab && stack.size() == 1;
            navIcons[i].setColorFilter(on ? Theme.COLOR_PRIMARY : Theme.COLOR_ON_SURFACE_VARIANT);
            navLabels[i].setTextColor(on ? Theme.COLOR_ON_BG : Theme.COLOR_ON_SURFACE_VARIANT);
        }
    }

    private void setContentBottomMargin(int marginPx) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) content.getLayoutParams();
        lp.bottomMargin = marginPx;
        content.setLayoutParams(lp);
    }

    private BaseScreen tab(int idx) {
        if (tabs[idx] == null) {
            switch (idx) {
                case 0: tabs[idx] = new HomeScreen(this); break;
                case 1: tabs[idx] = new CatalogScreen(this); break;
                case 2: tabs[idx] = new LibraryScreen(this); break;
                case 3: tabs[idx] = new HistoryScreen(this); break;
                case 4: tabs[idx] = new SettingsScreen(this); break;
                case 5: tabs[idx] = new DownloadsScreen(this); break;
                default: break;
            }
        }
        return tabs[idx];
    }

    private void showContentView(BaseScreen screen) {
        View view = screen.view();
        if (content.getChildCount() == 1 && content.getChildAt(0) == view) return;
        content.removeAllViews();
        content.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    public void switchTab(int idx) {
        if (idx < 0 || idx >= tabs.length) return;
        if (!initializationReady) {
            pendingOpenTab = idx;
            return;
        }
        final BaseScreen target = tab(idx);
        if (stack.size() == 1 && stack.get(0) == target) {
            target.onShow();
            return;
        }
        if (!stack.isEmpty()) {
            BaseScreen old = stack.get(stack.size() - 1);
            old.onHide();
            for (int i = stack.size() - 1; i >= 0; i--) {
                BaseScreen s = stack.get(i);
                if (s != target) s.destroy();
            }
            stack.clear();
        }
        currentTab = idx;
        stack.add(target);
        showContentView(target);
        navBar.setVisibility(View.VISIBLE);
        setContentBottomMargin(navH);
        updateNav();
        target.onShow();
    }

    /** Applies palette-aware window background and system bar colors. */
    private void applyWindowTheme() {
        try {
            getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(Theme.COLOR_BG));
            getWindow().setStatusBarColor(Theme.COLOR_BG);
            getWindow().setNavigationBarColor(Theme.COLOR_NAV);
        } catch (Throwable ignored) { /* keep system defaults */ }
        if (root != null) root.setBackgroundColor(Theme.COLOR_BG);
    }

    /**
     * Rebuilds the whole visible UI after Theme.setWinterMode() changed the palette,
     * so every tab, header, card, chart and system bar picks up the new theme.
     */
    public void applyThemeChange() {
        if (destroyed || !initializationReady) return;
        int target = currentTab;
        BaseScreen[] oldStack = stack.toArray(new BaseScreen[stack.size()]);
        stack.clear();
        for (BaseScreen s : oldStack) {
            if (!isCachedTab(s)) s.destroy();
        }
        for (int i = 0; i < tabs.length; i++) {
            if (tabs[i] != null) {
                tabs[i].destroy();
                tabs[i] = null;
            }
        }
        if (navBar != null && navBar.getParent() == root) root.removeView(navBar);
        navBar = null;
        navIcons = null;
        navLabels = null;
        if (updateBanner != null && updateBanner.getParent() == root) root.removeView(updateBanner);
        updateBanner = null;
        applyWindowTheme();
        syncWinterDecor();
        buildNav();
        buildUpdateBanner();
        switchTab(target);
        refreshUpdateBanner();
    }

    /**
     * Keeps the decorative falling-snow layer in sync with the active theme:
     * added above content (index 1) only in winter mode, removed and stopped
     * in the base dark theme. Never focusable or touchable.
     */
    private void syncWinterDecor() {
        if (root == null) return;
        if (Theme.isWinterMode()) {
            if (snowfall == null) {
                snowfall = new SnowfallView(this);
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                root.addView(snowfall, Math.min(1, root.getChildCount()), lp);
                if (started) snowfall.start();
            }
        } else if (snowfall != null) {
            snowfall.stop();
            if (snowfall.getParent() == root) root.removeView(snowfall);
            snowfall = null;
        }
    }

    private boolean isCachedTab(BaseScreen s) {
        for (BaseScreen t : tabs) {
            if (t == s) return true;
        }
        return false;
    }

    public void push(BaseScreen s) {
        if (!initializationReady) return;
        if (stack.isEmpty()) {
            BaseScreen root = tab(currentTab);
            if (root != null) stack.add(root);
        } else {
            stack.get(stack.size() - 1).onHide();
        }
        stack.add(s);
        showContentView(s);
        navBar.setVisibility(View.GONE);
        setContentBottomMargin(0);
        s.onShow();
    }

    private boolean pop() {
        if (stack.size() <= 1) return false;
        BaseScreen top = stack.remove(stack.size() - 1);
        top.onHide();
        top.destroy();
        BaseScreen now = stack.get(stack.size() - 1);
        showContentView(now);
        if (stack.size() == 1) {
            navBar.setVisibility(View.VISIBLE);
            setContentBottomMargin(navH);
            updateNav();
        }
        now.onShow();
        return true;
    }

    public BaseScreen topScreen() {
        return stack.isEmpty() ? null : stack.get(stack.size() - 1);
    }

    public int currentTab() { return currentTab; }

    @Override public void onBackPressed() {
        if (splash != null && splash.isShowing()) {
            splash.dismiss();
            return;
        }
        if (!initializationReady) return;
        BaseScreen top = topScreen();
        if (top != null && top.onBack()) return;
        if (pop()) return;
        if (currentTab != 0) {
            switchTab(0);
            return;
        }
        super.onBackPressed();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        started = false;
        resumed = false;
        if (initializationThread != null) initializationThread.interrupt();
        mainHandler.removeCallbacksAndMessages(null);
        if (snowfall != null) {
            snowfall.stop();
            if (root != null && snowfall.getParent() == root) root.removeView(snowfall);
            snowfall = null;
        }
        if (splash != null) {
            SplashOverlay s = splash;
            splash = null;
            s.cancel();
            if (root != null && s.getParent() == root) root.removeView(s);
        }
        if (updateListenerAdded) {
            try { AppUpdateManager.get(this).removeListener(appUpdateListener); } catch (Throwable ignored) {}
            updateListenerAdded = false;
        }
        for (BaseScreen s : stack) s.destroy();
        stack.clear();
        super.onDestroy();
    }

    private boolean stoppedForConfigChange = false;

    @Override protected void onStart() {
        super.onStart();
        started = true;
        if (snowfall != null && splash == null) snowfall.start();
        if (initializationReady) runStartActions();
    }

    private void runStartActions() {
        if (!initializationReady || !started || startActionsDone) return;
        startActionsDone = true;
        if (!stoppedForConfigChange) {
            AppUpdateManager.get(this).requestAutoCheckOnOpen();
            ReleaseChecker.maybeAutoCheck(this);
        }
    }

    @Override protected void onStop() {
        if (snowfall != null) snowfall.stop();
        started = false;
        startActionsDone = false;
        stoppedForConfigChange = isChangingConfigurations();
        super.onStop();
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (initializationReady) runResumeActions();
    }

    private void runResumeActions() {
        if (!initializationReady || !resumed) return;
        refreshUpdateBanner();
        if (awaitingInstallPermission) {
            awaitingInstallPermission = false;
            AppUpdateManager mgr = AppUpdateManager.get(this);
            AppUpdateManager.Snapshot s = mgr.snapshot();
            if (s.update != null && s.downloadState == AppUpdateManager.DownloadState.READY) {
                if (mgr.canInstallPackages()) {
                    startUpdateFlowFromUi();
                } else {
                    Ui.toast(this, "Разрешение на установку не выдано");
                }
            }
        }
        // Refresh the visible tab when coming back (e.g. favorites changed on the title page)
        if (stack.size() == 1) {
            BaseScreen top = topScreen();
            if (top instanceof LibraryScreen || top instanceof HistoryScreen || top instanceof SettingsScreen) {
                // onShow is cheap for these screens; called again to reflect external changes
                top.onShow();
            }
            if (top instanceof SettingsScreen) {
                ((SettingsScreen) top).onHostResume();
            }
        } else {
            BaseScreen top = topScreen();
            if (top instanceof SettingsScreen) {
                ((SettingsScreen) top).onHostResume();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 9101) {
            // Forward backup storage permission result to SettingsScreen (tab or pushed screen).
            if (stack != null) {
                for (int i = stack.size() - 1; i >= 0; i--) {
                    BaseScreen s = stack.get(i);
                    if (s instanceof SettingsScreen) {
                        ((SettingsScreen) s).onRequestPermissionsResult(requestCode, permissions, grantResults);
                        return;
                    }
                }
            }
            BaseScreen settingsTab = tab(4);
            if (settingsTab instanceof SettingsScreen) {
                ((SettingsScreen) settingsTab).onRequestPermissionsResult(requestCode, permissions, grantResults);
            }
            return;
        }
        // POST_NOTIFICATIONS (9001) and others: no-op.
    }

    // ------------------------------------------------------------ app update banner

    private void buildUpdateBanner() {
        LinearLayout card = Theme.linear(this, LinearLayout.VERTICAL);
        card.setBackground(Theme.roundedStroke(Theme.COLOR_SURFACE_2, Theme.COLOR_PRIMARY_STROKE_STRONG, 1, Theme.RADIUS_XL, this));
        card.setPadding(Theme.dp(this, 14), Theme.dp(this, Theme.SPACING_MD), Theme.dp(this, 14), Theme.dp(this, Theme.SPACING_MD));
        card.setElevation(Theme.dp(this, 8));
        card.setClickable(true);

        LinearLayout topRow = Theme.linear(this, LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        updateBannerTitle = Theme.text(this, "Доступно обновление", Theme.TEXT_BODY_LARGE, Theme.COLOR_ON_BG, true);
        topRow.addView(updateBannerTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        updateBannerBadge = Theme.text(this, "Обычное обновление", Theme.TEXT_CAPTION, Theme.COLOR_PRIMARY, true);
        updateBannerBadge.setBackground(Theme.roundedStroke(Theme.COLOR_PRIMARY_OVERLAY, Theme.COLOR_PRIMARY_STROKE, 1, 10, this));
        updateBannerBadge.setPadding(Theme.dp(this, Theme.SPACING_SM), Theme.dp(this, Theme.SPACING_XS), Theme.dp(this, Theme.SPACING_SM), Theme.dp(this, Theme.SPACING_XS));
        topRow.addView(updateBannerBadge, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(topRow, Theme.match());

        updateBannerText = Theme.text(this, "", Theme.TEXT_BODY_SMALL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        LinearLayout.LayoutParams tlp = Theme.match();
        tlp.topMargin = Theme.dp(this, 6);
        card.addView(updateBannerText, tlp);

        LinearLayout actions = Theme.linear(this, LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams alp = Theme.match();
        alp.topMargin = Theme.dp(this, 10);
        card.addView(actions, alp);

        TextView close = Theme.text(this, "Закрыть", Theme.TEXT_BODY_SMALL, Theme.COLOR_ON_SURFACE_VARIANT, true);
        close.setPadding(Theme.dp(this, 10), Theme.dp(this, Theme.SPACING_SM), Theme.dp(this, 10), Theme.dp(this, Theme.SPACING_SM));
        close.setContentDescription("Закрыть обновление");
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                AppUpdateInfo info = AppUpdateManager.get(MainActivity.this).getUpdate();
                if (info != null) dismissedUpdateVersionCode = info.versionCode;
                if (updateBanner != null) updateBanner.setVisibility(View.GONE);
            }
        });
        actions.addView(close, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView details = Theme.text(this, "Подробнее", Theme.TEXT_BODY_SMALL, Theme.COLOR_PRIMARY, true);
        details.setPadding(Theme.dp(this, 10), Theme.dp(this, Theme.SPACING_SM), Theme.dp(this, 10), Theme.dp(this, Theme.SPACING_SM));
        details.setContentDescription("Подробнее об обновлении");
        details.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showUpdateDetailsDialog(); }
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.leftMargin = Theme.dp(this, Theme.SPACING_XS);
        actions.addView(details, dlp);

        TextView updateBtn = Theme.text(this, "Обновить", Theme.TEXT_BODY_SMALL, Theme.COLOR_ON_BG, true);
        updateBtn.setBackground(Theme.ripple(Theme.COLOR_PRIMARY, Theme.RADIUS_MD, this));
        updateBtn.setPadding(Theme.dp(this, 14), Theme.dp(this, 9), Theme.dp(this, 14), Theme.dp(this, 9));
        updateBtn.setContentDescription("Обновить приложение");
        updateBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startUpdateFlowFromUi(); }
        });
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ulp.leftMargin = Theme.dp(this, Theme.SPACING_SM);
        actions.addView(updateBtn, ulp);

        FrameLayout wrap = new FrameLayout(this);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        flp.leftMargin = Theme.dp(this, Theme.SPACING_MD);
        flp.rightMargin = Theme.dp(this, Theme.SPACING_MD);
        flp.topMargin = Theme.dp(this, Theme.SPACING_SM);
        wrap.setLayoutParams(flp);
        wrap.addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        wrap.setVisibility(View.GONE);
        updateBanner = wrap;
        root.addView(wrap);
    }

    private void refreshUpdateBanner() {
        if (!initializationReady || updateBanner == null) return;
        AppUpdateManager.Snapshot s = AppUpdateManager.get(this).snapshot();
        AppUpdateInfo info = s.update;
        if (info == null) {
            updateBanner.setVisibility(View.GONE);
            return;
        }
        if (dismissedUpdateVersionCode == info.versionCode) {
            updateBanner.setVisibility(View.GONE);
            return;
        }
        // Show banner when an update is available (including cached/error fallback with known update).
        updateBannerTitle.setText("Доступно обновление");
        updateBannerText.setText("Версия " + info.versionName + " (код " + info.versionCode + ")");
        updateBannerBadge.setText(info.importanceLabel());
        if (info.isImportant()) {
            updateBannerBadge.setTextColor(Theme.COLOR_UPDATE_WARNING);
            updateBannerBadge.setBackground(Theme.roundedStroke(Theme.COLOR_UPDATE_SUCCESS_SOFT, Theme.COLOR_UPDATE_SUCCESS_STROKE, 1, 10, this));
        } else {
            updateBannerBadge.setTextColor(Theme.COLOR_PRIMARY);
            updateBannerBadge.setBackground(Theme.roundedStroke(Theme.COLOR_PRIMARY_OVERLAY, Theme.COLOR_PRIMARY_STROKE, 1, 10, this));
        }
        updateBanner.setVisibility(View.VISIBLE);
    }

    public void showUpdateDetailsDialog() {
        final AppUpdateManager.Snapshot s = AppUpdateManager.get(this).snapshot();
        final AppUpdateInfo info = s.update;
        if (info == null) {
            Ui.toast(this, "Информация об обновлении недоступна");
            return;
        }
        String current = "?";
        try { current = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        StringBuilder msg = new StringBuilder();
        msg.append("Текущая версия: ").append(current).append(" (код ").append(installedVersionCodeSafe()).append(")\n");
        msg.append("Новая версия: ").append(info.versionName).append(" (код ").append(info.versionCode).append(")\n");
        msg.append("Важность: ").append(info.importanceLabel()).append("\n\n");
        String notes = info.releaseNotes == null ? "" : info.releaseNotes.trim();
        msg.append(notes.isEmpty() ? "Описание изменений отсутствует." : notes);

        android.app.AlertDialog.Builder b = Theme.dialogBuilder(this);
        b.setTitle("Обновление AniWorld");
        b.setMessage(msg.toString());
        b.setPositiveButton("Обновить", new android.content.DialogInterface.OnClickListener() {
            @Override public void onClick(android.content.DialogInterface d, int w) {
                startUpdateFlowFromUi();
            }
        });
        b.setNegativeButton("Закрыть", null);
        b.show();
    }

    public void startUpdateFlowFromUi() {
        final AppUpdateManager mgr = AppUpdateManager.get(this);
        AppUpdateManager.Snapshot s = mgr.snapshot();
        final AppUpdateInfo info = s.update;
        if (info == null) {
            Ui.toast(this, "Нет доступного обновления");
            return;
        }
        if (s.downloadState == AppUpdateManager.DownloadState.DOWNLOADING) {
            Ui.toast(this, "Загрузка уже выполняется");
            switchTab(4);
            return;
        }
        if (s.downloadState == AppUpdateManager.DownloadState.READY) {
            // verify/install
            if (!mgr.canInstallPackages()) {
                showInstallPermissionDialog();
                return;
            }
            AppUpdateManager.InstallStartResult r = mgr.startInstall(this);
            Ui.toast(this, r.message);
            if (!r.started && !mgr.canInstallPackages()) showInstallPermissionDialog();
            return;
        }
        // start download and open settings for progress
        mgr.startDownload();
        Ui.toast(this, "Загрузка обновления началась");
        switchTab(4);
    }

    public void showInstallPermissionDialog() {
        android.app.AlertDialog.Builder b = Theme.dialogBuilder(this);
        b.setTitle("Разрешите установку");
        b.setMessage("Чтобы установить обновление AniWorld, разрешите установку приложений из этого источника в настройках Android. После этого вернитесь в приложение и нажмите «Установить».");
        b.setPositiveButton("Открыть настройки", new android.content.DialogInterface.OnClickListener() {
            @Override public void onClick(android.content.DialogInterface d, int w) {
                awaitingInstallPermission = true;
                AppUpdateManager.get(MainActivity.this).openUnknownAppSources(MainActivity.this);
            }
        });
        b.setNegativeButton("Отмена", null);
        b.show();
    }

    private int installedVersionCodeSafe() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) return (int) pi.getLongVersionCode();
            return pi.versionCode;
        } catch (Throwable t) { return 0; }
    }

    // ------------------------------------------------------------ navigation

    public void openTitle(Models.Anime a) {
        openTitle(a.url, a.title, a.poster, a.status, a.episodes);
    }

    public void openTitle(String url, String title, String poster, String status, String episodes) {
        if (url == null || url.isEmpty()) return;
        push(new TitleScreen(this, url, title, poster, status, episodes));
    }

    public void openTitleByUrl(String url) {
        if (url == null || url.isEmpty()) return;
        openTitle(url, "", "", "", "");
    }

    public void openSearch() {
        push(new SearchScreen.AndroidScreen(this));
    }

    public void openCompilation(String urlPath, String title) {
        push(new CompilationScreen(this, urlPath, title));
    }

    public void openStats() {
        push(new StatsScreen(this));
    }

    public void openSchedule() {
        push(new com.myanimeworld.app.schedule.ScheduleScreen.AndroidScreen(this));
    }

    public void openCatalogWithGenre(String genreName) {
        switchTab(1);
        BaseScreen s = tab(1);
        if (s instanceof CatalogScreen) ((CatalogScreen) s).presetGenre(genreName);
    }

    /** Open a real genre/tag listing (AnimeFox/AnimeGO) by URL. */
    public void openGenre(String source, String genreUrl, String name) {
        push(new GenreScreen(this, source, genreUrl, name));
    }
}
