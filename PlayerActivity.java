package com.myanimeworld.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.VideoView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Full-screen player activity.
 * Native mode ("main" player): direct HLS stream in VideoView with custom controls, no ads.
 * Web mode (cdnvh / kodik / alloha): the site's player page in a hardened WebView with
 * network-level ad blocking and scripted player start.
 */
public class PlayerActivity extends Activity implements AdBlockWebViewClient.Callback {
    public static final String EX_URL = "url";
    public static final String EX_SID = "sid";
    public static final String EX_IDX = "idx";
    public static final String EX_LABEL = "label";
    public static final String EX_PLAYER = "player";
    public static final String EX_TITLE = "title";
    public static final String EX_LOCAL = "local";
    public static final String EX_LOCAL_PATH = "localPath";
    public static final String EX_SOURCE = "source";
    public static final String EX_WEB_URL = "webUrl";
    public static final String EX_REFERER = "referer";

    public static void launch(Activity from, String url, String sid, int epIdx, String epLabel, String player, String title) {
        Intent i = new Intent(from, PlayerActivity.class);
        i.putExtra(EX_URL, url == null ? "" : url);
        i.putExtra(EX_SID, sid == null ? "" : sid);
        i.putExtra(EX_IDX, epIdx);
        i.putExtra(EX_LABEL, epLabel == null ? "" : epLabel);
        i.putExtra(EX_PLAYER, player == null ? "" : player);
        i.putExtra(EX_TITLE, title == null ? "" : title);
        from.startActivity(i);
    }

    /** Launch web player for an alternative source (direct embed URL). */
    public static void launchAlt(Activity from, String pageUrl, String webUrl, String referer, String source, String title, String epLabel) {
        Intent i = new Intent(from, PlayerActivity.class);
        i.putExtra(EX_URL, pageUrl == null ? "" : pageUrl);
        i.putExtra(EX_WEB_URL, webUrl == null ? "" : webUrl);
        i.putExtra(EX_REFERER, referer == null ? "" : referer);
        i.putExtra(EX_SOURCE, source == null ? "" : source);
        i.putExtra(EX_PLAYER, "web");
        i.putExtra(EX_TITLE, title == null ? "" : title);
        i.putExtra(EX_LABEL, epLabel == null ? "" : epLabel);
        from.startActivity(i);
    }

    /** Launch the player on a file that was downloaded by the app. No network needed. */
    public static void launchLocal(Activity from, String filePath, String title) {
        Intent i = new Intent(from, PlayerActivity.class);
        i.putExtra(EX_LOCAL, true);
        i.putExtra(EX_LOCAL_PATH, filePath);
        i.putExtra(EX_TITLE, title == null ? "" : title);
        from.startActivity(i);
    }

    // ------------------------------------------------------------- state

    private String url = "", sid = "", epLabel = "", requestedPlayer = "", titleExtra = "";
    private String localPath = "";
    private String source = "";
    private String webUrl = "";
    private String webReferer = "";
    private int epIdx = -1;
    private Models.TitleInfo info;
    private String playerKey = "";
    private final List<Models.Quality> qualities = new ArrayList<>();
    private int qualityIdx = 0;

    private boolean webMode = false;
    private boolean fullscreen = false;
    private boolean fillMode = false;
    private boolean destroyed = false;
    private boolean prepared = false;
    private boolean buffering = false;
    private boolean controlsVisible = true;
    private boolean errorShowing = false;
    private boolean userSeeking = false;
    private boolean lastPlaying = false;
    private boolean wasPlayingBeforePause = false;
    private boolean webReady = false;
    private boolean barsHidden = false;
    private int barsHiddenState = -1;
    private int dur = 0;
    private int insetTop = 0, insetBottom = 0;
    private long pendingStartMs = 0;
    private long lastPosSave = 0;
    private boolean autoMarkedWatched = false;
    private int pendingSeek = 0;
    private int playerViewSeq = 0;
    private Runnable prepareTimeout;
    private LocalProxy localProxy;
    private long webPosMs = 0;
    private long webDurMs = 0;
    private long webLastPosSave = 0;

    private final Handler h = new Handler(Looper.getMainLooper());

    // ------------------------------------------------------------- views

    private FrameLayout root, stage, loadingOverlay, errorOverlay, centerBox;
    private LinearLayout nativeControls, topBar, infoPanel, infoButtons, webHeader;
    private TextView webBlocked;
    private ImageView webFs;
    private ImageView webFsFloat;
    private TextView webFsAdjustFloat;
    private TextView webHeaderAdjustBtn;
    private ImageView webAdjustBtn;
    private View webAdjustOverlay;
    private TextView webAdjustReset;
    private TextView webAdjustHint;
    private boolean webAdjustMode = false;
    private float webTx = 0f, webTy = 0f, webScale = 1f;
    private TextView downloadBtn;
    private LinearLayout infoRowA;
    private LinearLayout infoRowB;
    private ScrollView infoScroll;
    private ProgressBar centerSpin;
    private ImageView centerPlay, bottomPlay, prevBtn, nextBtn, listBtn, bottomFs, topFullscreen;
    private ImageView topBack;
    private TextView topTitle, topBlocked, errorText, errorRetry, errorAlt, timeText, qualityBtn, infoTitle, infoSub, infoNote;
    private TextView speedBtn, timerBtn, pipBtn;
    private float playbackSpeed = 1.0f;
    private long sleepTimerEndMs = 0;
    private boolean sleepAtEpisodeEnd = false;
    private Runnable sleepTimerRunnable = null;
    private TextView nextOverlay;
    private Runnable nextCountdownRunnable = null;
    private int nextCountdownLeft = 0;
    private android.media.MediaPlayer mediaPlayer;
    private SeekBar seekBar;
    private VideoView video;
    private WebView web;
    private FrameLayout webContainer;
    private AdBlockWebViewClient webClient;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private Runnable retryAction, altAction;

    // ------------------------------------------------------------- lifecycle

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Store.init(this);
        Repo.init(this);
        ImageLoader.init(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setBackgroundDrawable(new ColorDrawable(0xFF000000));
        Intent it = getIntent();
        boolean localFile = false;
        if (it != null) {
            url = nvl(it.getStringExtra(EX_URL));
            sid = nvl(it.getStringExtra(EX_SID));
            epIdx = it.getIntExtra(EX_IDX, -1);
            epLabel = nvl(it.getStringExtra(EX_LABEL));
            requestedPlayer = nvl(it.getStringExtra(EX_PLAYER));
            titleExtra = nvl(it.getStringExtra(EX_TITLE));
            localFile = it.getBooleanExtra(EX_LOCAL, false);
            localPath = nvl(it.getStringExtra(EX_LOCAL_PATH));
            source = nvl(it.getStringExtra(EX_SOURCE));
            webUrl = nvl(it.getStringExtra(EX_WEB_URL));
            webReferer = nvl(it.getStringExtra(EX_REFERER));
        }
        if (!localFile && url.isEmpty()) {
            finish();
            return;
        }
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        buildUi();
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    android.graphics.Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    insetTop = i.top;
                    insetBottom = i.bottom;
                    applyInsetsToRoot();
                    return insets;
                }
            });
        }
        if (localFile) {
            playLocalFile();
        } else if (webUrl != null && !webUrl.isEmpty()) {
            startAltWeb();
        } else {
            loadTitle(false);
        }
        root.post(new Runnable() {
            @Override public void run() { applyLayout(); }
        });
    }

    private static String nvl(String s) { return s == null ? "" : s; }

    private void buildUi() {
        stage = new FrameLayout(this);
        stage.setBackgroundColor(Color.BLACK);
        stage.setClickable(true);
        root.addView(stage, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 220)));

        buildInfoPanel();
        buildOverlays();
        buildNativeControls();
        buildTopBar();
        applyLayout();
    }

    private void buildInfoPanel() {
        infoScroll = new ScrollView(this);
        infoScroll.setBackgroundColor(Ui.BG);
        infoScroll.setVerticalScrollBarEnabled(false);
        infoPanel = Ui.linear(this, LinearLayout.VERTICAL);
        infoPanel.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 24));

        // In web mode the player fills the whole stage, so its navigation row lives here,
        // under the video, instead of overlapping the site's own player header.
        webHeader = Ui.linear(this, LinearLayout.HORIZONTAL);
        webHeader.setGravity(Gravity.CENTER_VERTICAL);
        webHeader.setVisibility(View.GONE);
        ImageView wBack = Ui.icon(this, R.drawable.ic_back, Ui.TEXT, 22);
        wBack.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        wBack.setBackground(Ui.ripple(Ui.SURFACE2, 50, this));
        wBack.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onBackPressed(); }
        });
        webHeader.addView(wBack, new LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42)));
        TextView wLabel = Ui.text(this, "Назад", 14, Ui.TEXT, true);
        LinearLayout.LayoutParams wllp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wllp.leftMargin = Ui.dp(this, 10);
        webHeader.addView(wLabel, wllp);
        webBlocked = Ui.text(this, "Заблокировано: 0", 12, Ui.ACCENT, true);
        webBlocked.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        webBlocked.setBackground(Ui.round(0x22A66BFF, 12, this));
        webHeader.addView(webBlocked, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        webHeaderAdjustBtn = Ui.text(this, "⇕", 16, Ui.TEXT, true);
        webHeaderAdjustBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        webHeaderAdjustBtn.setBackground(Ui.ripple(Ui.SURFACE2, 12, this));
        webHeaderAdjustBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleWebAdjustMode(); }
        });
        LinearLayout.LayoutParams walp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        walp.leftMargin = Ui.dp(this, 8);
        webHeader.addView(webHeaderAdjustBtn, walp);
        ImageView wFs = Ui.icon(this, R.drawable.ic_fullscreen, Ui.TEXT, 20);
        wFs.setPadding(Ui.dp(this, 9), Ui.dp(this, 9), Ui.dp(this, 9), Ui.dp(this, 9));
        wFs.setBackground(Ui.ripple(Ui.SURFACE2, 50, this));
        wFs.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleFullscreen(); }
        });
        LinearLayout.LayoutParams wflp = new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38));
        wflp.leftMargin = Ui.dp(this, 8);
        webHeader.addView(wFs, wflp);
        LinearLayout.LayoutParams whlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        whlp.bottomMargin = Ui.dp(this, 12);
        infoPanel.addView(webHeader, whlp);
        this.webFs = wFs;

        infoTitle = Ui.title(this, titleExtra.isEmpty() ? "Загрузка…" : titleExtra, 19);
        infoTitle.setMaxLines(2);
        infoTitle.setEllipsize(TextUtils.TruncateAt.END);
        infoPanel.addView(infoTitle, Ui.match());
        infoSub = Ui.text(this, "", 13, Ui.ACCENT, true);
        LinearLayout.LayoutParams slp = Ui.match();
        slp.topMargin = Ui.dp(this, 6);
        infoPanel.addView(infoSub, slp);
        infoNote = Ui.text(this, "Подготовка плеера…", 13, Ui.MUTED, false);
        infoNote.setLineSpacing(Ui.dp(this, 2), 1.15f);
        LinearLayout.LayoutParams nlp = Ui.match();
        nlp.topMargin = Ui.dp(this, 8);
        infoPanel.addView(infoNote, nlp);

        infoButtons = Ui.linear(this, LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blp = Ui.match();
        blp.topMargin = Ui.dp(this, 16);
        infoPanel.addView(infoButtons, blp);

        infoRowA = Ui.linear(this, LinearLayout.HORIZONTAL);
        infoButtons.addView(infoRowA, Ui.match());
        TextView b1 = smallBtn("Серии", new View.OnClickListener() {
            @Override public void onClick(View v) { showEpisodesDialog(); }
        });
        TextView b2 = smallBtn("Сменить плеер", new View.OnClickListener() {
            @Override public void onClick(View v) { showPlayerDialog(); }
        });
        addWeighted(infoRowA, b1, 0, 4);
        addWeighted(infoRowA, b2, 4, 0);

        infoRowB = Ui.linear(this, LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rblp = Ui.match();
        rblp.topMargin = Ui.dp(this, 8);
        infoButtons.addView(infoRowB, rblp);
        downloadBtn = smallBtn("Скачать серию", new View.OnClickListener() {
            @Override public void onClick(View v) { downloadCurrentEpisode(); }
        });
        TextView b3 = smallBtn("Повторить", new View.OnClickListener() {
            @Override public void onClick(View v) { startCurrentPlayer(); }
        });
        addWeighted(infoRowB, downloadBtn, 0, 4);
        addWeighted(infoRowB, b3, 4, 0);

        infoScroll.addView(infoPanel, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(infoScroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private TextView smallBtn(String label, View.OnClickListener click) {
        TextView b = Ui.button(this, label, false, click);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setPadding(Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10));
        return b;
    }

    private void addWeighted(LinearLayout row, View v, int leftDp, int rightDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p.leftMargin = Ui.dp(this, leftDp);
        p.rightMargin = Ui.dp(this, rightDp);
        row.addView(v, p);
    }

    private void buildOverlays() {
        // loading overlay
        loadingOverlay = new FrameLayout(this);
        loadingOverlay.setBackgroundColor(0xCC000000);
        ProgressBar spinner = new ProgressBar(this);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(Ui.ACCENT));
        loadingOverlay.addView(spinner, new FrameLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42), Gravity.CENTER));
        stage.addView(loadingOverlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        loadingOverlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { /* swallow taps while loading */ }
        });

        // error overlay
        errorOverlay = new FrameLayout(this);
        errorOverlay.setBackgroundColor(0xF20B0810);
        errorOverlay.setVisibility(View.GONE);
        errorOverlay.setClickable(true);
        LinearLayout box = Ui.linear(this, LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(Ui.dp(this, 22), Ui.dp(this, 16), Ui.dp(this, 22), Ui.dp(this, 16));
        errorText = Ui.text(this, "", 15, Ui.TEXT, false);
        errorText.setGravity(Gravity.CENTER);
        box.addView(errorText, Ui.match());
        errorRetry = Ui.button(this, "Повторить", true, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Runnable r = retryAction;
                if (r != null) r.run();
            }
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Ui.dp(this, 14);
        box.addView(errorRetry, rlp);
        errorAlt = Ui.button(this, "Назад", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Runnable r = altAction;
                if (r != null) r.run();
            }
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = Ui.dp(this, 8);
        box.addView(errorAlt, alp);
        errorOverlay.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        stage.addView(errorOverlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Web adjust overlay: drag to move, pinch to zoom (manual fix when video is shifted/cropped).
        webAdjustOverlay = new FrameLayout(this);
        webAdjustOverlay.setVisibility(View.GONE);
        webAdjustOverlay.setBackgroundColor(0x33000000);
        webAdjustOverlay.setClickable(true);
        webAdjustHint = Ui.text(this, "Режим настройки: тяните видео пальцем, щипок — масштаб. Кнопка «Сброс» вернёт как было.", 13, Ui.TEXT, false);
        webAdjustHint.setGravity(Gravity.CENTER);
        webAdjustHint.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        webAdjustHint.setBackground(Ui.round(0xAA000000, 12, this));
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        hlp.leftMargin = Ui.dp(this, 12); hlp.rightMargin = Ui.dp(this, 12); hlp.topMargin = Ui.dp(this, 12);
        ((FrameLayout) webAdjustOverlay).addView(webAdjustHint, hlp);

        LinearLayout adjBtns = Ui.linear(this, LinearLayout.HORIZONTAL);
        adjBtns.setGravity(Gravity.CENTER);
        webAdjustReset = Ui.button(this, "Сброс", false, new View.OnClickListener() {
            @Override public void onClick(View v) { resetWebAdjust(); }
        });
        TextView done = Ui.button(this, "Готово", true, new View.OnClickListener() {
            @Override public void onClick(View v) { toggleWebAdjustMode(); }
        });
        LinearLayout.LayoutParams rlp2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp2.rightMargin = Ui.dp(this, 10);
        adjBtns.addView(webAdjustReset, rlp2);
        adjBtns.addView(done, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams blp2 = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        blp2.bottomMargin = Ui.dp(this, 16);
        ((FrameLayout) webAdjustOverlay).addView(adjBtns, blp2);

        webAdjustOverlay.setOnTouchListener(new View.OnTouchListener() {
            float lastX, lastY, lastDist;
            boolean dragging = false, pinching = false;
            @Override public boolean onTouch(View v, android.view.MotionEvent e) {
                int action = e.getActionMasked();
                if (action == android.view.MotionEvent.ACTION_DOWN) {
                    dragging = true; pinching = false;
                    lastX = e.getX(); lastY = e.getY();
                    return true;
                } else if (action == android.view.MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() >= 2) {
                    pinching = true; dragging = false;
                    lastDist = dist(e);
                    return true;
                } else if (action == android.view.MotionEvent.ACTION_MOVE) {
                    if (pinching && e.getPointerCount() >= 2) {
                        float d = dist(e);
                        if (lastDist > 10f) {
                            float factor = d / lastDist;
                            webScale = Math.max(0.5f, Math.min(3.0f, webScale * factor));
                            applyWebTransform();
                        }
                        lastDist = d;
                    } else if (dragging) {
                        webTx += (e.getX() - lastX);
                        webTy += (e.getY() - lastY);
                        lastX = e.getX(); lastY = e.getY();
                        applyWebTransform();
                    }
                    return true;
                } else if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
                    dragging = false; pinching = false;
                    return true;
                }
                return true;
            }
            private float dist(android.view.MotionEvent e) {
                if (e.getPointerCount() < 2) return 0f;
                float dx = e.getX(0) - e.getX(1);
                float dy = e.getY(0) - e.getY(1);
                return (float) Math.sqrt(dx * dx + dy * dy);
            }
        });
        stage.addView(webAdjustOverlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildTopBar() {
        topBar = Ui.linear(this, LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(Ui.dp(this, 2), 0, Ui.dp(this, 6), 0);
        topBar.setBackground(Ui.gradient(0xD9000000, 0x00000000, 0, this));
        topBack = Ui.icon(this, R.drawable.ic_back, Color.WHITE, 22);
        topBack.setPadding(Ui.dp(this, 9), Ui.dp(this, 9), Ui.dp(this, 9), Ui.dp(this, 9));
        topBack.setBackground(Ui.ripple(0x00000000, 50, this));
        topBack.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onBackPressed(); }
        });
        topBar.addView(topBack, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        topTitle = Ui.text(this, titleExtra, 14, Ui.TEXT, true);
        topTitle.setSingleLine(true);
        topTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(this, 4);
        topBar.addView(topTitle, tlp);
        topBlocked = Ui.text(this, "", 11, Ui.ACCENT, true);
        topBlocked.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
        topBlocked.setBackground(Ui.round(0x88000000, 10, this));
        topBlocked.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.rightMargin = Ui.dp(this, 4);
        topBar.addView(topBlocked, blp);
        topFullscreen = Ui.icon(this, R.drawable.ic_fullscreen, Ui.TEXT, 20);
        topFullscreen.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        topFullscreen.setBackground(Ui.ripple(0x00000000, 50, this));
        topFullscreen.setVisibility(View.GONE);
        topFullscreen.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleFullscreen(); }
        });
        topBar.addView(topFullscreen, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
        stage.addView(topBar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46), Gravity.TOP));

        // Floating exit-fullscreen button for web player (webHeader is hidden in fillMode).
        webFsFloat = Ui.icon(this, R.drawable.ic_fullscreen_exit, Ui.TEXT, 20);
        webFsFloat.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        webFsFloat.setBackground(Ui.round(0x88000000, 18, this));
        webFsFloat.setVisibility(View.GONE);
        webFsFloat.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleFullscreen(); }
        });
        FrameLayout.LayoutParams wff = new FrameLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40), Gravity.TOP | Gravity.END);
        wff.topMargin = Ui.dp(this, 8);
        wff.rightMargin = Ui.dp(this, 8);
        stage.addView(webFsFloat, wff);

        webFsAdjustFloat = Ui.text(this, "⇕", 16, Ui.TEXT, true);
        webFsAdjustFloat.setGravity(Gravity.CENTER);
        webFsAdjustFloat.setBackground(Ui.round(0x88000000, 18, this));
        webFsAdjustFloat.setVisibility(View.GONE);
        webFsAdjustFloat.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleWebAdjustMode(); }
        });
        FrameLayout.LayoutParams waf = new FrameLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40), Gravity.TOP | Gravity.END);
        waf.topMargin = Ui.dp(this, 8);
        waf.rightMargin = Ui.dp(this, 56);
        stage.addView(webFsAdjustFloat, waf);
    }

    private void buildNativeControls() {
        nativeControls = Ui.linear(this, LinearLayout.VERTICAL);
        nativeControls.setBackground(Ui.gradient(0x00000000, 0xE6000000, 0, this));
        nativeControls.setPadding(Ui.dp(this, 4), Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 2));
        nativeControls.setVisibility(View.GONE);

        seekBar = new SeekBar(this);
        seekBar.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        seekBar.setThumbTintList(ColorStateList.valueOf(Ui.ACCENT));
        seekBar.setProgressBackgroundTintList(ColorStateList.valueOf(0x66FFFFFF));
        seekBar.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) {
                    pendingSeek = progress;
                    timeText.setText(Ui.formatTime(progress) + " / " + Ui.formatTime(dur));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {
                userSeeking = true;
                h.removeCallbacks(hideControls);
            }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                if (prepared && video != null) {
                    try { video.seekTo(pendingSeek); } catch (Throwable ignored) {}
                }
                showControlsTemporarily();
            }
        });
        nativeControls.addView(seekBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout row = Ui.linear(this, LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 2), 0, Ui.dp(this, 4), 0);
        bottomPlay = controlIcon(R.drawable.ic_play, 22, 36, new View.OnClickListener() {
            @Override public void onClick(View v) { togglePlay(); }
        });
        row.addView(bottomPlay, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
        prevBtn = controlIcon(R.drawable.ic_prev, 20, 32, new View.OnClickListener() {
            @Override public void onClick(View v) { if (canPrev()) { savePositionNow(); switchEpisode(epIdx - 1); } }
        });
        row.addView(prevBtn, new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)));
        nextBtn = controlIcon(R.drawable.ic_next, 20, 32, new View.OnClickListener() {
            @Override public void onClick(View v) { if (canNext()) { savePositionNow(); switchEpisode(epIdx + 1); } }
        });
        row.addView(nextBtn, new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)));

        TextView rewBtn = Ui.text(this, "−10", 11, Ui.TEXT, true);
        rewBtn.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
        rewBtn.setBackground(Ui.ripple(Ui.SURFACE2, 10, this));
        rewBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { seekBy(-10000); }
        });
        row.addView(rewBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView fwdBtn = Ui.text(this, "+10", 11, Ui.TEXT, true);
        fwdBtn.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
        fwdBtn.setBackground(Ui.ripple(Ui.SURFACE2, 10, this));
        fwdBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { seekBy(10000); }
        });
        row.addView(fwdBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        timeText = Ui.text(this, "00:00 / 00:00", 10, Ui.TEXT, false);
        timeText.setSingleLine(true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(this, 4);
        row.addView(timeText, tlp);

        playbackSpeed = 1.0f; // force default: setPlaybackParams causes black video on some devices
        speedBtn = Ui.text(this, formatSpeed(playbackSpeed), 11, Ui.ACCENT, true);
        speedBtn.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
        speedBtn.setBackground(Ui.ripple(Ui.SURFACE2, 10, this));
        speedBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSpeedDialog(); }
        });
        row.addView(speedBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        timerBtn = Ui.text(this, "⏱", 12, Ui.TEXT, true);
        timerBtn.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
        timerBtn.setBackground(Ui.ripple(Ui.SURFACE2, 10, this));
        timerBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSleepTimerDialog(); }
        });
        row.addView(timerBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        qualityBtn = Ui.text(this, "Авто", 11, Ui.ACCENT, true);
        qualityBtn.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
        qualityBtn.setBackground(Ui.ripple(Ui.SURFACE2, 10, this));
        qualityBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showQualityDialog(); }
        });
        row.addView(qualityBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        listBtn = controlIcon(R.drawable.ic_sort, 20, 32, new View.OnClickListener() {
            @Override public void onClick(View v) { showEpisodesDialog(); }
        });
        row.addView(listBtn, new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)));
        pipBtn = Ui.text(this, "PiP", 11, Ui.TEXT, true);
        pipBtn.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
        pipBtn.setBackground(Ui.ripple(Ui.SURFACE2, 10, this));
        pipBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { enterPipMode(); }
        });
        row.addView(pipBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bottomFs = controlIcon(R.drawable.ic_fullscreen, 20, 32, new View.OnClickListener() {
            @Override public void onClick(View v) { toggleFullscreen(); }
        });
        row.addView(bottomFs, new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)));
        nativeControls.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        stage.addView(nativeControls, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        // center box (spinner + big play/pause)
        centerBox = new FrameLayout(this);
        centerBox.setVisibility(View.GONE);
        centerSpin = new ProgressBar(this);
        centerSpin.setIndeterminateTintList(ColorStateList.valueOf(Ui.ACCENT));
        centerBox.addView(centerSpin, new FrameLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42), Gravity.CENTER));
        centerPlay = new ImageView(this);
        centerPlay.setImageResource(R.drawable.ic_play);
        centerPlay.setColorFilter(Color.WHITE);
        centerPlay.setBackground(Ui.roundStroke(0x99000000, 0x55FFFFFF, 1.2f, 50, this));
        centerPlay.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16));
        centerPlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { togglePlay(); }
        });
        centerBox.addView(centerPlay, new FrameLayout.LayoutParams(Ui.dp(this, 60), Ui.dp(this, 60), Gravity.CENTER));
        stage.addView(centerBox, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        nextOverlay = Ui.text(this, "", 14, Ui.TEXT, true);
        nextOverlay.setBackground(Ui.roundStroke(0xDD1A1524, Ui.DIVIDER, 1, 14, this));
        nextOverlay.setPadding(Ui.dp(this,16), Ui.dp(this,12), Ui.dp(this,16), Ui.dp(this,12));
        nextOverlay.setVisibility(View.GONE);
        nextOverlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cancelNextCountdown(); }
        });
        FrameLayout.LayoutParams nolp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        nolp.bottomMargin = Ui.dp(this, 90);
        stage.addView(nextOverlay, nolp);
    }

    private ImageView controlIcon(int res, int sizeDp, int boxDp, View.OnClickListener click) {
        ImageView iv = Ui.icon(this, res, Ui.TEXT, sizeDp);
        int pad = (boxDp - sizeDp) / 2;
        iv.setPadding(Ui.dp(this, pad), Ui.dp(this, pad), Ui.dp(this, pad), Ui.dp(this, pad));
        iv.setBackground(Ui.ripple(0x00000000, 50, this));
        iv.setOnClickListener(click);
        return iv;
    }

    // ------------------------------------------------------------- layout & insets

    private void applyInsetsToRoot() {
        if (root == null) return;
        if (fillMode) {
            root.setPadding(0, 0, 0, 0);
            return;
        }
        if (Build.VERSION.SDK_INT >= 30) {
            root.setPadding(0, insetTop, 0, insetBottom);
        }
    }

    private void applyLayout() {
        if (root == null || stage == null) return;
        int w = root.getWidth() > 0 ? root.getWidth() : Ui.screenW(this);
        int hgt = root.getHeight() > 0 ? root.getHeight() : Ui.screenH(this);
        boolean land = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        fillMode = fullscreen || land;
        int stageH;
        FrameLayout.LayoutParams slp = (FrameLayout.LayoutParams) stage.getLayoutParams();
        if (fillMode) {
            slp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            stageH = hgt;
        } else {
            stageH = w * 9 / 16;
            int maxH = (int) (hgt * 0.55f);
            if (stageH > maxH) stageH = maxH;
            if (stageH < Ui.dp(this, 190)) stageH = Math.min(Ui.dp(this, 190), hgt / 2);
            slp.height = stageH;
        }
        slp.topMargin = 0;
        slp.bottomMargin = 0;
        slp.gravity = Gravity.TOP;
        stage.setLayoutParams(slp);
        FrameLayout.LayoutParams ilp = (FrameLayout.LayoutParams) infoScroll.getLayoutParams();
        ilp.topMargin = fillMode ? 0 : stageH;
        ilp.height = ViewGroup.LayoutParams.MATCH_PARENT;
        infoScroll.setLayoutParams(ilp);
        infoScroll.setVisibility(fillMode ? View.GONE : View.VISIBLE);
        // Native: overlay top bar on the video. Web: the whole stage is the site's player.
        // For "Наш плеер" (main) we use custom fullscreen/adjust; for other players keep old layout.
        boolean mainAnimakima = webMode && !isAltMode() && "main".equals(playerKey);
        if (topBar != null) topBar.setVisibility(mainAnimakima ? View.GONE : (fillMode || !webMode ? View.VISIBLE : View.GONE));
        if (webHeader != null) webHeader.setVisibility(webMode && !fillMode ? View.VISIBLE : View.GONE);
        if (webFs != null) webFs.setImageResource(fillMode ? R.drawable.ic_fullscreen_exit : R.drawable.ic_fullscreen);
        if (webFsFloat != null) webFsFloat.setVisibility(mainAnimakima && fillMode ? View.VISIBLE : View.GONE);
        if (webFsAdjustFloat != null) webFsAdjustFloat.setVisibility(mainAnimakima && fillMode ? View.VISIBLE : View.GONE);
        if (webHeaderAdjustBtn != null) webHeaderAdjustBtn.setVisibility(mainAnimakima ? View.VISIBLE : View.GONE);
        applyInsetsToRoot();
        int want = fillMode ? 1 : 0;
        if (want != barsHiddenState) {
            barsHiddenState = want;
            setSystemBarsHidden(fillMode);
        }
        int fsIcon = fillMode ? R.drawable.ic_fullscreen_exit : R.drawable.ic_fullscreen;
        if (bottomFs != null) bottomFs.setImageResource(fsIcon);
        if (topFullscreen != null) topFullscreen.setImageResource(fsIcon);
    }

    private void setSystemBarsHidden(boolean hidden) {
        barsHidden = hidden;
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    if (hidden) {
                        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                        c.hide(WindowInsets.Type.systemBars());
                    } else {
                        c.show(WindowInsets.Type.systemBars());
                    }
                }
            } else {
                View d = getWindow().getDecorView();
                if (hidden) {
                    d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
                } else {
                    d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
                }
            }
        } catch (Throwable ignored) {}
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyLayout();
    }

    // ------------------------------------------------------------- title

    private void loadTitle(final boolean force) {
        if (titleExtra.isEmpty()) infoTitle.setText("Загрузка…");
        infoButtons.setVisibility(View.GONE);
        infoSub.setText("");
        infoNote.setText("Подготовка плеера…");
        setLoading(true);
        hideError();
        final int seq = ++playerViewSeq;
        Repo.title(url, force, new Repo.Cb<Models.TitleInfo>() {
            @Override public void ok(Models.TitleInfo value, boolean stale) {
                if (destroyed || seq != playerViewSeq) return;
                info = value;
                onTitleReady();
            }

            @Override public void fail(final String message) {
                if (destroyed || seq != playerViewSeq) return;
                setLoading(false);
                showError(message + ". Не удалось загрузить данные тайтла.", "Повторить", new Runnable() {
                    @Override public void run() { loadTitle(true); }
                }, "Назад", new Runnable() {
                    @Override public void run() { finish(); }
                });
            }
        });
    }

    private void onTitleReady() {
        if (info == null) return;
        infoTitle.setText(info.title);
        if (epIdx < 0 && !sid.isEmpty()) epIdx = info.episodeIndexBySid(sid);
        if (epIdx < 0 && sid.isEmpty() && !info.episodeList.isEmpty()) {
            // opened without a specific episode: start from the first one
            epIdx = 0;
            sid = info.episodeList.get(0).sid;
            epLabel = info.episodeList.get(0).label;
        }
        if (epIdx >= 0 && epIdx < info.episodeList.size() && epLabel.isEmpty()) {
            epLabel = info.episodeList.get(epIdx).label;
        }
        if (epLabel.isEmpty() && epIdx >= 0 && epIdx < info.episodeList.size()) {
            epLabel = info.episodeList.get(epIdx).label;
        }
        updateTopTitle();
        autoMarkedWatched = false;
        Store.recordWatch(info, sid, epLabel, epIdx);
        infoButtons.setVisibility(View.VISIBLE);
        updateDownloadButton();
        playerKey = resolvePlayer(requestedPlayer);
        if (playerKey.isEmpty()) {
            boolean hasNotice = info.notice != null && !info.notice.isEmpty();
            String msg = hasNotice
                    ? info.notice + "\n\nТак указано на странице сайта."
                    : "Для этого тайтла нет доступных плееров.";
            if (info.noticeUrl != null && !info.noticeUrl.isEmpty()) {
                final String extUrl = info.noticeUrl;
                String site = info.noticeSite == null ? "" : info.noticeSite;
                showError(msg, site.isEmpty() ? "Открыть ссылку" : "Открыть на " + site, new Runnable() {
                    @Override public void run() {
                        if (!Ui.openUrl(PlayerActivity.this, extUrl)) Ui.toast(PlayerActivity.this, "Не удалось открыть ссылку");
                    }
                }, "Назад", new Runnable() {
                    @Override public void run() { finish(); }
                });
            } else {
                showError(msg, null, null, "Назад", new Runnable() {
                    @Override public void run() { finish(); }
                });
            }
            return;
        }
        startCurrentPlayer();
    }

    private void updateTopTitle() {
        String t = info != null && info.title != null && !info.title.isEmpty() ? info.title : titleExtra;
        if (!epLabel.isEmpty()) t = t + " · " + epLabel;
        topTitle.setText(t);
    }

    private String resolvePlayer(String want) {
        if (info == null || info.players.isEmpty()) return "";
        if (want != null && !want.isEmpty() && !want.equals("auto")) {
            for (Models.Player p : info.players) if (p.key.equals(want)) return want;
        }
        String pref = Store.playerPref();
        if (pref != null && !pref.equals("auto")) {
            for (Models.Player p : info.players) if (p.key.equals(pref)) return pref;
        }
        for (Models.Player p : info.players) if (p.key.equals("main")) return "main";
        return info.players.get(0).key;
    }

    private String firstWebPlayer() {
        if (info == null) return null;
        for (Models.Player p : info.players) if (!"main".equals(p.key)) return p.key;
        return null;
    }

    private String playerLabel(String key) {
        if (info != null) {
            for (Models.Player p : info.players) {
                if (p.key.equals(key)) {
                    if ("main".equals(key)) return "Наш плеер (без рекламы)";
                    if (p.name != null && !p.name.isEmpty()) return p.name;
                }
            }
        }
        if ("main".equals(key)) return "Наш плеер (без рекламы)";
        if ("cdnvh".equals(key)) return "Плеер CDN";
        if ("kodik".equals(key)) return "Плеер Kodik";
        if ("alloha".equals(key)) return "Плеер Alloha";
        return key;
    }

    private boolean isWebKey(String key) {
        return !"main".equals(key);
    }

    private void startCurrentPlayer() {
        if (playerKey.isEmpty()) return;
        hideError();
        // All animakima web players (main/cdnvh/kodik/alloha) open the site's player
        // in a WebView (the site does not serve the "main" view as a plain HLS for MediaPlayer).
        startWeb();
    }

    // ------------------------------------------------------------- native player

    private boolean isPlaceholderIntro(List<Models.Quality> q) {
        if (q == null || q.isEmpty()) return true;
        String u = q.get(0).url;
        return u != null && u.contains("intro.mp4");
    }

    private void startNative() {
        webMode = false;
        playerViewSeq++;
        removeWeb();
        topBlocked.setVisibility(View.GONE);
        topFullscreen.setVisibility(View.GONE);
        centerBox.setVisibility(View.GONE);
        nativeControls.setVisibility(View.GONE);
        prepared = false;
        buffering = false;
        applyLayout();
        updateInfo("main");
        setLoading(true);
        final int seq = playerViewSeq;
        Repo.playerView(info.aid, "main", sid, url, new Repo.Cb<Models.PlayerView>() {
            @Override public void ok(Models.PlayerView pv, boolean stale) {
                if (destroyed || seq != playerViewSeq || webMode) return;
                if (pv.success && !isPlaceholderIntro(pv.qualities)) {
                    qualities.clear();
                    qualities.addAll(pv.qualities);
                    String pref = Store.quality();
                    qualityIdx = Repo.pickQuality(qualities, pref);
                    if (qualityIdx < 0 || qualityIdx >= qualities.size()) qualityIdx = 0;
                    pendingStartMs = resumePosition();
                    playNativeCurrent();
                } else {
                    String webKey = firstWebPlayer();
                    if (webKey != null) {
                        Ui.toast(PlayerActivity.this, "Наш плеер недоступен для этого видео — открываем веб-плеер");
                        playerKey = webKey;
                        startWeb();
                    } else {
                        setLoading(false);
                        showError("Наш плеер недоступен для этого видео, а других источников нет.", "Повторить", new Runnable() {
                            @Override public void run() { startNative(); }
                        }, "Назад", new Runnable() {
                            @Override public void run() { finish(); }
                        });
                    }
                }
            }

            @Override public void fail(final String message) {
                if (destroyed || seq != playerViewSeq || webMode) return;
                setLoading(false);
                final String webKey = firstWebPlayer();
                showError(message + ". Не удалось получить видеопоток.", "Повторить", new Runnable() {
                    @Override public void run() { startNative(); }
                }, webKey != null ? "Открыть веб-плеер" : "Назад", webKey != null ? new Runnable() {
                    @Override public void run() { playerKey = webKey; startWeb(); }
                } : new Runnable() {
                    @Override public void run() { finish(); }
                });
            }
        });
    }

    private long resumePosition() {
        Models.HistoryEntry hist = Store.findHistory(url);
        if (hist != null && sid.equals(hist.sid) && hist.posMs > 5000 && (hist.durMs <= 0 || hist.posMs < hist.durMs - 12000)) {
            return hist.posMs;
        }
        return 0;
    }

    private void ensureVideo() {
        if (video != null) return;
        video = new VideoView(this);
        // Do NOT set background on VideoView (SurfaceView): it can cover the video frame.
        video.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleVideoControls(); }
        });
        FrameLayout.LayoutParams vlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        vlp.gravity = Gravity.CENTER;
        stage.addView(video, 0, vlp);
    }

    /** Play a file that was downloaded into the app's private storage. No network required. */
    private void playLocalFile() {
        if (infoButtons != null) infoButtons.setVisibility(View.GONE);
        if (localPath == null || localPath.isEmpty()) {
            showError("Файл не найден", null, null, "Назад", new Runnable() {
                @Override public void run() { finish(); }
            });
            return;
        }
        if (infoTitle != null && titleExtra.isEmpty()) {
            infoTitle.setText(localPath);
        }
        ensureVideo();
        video.setVideoURI(Uri.parse("file://" + localPath));
        video.setOnPreparedListener(new android.media.MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(android.media.MediaPlayer mp) {
                if (destroyed || webMode) return;
                if (prepareTimeout != null) { h.removeCallbacks(prepareTimeout); prepareTimeout = null; }
                mediaPlayer = mp;
                prepared = true;
                buffering = false;
                dur = video.getDuration();
                if (dur < 0) dur = 0;
                if (dur > 0) seekBar.setMax(dur);
                try { video.start(); } catch (Throwable ignored) {}
                if (Math.abs(playbackSpeed - 1.0f) >= 0.01f) applyPlaybackSpeed();
                hideError();
                setLoading(false);
                controlsVisible = true;
                updateControls();
                scheduleHideControls();
                h.removeCallbacks(pollRunnable);
                h.post(pollRunnable);
            }
        });
        video.setOnCompletionListener(new android.media.MediaPlayer.OnCompletionListener() {
            @Override public void onCompletion(android.media.MediaPlayer mp) {
                if (destroyed || webMode) return;
                if (sleepAtEpisodeEnd) {
                    sleepAtEpisodeEnd = false; updateTimerBtn();
                    try { if (video != null) video.pause(); } catch (Throwable ignored) {}
                    controlsVisible = true; updateControls();
                    Ui.toast(PlayerActivity.this, "Таймер сна: серия завершена");
                    return;
                }
                hideControls.run();
            }
        });
        try { video.start(); } catch (Throwable ignored) {}
    }

    private void playNativeCurrent() {
        if (qualities.isEmpty()) return;
        hideError();
        if (prepareTimeout != null) { h.removeCallbacks(prepareTimeout); prepareTimeout = null; }
        webMode = false;
        ensureVideo();
        video.setVisibility(View.VISIBLE);
        prepared = false;
        buffering = false;
        controlsVisible = true;
        lastPlaying = false;
        nativeControls.setVisibility(View.VISIBLE);
        topBlocked.setVisibility(View.GONE);
        topFullscreen.setVisibility(View.GONE);
        centerBox.setVisibility(View.VISIBLE);
        updateCenter();
        setLoading(true);

        final Models.Quality q = qualities.get(qualityIdx);
        qualityBtn.setText(q.label);
        updateInfo("main");
        final long startMs = pendingStartMs;
        pendingStartMs = 0;

        video.setOnPreparedListener(new android.media.MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(android.media.MediaPlayer mp) {
                if (destroyed || webMode) return;
                mediaPlayer = mp;
                prepared = true;
                buffering = false;
                dur = video.getDuration();
                if (dur < 0) dur = 0;
                if (dur > 0) seekBar.setMax(dur);
                if (startMs > 1000 && (dur <= 0 || startMs < dur - 5000)) {
                    try { video.seekTo((int) startMs); } catch (Throwable ignored) {}
                }
                try { video.start(); } catch (Throwable ignored) {}
                if (Math.abs(playbackSpeed - 1.0f) >= 0.01f) applyPlaybackSpeed();
                setLoading(false);
                controlsVisible = true;
                lastPosSave = 0;
                updateControls();
                scheduleHideControls();
                h.removeCallbacks(pollRunnable);
                h.post(pollRunnable);
            }
        });
        video.setOnCompletionListener(new android.media.MediaPlayer.OnCompletionListener() {
            @Override public void onCompletion(android.media.MediaPlayer mp) {
                if (destroyed || webMode) return;
                h.removeCallbacks(hideControls);
                // mark completed
                try {
                    Models.Anime a = info != null ? info : new Models.Anime();
                    if (a.url == null || a.url.isEmpty()) { a.url = url; a.title = titleExtra; }
                    Store.markEpisodeWatched(a, sid, epIdx, true);
                } catch (Throwable ignored) {}
                if (sleepAtEpisodeEnd) {
                    sleepAtEpisodeEnd = false; updateTimerBtn();
                    controlsVisible = true; lastPlaying = false; updateControls();
                    Ui.toast(PlayerActivity.this, "Таймер сна: серия завершена");
                    return;
                }
                if (Store.autoplayNext() && canNext()) {
                    startNextCountdown();
                } else {
                    controlsVisible = true;
                    lastPlaying = false;
                    updateControls();
                }
            }
        });
        video.setOnErrorListener(new android.media.MediaPlayer.OnErrorListener() {
            @Override public boolean onError(android.media.MediaPlayer mp, int what, int extra) {
                if (destroyed || webMode) return true;
                if (prepareTimeout != null) { h.removeCallbacks(prepareTimeout); prepareTimeout = null; }
                prepared = false;
                buffering = false;
                setLoading(false);
                // try to remember where we were, if possible
                int pos = 0;
                try { pos = video.getCurrentPosition(); } catch (Throwable ignored) {}
                pendingStartMs = pos > 1000 ? pos : 0;
                final String webKey = firstWebPlayer();
                showError("Не удалось воспроизвести поток. Возможно, он временно недоступен или заблокирован сетью.", "Повторить", new Runnable() {
                    @Override public void run() { playNativeCurrent(); }
                }, webKey != null ? "Открыть веб-плеер" : "Назад", webKey != null ? new Runnable() {
                    @Override public void run() { playerKey = webKey; startWeb(); }
                } : new Runnable() {
                    @Override public void run() { finish(); }
                });
                return true;
            }
        });
        video.setOnInfoListener(new android.media.MediaPlayer.OnInfoListener() {
            @Override public boolean onInfo(android.media.MediaPlayer mp, int what, int extra) {
                if (destroyed || webMode) return false;
                if (what == android.media.MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                    buffering = true;
                    updateCenter();
                } else if (what == android.media.MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                    buffering = false;
                    updateCenter();
                }
                return false;
            }
        });

        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", Http.UA);
        headers.put("Referer", Http.BASE + url);
        headers.put("Accept", "*/*");
        String playUrl = q.url;
        try {
            if (localProxy == null) localProxy = new LocalProxy();
            localProxy.start(Http.BASE + url);
            String px = localProxy.proxify(q.url);
            if (px != null && !px.isEmpty()) playUrl = px;
        } catch (Throwable ignored) {
            playUrl = q.url;
        }
        try {
            video.setVideoURI(Uri.parse(playUrl), headers);
            video.requestFocus();
            prepareTimeout = new Runnable() {
                @Override public void run() {
                    if (destroyed || webMode || prepared) return;
                    buffering = false;
                    setLoading(false);
                    try { video.stopPlayback(); } catch (Throwable ignored) {}
                    final String webKey = firstWebPlayer();
                    showError("Поток долго не отвечает. Возможно, источник временно недоступен.", "Повторить", new Runnable() {
                        @Override public void run() { playNativeCurrent(); }
                    }, webKey != null ? "Открыть веб-плеер" : "Назад", webKey != null ? new Runnable() {
                        @Override public void run() { playerKey = webKey; startWeb(); }
                    } : new Runnable() {
                        @Override public void run() { finish(); }
                    });
                }
            };
            h.postDelayed(prepareTimeout, 15000);
        } catch (Throwable t) {
            prepared = false;
            setLoading(false);
            showError("Не удалось запустить воспроизведение: " + t.getMessage(), "Повторить", new Runnable() {
                @Override public void run() { playNativeCurrent(); }
            }, "Назад", new Runnable() {
                @Override public void run() { finish(); }
            });
        }
    }

    private void updateDownloadButton() {
        if (downloadBtn == null) return;
        boolean alt = isAltMode();
        boolean canNative = !isLocalMode() && !alt && info != null && !info.episodeList.isEmpty();
        boolean canAlt = !isLocalMode() && alt && webUrl != null && !webUrl.trim().isEmpty();
        boolean can = canNative || canAlt;
        downloadBtn.setVisibility(can ? View.VISIBLE : View.GONE);
        // In alt web mode (no loaded title info) episode/player switching buttons don't work.
        if (infoRowA != null) infoRowA.setVisibility(alt ? View.GONE : View.VISIBLE);
        if (infoRowB != null) infoRowB.setVisibility((can || !alt) ? View.VISIBLE : View.GONE);
        if (infoButtons != null) infoButtons.setVisibility((alt ? can : true) ? View.VISIBLE : (info != null ? View.VISIBLE : View.GONE));
    }

    private boolean rowVisible(View v) {
        return v != null && v.getVisibility() == View.VISIBLE;
    }

    private boolean isLocalMode() {
        return getIntent() != null && getIntent().getBooleanExtra(EX_LOCAL, false);
    }

    private boolean isAltMode() {
        return (webUrl != null && !webUrl.isEmpty()) || Source.isAlt(source);
    }

    private void downloadCurrentEpisode() {
        if (isLocalMode()) { Ui.toast(this, "Локальный файл уже скачан"); return; }
        if (isAltMode()) {
            downloadCurrentAltEpisode();
            return;
        }
        if (info == null) { Ui.toast(this, "Данные тайтла ещё не загружены"); return; }
        final int i = (epIdx >= 0 && epIdx < info.episodeList.size()) ? epIdx : 0;
        final String epSid = (!info.episodeList.isEmpty() && i < info.episodeList.size()) ? info.episodeList.get(i).sid : sid;
        final String label = (!info.episodeList.isEmpty() && i < info.episodeList.size()) ? info.episodeList.get(i).label : (epLabel == null || epLabel.isEmpty() ? "Серия" : epLabel);
        if (epSid == null || epSid.isEmpty()) { Ui.toast(this, "Нет данных серии для скачивания"); return; }
        if (DownloadQueue.fileDone(this, info.url, info.title, i + 1)) { Ui.toast(this, "Серия уже загружена"); return; }
        final Activity act = this;
        Ui.toast(this, "Получаем ссылку…");
        DownloadUtil.linkFor(epSid, new Repo.Cb<String>() {
            @Override public void ok(String dlUrl, boolean stale) {
                if (destroyed) return;
                if (DownloadQueue.fileDone(act, info.url, info.title, i + 1)) { Ui.toast(act, "Серия уже загружена"); return; }
                Models.Episode ep = new Models.Episode(epSid, label);
                DownloadQueue.get(act).enqueue(info, ep, dlUrl);
                Ui.toast(act, "Добавлено в загрузки: " + label);
            }
            @Override public void fail(String msg) {
                if (destroyed) return;
                Ui.toast(act, "Не удалось скачать: " + msg);
            }
        });
    }

    private void downloadCurrentAltEpisode() {
        final String embed = webUrl == null ? "" : webUrl.trim();
        if (embed.isEmpty()) { Ui.toast(this, "Нет ссылки плеера для скачивания"); return; }
        final Activity act = this;
        final String titleKey = (url != null && !url.isEmpty()) ? url : embed;
        final String titleName = (getIntent() != null && getIntent().getStringExtra(EX_TITLE) != null && !getIntent().getStringExtra(EX_TITLE).isEmpty())
                ? getIntent().getStringExtra(EX_TITLE) : "Аниме";
        final int fileIdx = epIdx >= 0 ? (epIdx + 1) : 1;
        final String label = (epLabel != null && !epLabel.isEmpty()) ? epLabel : ("Серия " + fileIdx);
        if (DownloadQueue.fileDone(this, titleKey, titleName, fileIdx)) { Ui.toast(this, "Серия уже загружена"); return; }
        Ui.toast(this, "Ищем прямую ссылку для скачивания…");
        DownloadUtil.resolveDirectMediaUrl(titleKey, embed, new Repo.Cb<String>() {
            @Override public void ok(String directUrl, boolean stale) {
                if (destroyed) return;
                if (directUrl == null || directUrl.isEmpty()) {
                    Ui.toast(act, "Прямая ссылка не найдена. Попробуйте другой плеер/перевод.");
                    return;
                }
                if (directUrl.toLowerCase(java.util.Locale.US).contains(".m3u8")) {
                    Ui.toast(act, "Найдена HLS (m3u8) ссылка: будет сохранён плейлист/поток может быть неполным.");
                }
                if (DownloadQueue.fileDone(act, titleKey, titleName, fileIdx)) { Ui.toast(act, "Серия уже загружена"); return; }
                Models.TitleInfo t = new Models.TitleInfo();
                t.url = titleKey;
                t.title = titleName;
                t.source = source == null ? "" : source;
                Models.Episode ep = new Models.Episode((sid != null && !sid.isEmpty()) ? sid : ("alt_" + fileIdx), label);
                // ensure episodeList has target index for DownloadQueue.epIndexOf
                while (t.episodeList.size() < fileIdx) {
                    int n = t.episodeList.size();
                    if (n == fileIdx - 1) t.episodeList.add(ep);
                    else t.episodeList.add(new Models.Episode("alt_" + (n + 1), "Серия " + (n + 1)));
                }
                DownloadQueue.get(act).enqueue(t, ep, directUrl);
                Ui.toast(act, "Добавлено в загрузки: " + label);
            }
            @Override public void fail(String message) {
                if (destroyed) return;
                Ui.toast(act, message == null || message.isEmpty() ? "Не удалось извлечь прямую ссылку" : message);
            }
        });
    }

    private void updateInfo(String key) {
        String ep = epLabel.isEmpty() ? "Видео" : epLabel;
        infoSub.setText(ep + " · " + playerLabel(key));
        if ("main".equals(key)) {
            if (webMode) {
                infoNote.setText("«Наш плеер» — веб-плеер сайта в изолированном WebView. Реклама и всплывающие окна блокируются по возможности. "
                        + "Качество, скорость и автопереход внутри веб-плеера зависят от самого плеера (настройка качества приложения применяется только к прямому HLS-потоку, когда он доступен).");
            } else if (qualities.isEmpty()) {
                infoNote.setText("«Наш плеер» получает прямой HLS-поток с сайта и воспроизводит его напрямую — без рекламы и всплывающих окон.");
            } else {
                infoNote.setText("«Наш плеер»: прямой поток без рекламы. Качество: " + qualities.get(Math.min(qualityIdx, qualities.size() - 1)).label
                        + ". Кнопки ниже — список серий, смена плеера и повтор запуска.");
            }
        } else {
            infoNote.setText("Веб-плеер сайта в изолированном WebView. Реклама блокируется на сетевом уровне: ad-запросы перехватываются и не уходят в сеть, а переходы на рекламные сайты и всплывающие окна пресекаются. "
                    + "Качество/скорость управляются самим веб-плеером.");
        }
    }

    private boolean canPrev() {
        return info != null && epIdx > 0 && epIdx < info.episodeList.size();
    }

    private boolean canNext() {
        return info != null && epIdx >= 0 && epIdx + 1 < info.episodeList.size();
    }

    private void switchEpisode(int idx) {
        cancelNextCountdown();
        if (info == null || idx < 0 || idx >= info.episodeList.size()) return;
        savePositionNow();
        Models.Episode ep = info.episodeList.get(idx);
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra(EX_URL, url);
        i.putExtra(EX_SID, ep.sid);
        i.putExtra(EX_IDX, idx);
        i.putExtra(EX_LABEL, ep.label);
        i.putExtra(EX_PLAYER, playerKey);
        i.putExtra(EX_TITLE, info.title);
        startActivity(i);
        overridePendingTransition(0, 0);
        finish();
    }

    // ------------------------------------------------------------- native controls

    private void toggleVideoControls() {
        if (webMode || !prepared) return;
        boolean playing = video != null && video.isPlaying();
        if (controlsVisible && playing) {
            controlsVisible = false;
            h.removeCallbacks(hideControls);
            updateControls();
        } else {
            showControlsTemporarily();
        }
    }

    private void togglePlay() {
        if (webMode || !prepared || video == null) return;
        try {
            if (video.isPlaying()) {
                video.pause();
                controlsVisible = true;
                h.removeCallbacks(hideControls);
                updateControls();
            } else {
                if (dur > 0 && video.getCurrentPosition() >= dur - 800) video.seekTo(0);
                video.start();
                if (Math.abs(playbackSpeed - 1.0f) >= 0.01f) applyPlaybackSpeed();
                controlsVisible = true;
                showControlsTemporarily();
            }
        } catch (Throwable ignored) {}
        h.postDelayed(new Runnable() {
            @Override public void run() { syncPlayState(); }
        }, 140);
    }

    private void syncPlayState() {
        if (destroyed || webMode || video == null || !prepared) return;
        boolean playing = video.isPlaying();
        lastPlaying = playing;
        updateCenter();
        if (playing) scheduleHideControls(); else h.removeCallbacks(hideControls);
    }

    private void updateControls() {
        if (webMode) return;
        nativeControls.setVisibility(controlsVisible ? View.VISIBLE : View.GONE);
        if (prevBtn != null) prevBtn.setAlpha(canPrev() ? 1f : 0.3f);
        if (nextBtn != null) nextBtn.setAlpha(canNext() ? 1f : 0.3f);
        updateCenter();
    }

    private void updateCenter() {
        if (webMode || centerBox == null) {
            if (centerBox != null) centerBox.setVisibility(View.GONE);
            return;
        }
        centerBox.setVisibility(View.VISIBLE);
        boolean showSpin = !prepared || buffering;
        centerSpin.setVisibility(showSpin ? View.VISIBLE : View.GONE);
        centerPlay.setVisibility(!showSpin && controlsVisible ? View.VISIBLE : View.GONE);
        boolean playing = prepared && video != null && video.isPlaying();
        int icon = playing ? R.drawable.ic_pause : R.drawable.ic_play;
        centerPlay.setImageResource(icon);
        bottomPlay.setImageResource(icon);
    }

    private final Runnable hideControls = new Runnable() {
        @Override public void run() {
            if (webMode || !prepared || video == null || !video.isPlaying() || errorShowing) return;
            controlsVisible = false;
            updateControls();
        }
    };

    private void scheduleHideControls() {
        h.removeCallbacks(hideControls);
        if (!webMode && prepared && video != null && video.isPlaying()) {
            h.postDelayed(hideControls, 4000);
        }
    }

    private void showControlsTemporarily() {
        controlsVisible = true;
        updateControls();
        scheduleHideControls();
    }

    private final Runnable pollRunnable = new Runnable() {
        @Override public void run() {
            if (destroyed || webMode || video == null) return;
            if (prepared) {
                try {
                    int pos = video.getCurrentPosition();
                    int d = video.getDuration();
                    if (d > 0) dur = d;
                    if (dur > 0 && seekBar.getMax() != dur) seekBar.setMax(dur);
                    if (!userSeeking) {
                        seekBar.setProgress(Math.max(0, pos));
                        timeText.setText(Ui.formatTime(pos) + " / " + Ui.formatTime(dur));
                    }
                    boolean playing = video.isPlaying();
                    if (playing != lastPlaying) {
                        lastPlaying = playing;
                        updateCenter();
                        if (playing) scheduleHideControls();
                    }
                    long now = SystemClock.elapsedRealtime();
                    if (now - lastPosSave > 5000) {
                        lastPosSave = now;
                        if (dur > 0) Store.recordPosition(url, pos, dur);
                    }
                    if (!autoMarkedWatched && dur > 0 && pos >= (dur * Store.autoMarkPercent() / 100)) {
                        autoMarkedWatched = true;
                        try {
                            Models.Anime a = info != null ? info : new Models.Anime();
                            if (a.url == null || a.url.isEmpty()) { a.url = url; a.title = titleExtra; }
                            Store.markEpisodeWatched(a, sid, epIdx, true);
                            String st = Store.getWatchStatus(url);
                            if (st == null || st.isEmpty() || Models.WatchStatus.PLANNED.equals(st)) {
                                Store.setWatchStatus(a, Models.WatchStatus.WATCHING);
                            }
                        } catch (Throwable ignored) {}
                    }
                } catch (Throwable ignored) {}
            }
            if (!destroyed) h.postDelayed(this, 500);
        }
    };

    private void savePositionNow() {
        if (webMode) {
            try {
                if (webDurMs > 0 && webPosMs >= 0) {
                    Store.recordPosition(url, (int) Math.min(Integer.MAX_VALUE, webPosMs), (int) Math.min(Integer.MAX_VALUE, webDurMs));
                }
            } catch (Throwable ignored) {}
            return;
        }
        if (video == null || !prepared) return;
        try {
            int pos = video.getCurrentPosition();
            int d = video.getDuration();
            if (d > 0 && pos >= 0) Store.recordPosition(url, pos, d);
        } catch (Throwable ignored) {}
    }

    private void pauseWebPlayback() {
        if (web == null) return;
        try {
            web.evaluateJavascript("(function(){try{var vs=document.querySelectorAll('video');for(var i=0;i<vs.length;i++){try{vs[i].pause();}catch(e){}}var as=document.querySelectorAll('audio');for(var i=0;i<as.length;i++){try{as[i].pause();}catch(e){}}}catch(e){}})();", null);
        } catch (Throwable ignored) {}
    }

    private void startAltWeb() {
        webMode = true;
        // Alt sources (AnimeGo/AnimeFox) never use the manual adjust transform.
        if (!isMainAnimakimaPlayer()) clearWebTransformState();
        prepared = false;
        buffering = false;
        webPosMs = 0; webDurMs = 0; webLastPosSave = 0;
        h.removeCallbacks(pollRunnable);
        h.removeCallbacks(hideControls);
        removeVideo();
        nativeControls.setVisibility(View.GONE);
        centerBox.setVisibility(View.GONE);
        topFullscreen.setVisibility(View.VISIBLE);
        topBlocked.setVisibility(View.VISIBLE);
        topBlocked.setText("Заблокировано: 0");
        if (webBlocked != null) webBlocked.setText("Заблокировано: 0");
        if (infoButtons != null) infoButtons.setVisibility(View.VISIBLE);
        updateDownloadButton();
        if (infoTitle != null && !titleExtra.isEmpty()) infoTitle.setText(titleExtra);
        infoSub.setText((epLabel == null || epLabel.isEmpty() ? "Внешний плеер" : epLabel) + " · " + Source.label(source));
        infoNote.setText("Внешний плеер источника " + Source.label(source) + ". Воспроизведение идёт во встроенном WebView. Реклама и всплывающие окна блокируются по возможности. Если плеер не запускается — выберите другой перевод/плеер на странице тайтла.");
        hideError();
        setLoading(true);
        webReady = false;
        applyLayout();
        // Record watch so alt-source titles appear in "Continue watching" (animakima path records in onTitleReady).
        try {
            if (url != null && !url.isEmpty()) {
                Models.Anime wa = new Models.Anime();
                wa.url = url;
                wa.title = titleExtra;
                wa.source = source;
                String recLabel = (epLabel != null && !epLabel.isEmpty()) ? epLabel : "Просмотр";
                String recSid = (sid != null && !sid.isEmpty()) ? sid : ((epIdx >= 0) ? ("alt:ep:" + epIdx) : "alt:web");
                Store.recordWatch(wa, recSid, recLabel, epIdx);
                // WebView playback can't be tracked for completion; mark opened episode as watched so progress is visible.
                Store.markEpisodeWatched(wa, recSid, epIdx, true);
            }
        } catch (Throwable ignored) {}
        ensureWeb();
        final String load = Source.resolve(Source.baseFor(source), webUrl);
        final String ref = (webReferer != null && !webReferer.isEmpty()) ? webReferer : (url != null && !url.isEmpty() ? url : Source.baseFor(source) + "/");
        try {
            // Kodik (and some other embeds) refuse to work as a top-level page and show
            // "page not found" unless they are inside an iframe. Load a tiny local wrapper
            // with baseUrl=ref so the iframe request carries the source page as Referer.
            String wrapper = buildEmbedWrapper(load);
            web.loadDataWithBaseURL(ref, wrapper, "text/html", "utf-8", null);
        } catch (Throwable t) {
            try {
                java.util.Map<String, String> headers = new java.util.HashMap<String, String>();
                headers.put("Referer", ref);
                web.loadUrl(load, headers);
            } catch (Throwable t2) {
                web.loadUrl(load);
            }
        }
        updateWebHud(webClient == null ? 0 : webClient.blockedCount());
        h.postDelayed(new Runnable() { @Override public void run() {
            if (destroyed || !webMode) return;
            setLoading(false);
        } }, 1800);
    }

    private void ensureWeb() {
        if (web != null) return;
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setLoadsImagesAutomatically(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        // Use exactly the same User-Agent as Http: the site's bot-check cookie is bound to the UA,
        // so a different WebView UA would be challenged again and the player page would never load.
        s.setUserAgentString(Http.UA);
        web.setBackgroundColor(Color.BLACK);
        webClient = new AdBlockWebViewClient(this);
        web.setWebViewClient(webClient);
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest request) {
                try { request.deny(); } catch (Throwable ignored) {}
            }
            @Override public void onShowCustomView(View view, CustomViewCallback callback) {
                showHtmlFullscreen(view, callback);
            }
            @Override public void onShowCustomView(View view, int requestedOrientation, CustomViewCallback callback) {
                showHtmlFullscreen(view, callback);
            }
            @Override public void onHideCustomView() {
                hideHtmlFullscreen();
            }
        });
        web.addJavascriptInterface(new JsBridge(), "Maw");
        // Dedicated container for the WebView: the manual adjust transform is applied
        // to this container (main player only), never to the shared WebView itself,
        // so app UI overlays and other players are unaffected.
        webContainer = new FrameLayout(this);
        webContainer.setBackgroundColor(Color.BLACK);
        webContainer.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        wlp.gravity = Gravity.CENTER;
        stage.addView(webContainer, 0, wlp);
        applyWebTransform();
    }

    // ------------------------------------------------------------- web player

    private void removeWeb() {
        try {
            if (customView != null) {
                try { root.removeView(customView); } catch (Throwable ignored) {}
                customView = null;
            }
            if (customViewCallback != null) {
                try { customViewCallback.onCustomViewHidden(); } catch (Throwable ignored) {}
                customViewCallback = null;
            }
        } catch (Throwable ignored) {}
        if (web != null) {
            try {
                web.stopLoading();
                web.removeJavascriptInterface("Maw");
                web.setWebViewClient(new android.webkit.WebViewClient());
                web.loadUrl("about:blank");
                web.destroy();
            } catch (Throwable ignored) {}
            try {
                if (webContainer != null) stage.removeView(webContainer);
                else stage.removeView(web);
            } catch (Throwable ignored) {}
            web = null;
        }
        webContainer = null;
        webClient = null;
        webReady = false;
        clearWebTransformState();
    }

    private void removeVideo() {
        if (video != null) {
            try { video.stopPlayback(); } catch (Throwable ignored) {}
            try { stage.removeView(video); } catch (Throwable ignored) {}
            video = null;
        }
    }

    private void startWeb() {
        webMode = true;
        // Switching to a non-main player in this instance must not inherit the
        // manual adjust saved for "Наш плеер".
        if (!isMainAnimakimaPlayer()) clearWebTransformState();
        playerViewSeq++;
        prepared = false;
        buffering = false;
        webPosMs = 0; webDurMs = 0; webLastPosSave = 0;
        h.removeCallbacks(pollRunnable);
        h.removeCallbacks(hideControls);
        removeVideo();
        nativeControls.setVisibility(View.GONE);
        centerBox.setVisibility(View.GONE);
        topFullscreen.setVisibility(View.VISIBLE);
        topBlocked.setVisibility(View.VISIBLE);
        topBlocked.setText("Заблокировано: 0");
        if (webBlocked != null) webBlocked.setText("Заблокировано: 0");
        updateInfo(playerKey);
        hideError();
        setLoading(true);
        webReady = false;
        applyLayout();
        updateWebHud(0);

        ensureWeb();
        final String pageUrl = Http.BASE + url;
        web.stopLoading();
        warmUpAndLoad(pageUrl);
    }

    /** Host whose cookies the player WebView needs (the site's own pages). */
    private static final String SITE_HOST = "animakima.ru";

    /**
     * The site sits behind a JavaScript browser check (proof-of-work page). A cold WebView would land on
     * that page and show the site instead of the player, or take 10-15 s to get past it. So the check is
     * solved by the normal HTTP client first (Http.get does it), its cookies are copied into the WebView
     * cookie store, and only then is the player page loaded — the WebView goes straight to the player.
     */
    private void warmUpAndLoad(final String pageUrl) {
        final int seq = playerViewSeq;
        setLoading(true);
        h.postDelayed(new Runnable() { @Override public void run() {
            if (destroyed || !webMode) return;
            setLoading(false);
        } }, 2500);
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    // Pull cookies the WebView may already have, then let Http reuse/solve them.
                    try {
                        String existing = android.webkit.CookieManager.getInstance().getCookie(Http.BASE);
                        if (existing != null && !existing.isEmpty()) Http.importCookieHeader(SITE_HOST, existing);
                    } catch (Throwable ignored) {}
                    try { Http.get(pageUrl); } catch (Throwable ignored) {}
                } finally {
                    h.post(new Runnable() {
                        @Override public void run() {
                            if (destroyed || !webMode || web == null || seq != playerViewSeq) return;
                            pushCookiesToWeb();
                            try { web.loadUrl(pageUrl); } catch (Throwable ignored) {}
                            updateWebHud(webClient == null ? 0 : webClient.blockedCount());
                        }
                    });
                }
            }
        }, "player-warmup").start();
    }

    /** Copy the HTTP client's cookies for the site into the WebView cookie store (same UA => same session). */
    private void pushCookiesToWeb() {
        try {
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            cm.setAcceptCookie(true);
            if (web != null) cm.setAcceptThirdPartyCookies(web, true);
            String header = Http.cookieHeader(SITE_HOST);
            if (header != null && !header.isEmpty()) {
                for (String part : header.split(";")) {
                    String nv = part == null ? "" : part.trim();
                    if (nv.isEmpty() || nv.indexOf('=') <= 0) continue;
                    cm.setCookie(Http.BASE, nv);
                }
            }
            cm.flush();
        } catch (Throwable ignored) {}
    }
    public class JsBridge {
        @JavascriptInterface public void ready() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (destroyed || !webMode) return;
                    webReady = true;
                    setLoading(false);
                }
            });
        }

        @JavascriptInterface public void pos(final long curMs, final long durMs) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (destroyed || !webMode) return;
                    if (curMs >= 0) webPosMs = curMs;
                    if (durMs > 0) webDurMs = durMs;
                    long now = SystemClock.elapsedRealtime();
                    if (now - webLastPosSave > 5000 && webDurMs > 0 && webPosMs >= 0) {
                        webLastPosSave = now;
                        try { Store.recordPosition(url, (int) Math.min(Integer.MAX_VALUE, webPosMs), (int) Math.min(Integer.MAX_VALUE, webDurMs)); } catch (Throwable ignored) {}
                    }
                    if (!autoMarkedWatched && webDurMs > 0 && webPosMs >= (webDurMs * Store.autoMarkPercent() / 100)) {
                        autoMarkedWatched = true;
                        try {
                            Models.Anime a = info != null ? info : new Models.Anime();
                            if (a.url == null || a.url.isEmpty()) { a.url = url; a.title = titleExtra; }
                            Store.markEpisodeWatched(a, sid, epIdx, true);
                            String st = Store.getWatchStatus(url);
                            if (st == null || st.isEmpty() || Models.WatchStatus.PLANNED.equals(st)) {
                                Store.setWatchStatus(a, Models.WatchStatus.WATCHING);
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            });
        }

        @JavascriptInterface public void ended() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (destroyed || !webMode) return;
                    try {
                        Models.Anime a = info != null ? info : new Models.Anime();
                        if (a.url == null || a.url.isEmpty()) { a.url = url; a.title = titleExtra; }
                        Store.markEpisodeWatched(a, sid, epIdx, true);
                    } catch (Throwable ignored) {}
                    if (sleepAtEpisodeEnd) {
                        sleepAtEpisodeEnd = false; updateTimerBtn();
                        pauseWebPlayback();
                        Ui.toast(PlayerActivity.this, "Таймер сна: серия завершена");
                        return;
                    }
                    if (Store.autoplayNext() && canNext() && !isAltMode()) {
                        savePositionNow();
                        switchEpisode(epIdx + 1);
                    }
                }
            });
        }
    }

    private String safeToken(String s) {
        if (s == null) return "";
        return s.replaceAll("[^a-zA-Z0-9_]", "");
    }

    private static String htmlAttr(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("\"", "&quot;").replace("'", "&#39;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Wrap an embed/player URL in a full-screen iframe so players that block top-level
     *  navigation (e.g. Kodik) work inside WebView. */
    private String buildEmbedWrapper(String embedUrl) {
        String src = htmlAttr(embedUrl == null ? "" : embedUrl.trim());
        return "<!DOCTYPE html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no'/>"
                + "<style>html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden;}"
                + "iframe{position:fixed;left:0;top:0;width:100%;height:100%;border:0;background:#000;}</style>"
                + "</head><body>"
                + "<iframe src='" + src + "' allowfullscreen='true' "
                + "allow='autoplay; fullscreen; picture-in-picture; encrypted-media; accelerometer; gyroscope' "
                + "referrerpolicy='origin' frameborder='0'></iframe>"
                + "</body></html>";
    }

    private void injectPlayerScript() {
        if (web == null || !webMode) return;
        // Alt-source embeds are loaded directly (Kodik/aniboom/etc). Do not inject animakima page script.
        if (webUrl != null && !webUrl.isEmpty()) {
            try {
                web.evaluateJavascript("(function(){try{window.open=function(){return null;};}catch(e){};try{if(window.Maw&&window.Maw.ready)window.Maw.ready();}catch(e){}" +
                        "function R(){try{var v=document.querySelector('video');if(v&&window.Maw&&window.Maw.pos){var d=isFinite(v.duration)?Math.floor(v.duration*1000):0;var c=isFinite(v.currentTime)?Math.floor(v.currentTime*1000):0;if(d>0||c>0)window.Maw.pos(c,d);} }catch(e){}} setInterval(R,4000); try{var v0=document.querySelector('video'); if(v0){v0.addEventListener('ended',function(){try{if(window.Maw&&window.Maw.ended)window.Maw.ended();}catch(e){}});} }catch(e){} })();", null);
            } catch (Throwable ignored) {}
            return;
        }
        String player = safeToken(playerKey);
        String safeSid = safeToken(sid);
        String pageJs = jsSingleQuoted(Http.BASE + url);
        StringBuilder sb = new StringBuilder();
        sb.append("(function(){");
        sb.append("if(window.__mawInjected)return;");
        // The site's browser check page must not be treated as the player page: its own script solves it and
        // reloads; if we somehow stay on it, go to the title page once the check is done.
        sb.append("try{if(document.title&&document.title.indexOf('Bot Detection')>=0){setTimeout(function(){try{location.replace('").append(pageJs).append("');}catch(e){}},3500);return;}if(document.getElementById('challenge')&&document.getElementById('form')){setTimeout(function(){try{location.replace('").append(pageJs).append("');}catch(e){}},3500);return;}}catch(e){}");
        sb.append("window.__mawInjected=true;");
        sb.append("window.open=function(){return null;};");
        sb.append("var PLAYER='").append(player).append("',SID='").append(safeSid).append("',PAGE='").append(pageJs).append("';");
        sb.append("var readySent=false;function ready(){if(readySent)return;readySent=true;try{if(window.Maw&&window.Maw.ready)window.Maw.ready();}catch(e){}}");
        sb.append("function playerReady(){var w=document.querySelector('#player-view .video-player__wrapper');if(w&&w.children.length>0)return true;var pv=document.querySelector('#player-view');if(pv&&pv.querySelector('video,iframe,canvas,[id*=player],video-player'))return true;return false;}");
        // Isolate the player only when the real title page (with the player block) is present,
        // so a half-loaded/foreign page is never blanked.
        sb.append("function applyCss(){try{if(document.getElementById('maw-style'))return;var css='html,body{background:#000!important;margin:0!important;padding:0!important;overflow:hidden!important;height:100%!important}'+");
        sb.append("'body *{visibility:hidden!important}'+");
        sb.append("'#player-view{visibility:visible!important;position:fixed!important;left:0!important;top:0!important;width:100vw!important;height:100vh!important;z-index:2147483647!important;background:#000!important;padding:0!important;margin:0!important}'+");
        sb.append("'#player-view *{visibility:visible!important}'+");
        sb.append("'#player-view .ad-banner,#player-view .admin-notes{display:none!important}';");
        sb.append("var st=document.createElement('style');st.id='maw-style';st.textContent=css;(document.head||document.documentElement).appendChild(st);}catch(e){}}");
        sb.append("function tp(){return document.querySelector('title-player');}");
        sb.append("function pickBtn(){var sel=document.querySelector(\".btn--player-select[data-player='\"+PLAYER+\"']\");");
        sb.append("if(!sel){var bs=document.querySelectorAll('.btn--player-select');for(var i=0;i<bs.length;i++){var tx=(bs[i].innerText||bs[i].textContent||'');if(PLAYER==='main'&&tx.indexOf('Наш')>=0){sel=bs[i];break;}}}return sel;}");
        // Select the player tab first (this also starts loading it); only then switch the episode,
        // otherwise the default player's async load may overwrite the player we want.
        sb.append("function selectPlayer(){if(tp()&&tp().getAttribute('view')===PLAYER)return true;var sel=pickBtn();if(sel&&!sel.classList.contains('btn--player-selected')){sel.click();return true;}return false;}");
        sb.append("function selectEpisode(){if(!SID)return;var cur=document.querySelector('.btn--chapter-select');if(cur&&cur.dataset&&cur.dataset.sid===SID)return;var eb=document.querySelector(\".btn--select-video[data-sid='\"+SID+\"']\");if(eb){eb.click();}}");
        sb.append("function clickPlay(){var w=document.querySelector('#player-view .video-player__wrapper');if(w&&w.children.length>0)return;var b=document.querySelector('#player-view .btn--video-play');if(b)b.click();}");
        sb.append("var tries=0;function step(){tries++;var t=tp();");
        sb.append("if(!t){if(tries<20){setTimeout(step,350);}else if(tries===20&&location.pathname.indexOf('/pages/')<0&&PAGE){location.replace(PAGE);}else if(tries<40){setTimeout(step,400);}return;}");
        sb.append("applyCss();selectPlayer();}");
        sb.append("setTimeout(function(){selectEpisode();setTimeout(clickPlay,700);},320);");
        // keep nudging: the title page's own scripts may finish a bit later
        sb.append("var n=0;var nt=setInterval(function(){n++;if(playerReady()||n>12){clearInterval(nt);return;}selectPlayer();clickPlay();},1200);");
        sb.append("var rt=setInterval(function(){if(playerReady()){clearInterval(rt);setTimeout(ready,1400);}},500);");
        sb.append("setTimeout(function(){clearInterval(rt);ready();},18000);");
        sb.append("function reportPos(){try{var v=document.querySelector('video');if(!v){var ifs=document.querySelectorAll('iframe');for(var i=0;i<ifs.length;i++){try{var d=ifs[i].contentDocument|| (ifs[i].contentWindow&&ifs[i].contentWindow.document); if(d){v=d.querySelector('video'); if(v) break;} }catch(e){}}} if(v&&window.Maw&&window.Maw.pos){var d=isFinite(v.duration)?Math.floor(v.duration*1000):0;var c=isFinite(v.currentTime)?Math.floor(v.currentTime*1000):0; if(d>0||c>0) window.Maw.pos(c,d);} }catch(e){}} ");
        sb.append("setInterval(reportPos,4000);");
        sb.append("function hookEnded(){try{var v=document.querySelector('video');if(v && !v.__mawEnded){v.__mawEnded=true; v.addEventListener('ended',function(){try{if(window.Maw&&window.Maw.ended)window.Maw.ended();}catch(e){}});} }catch(e){}} setInterval(hookEnded,1500);");
        sb.append("setTimeout(step,250);})();");
        try {
            web.evaluateJavascript(sb.toString(), null);
        } catch (Throwable ignored) {}
    }

    /** Escape a string for a single-quoted JS literal. */
    private static String jsSingleQuoted(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "").replace("\r", "");
    }

    private void updateWebHud(int count) {
        if (!webMode) return;
        topBlocked.setVisibility(View.VISIBLE);
        topBlocked.setText("Заблокировано: " + count);
        if (webBlocked != null) webBlocked.setText("Заблокировано: " + count);
        infoNote.setText("Веб-плеер сайта в изолированном WebView. Реклама блокируется на сетевом уровне: ad-запросы перехватываются и не уходят в сеть, а переходы на рекламные сайты и всплывающие окна пресекаются. За этот сеанс заблокировано запросов: " + count + ".");
    }

    @Override public void onPlayerPageFinished() {
        if (destroyed || !webMode) return;
        injectPlayerScript();
    }

    @Override public void onPlayerMainFrameError(String message) {
        if (destroyed || !webMode) return;
        if (message != null && message.contains("ERR_ABORTED")) return;
        setLoading(false);
        final boolean multi = info != null && info.players.size() > 1;
        showError("Не удалось загрузить веб-плеер" + (message == null || message.isEmpty() ? "." : ": " + message), "Повторить", new Runnable() {
            @Override public void run() { startWeb(); }
        }, multi ? "Выбрать плеер" : "Назад", multi ? new Runnable() {
            @Override public void run() { showPlayerDialog(); }
        } : new Runnable() {
            @Override public void run() { finish(); }
        });
    }

    @Override public void onAdBlocked(final int sessionBlocked) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (destroyed || !webMode) return;
                updateWebHud(sessionBlocked);
            }
        });
    }

    // ------------------------------------------------------------- overlays

    private void setLoading(boolean show) {
        if (loadingOverlay != null) loadingOverlay.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void hideError() {
        errorShowing = false;
        if (errorOverlay != null) errorOverlay.setVisibility(View.GONE);
    }

    private void showError(String message, String retryLabel, Runnable retry, String altLabel, Runnable alt) {
        errorShowing = true;
        setLoading(false);
        errorText.setText(message == null ? "Произошла ошибка" : message);
        if (retry != null && retryLabel != null) {
            retryAction = retry;
            errorRetry.setVisibility(View.VISIBLE);
            errorRetry.setText(retryLabel);
        } else {
            retryAction = null;
            errorRetry.setVisibility(View.GONE);
        }
        if (alt != null && altLabel != null) {
            altAction = alt;
            errorAlt.setVisibility(View.VISIBLE);
            errorAlt.setText(altLabel);
        } else {
            altAction = null;
            errorAlt.setVisibility(View.GONE);
        }
        errorOverlay.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------- dialogs

    private void showEpisodesDialog() {
        if (info == null) return;
        if (info.episodeList.isEmpty()) {
            Ui.toast(this, "Это одиночное видео — списка серий нет");
            return;
        }
        final String[] labels = new String[info.episodeList.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = info.episodeList.get(i).label;
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Серии")
                .setSingleChoiceItems(labels, epIdx, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        d.dismiss();
                        if (which != epIdx) {
                            savePositionNow();
                            switchEpisode(which);
                        }
                    }
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void showPlayerDialog() {
        if (info == null || info.players.isEmpty()) {
            Ui.toast(this, "Других плееров нет");
            return;
        }
        final String[] labels = new String[info.players.size()];
        int checked = 0;
        for (int i = 0; i < labels.length; i++) {
            labels[i] = playerLabel(info.players.get(i).key);
            if (info.players.get(i).key.equals(playerKey)) checked = i;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Выбор плеера")
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        d.dismiss();
                        String key = info.players.get(which).key;
                        if (key.equals(playerKey)) {
                            startCurrentPlayer();
                            return;
                        }
                        savePositionNow();
                        Store.setPlayerPref(key);
                        Intent i = new Intent(PlayerActivity.this, PlayerActivity.class);
                        i.putExtra(EX_URL, url);
                        i.putExtra(EX_SID, sid);
                        i.putExtra(EX_IDX, epIdx);
                        i.putExtra(EX_LABEL, epLabel);
                        i.putExtra(EX_PLAYER, key);
                        i.putExtra(EX_TITLE, info.title);
                        startActivity(i);
                        overridePendingTransition(0, 0);
                        finish();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void startNextCountdown() {
        cancelNextCountdown();
        if (!canNext()) return;
        nextCountdownLeft = 5;
        if (nextOverlay != null) {
            nextOverlay.setVisibility(View.VISIBLE);
            nextOverlay.setText("Следующая серия через " + nextCountdownLeft + " с…  (нажмите, чтобы отменить)");
        }
        nextCountdownRunnable = new Runnable() {
            @Override public void run() {
                if (destroyed || webMode) return;
                nextCountdownLeft--;
                if (nextCountdownLeft <= 0) {
                    if (nextOverlay != null) nextOverlay.setVisibility(View.GONE);
                    nextCountdownRunnable = null;
                    if (canNext()) { savePositionNow(); switchEpisode(epIdx + 1); }
                    return;
                }
                if (nextOverlay != null) nextOverlay.setText("Следующая серия через " + nextCountdownLeft + " с…  (нажмите, чтобы отменить)");
                h.postDelayed(this, 1000);
            }
        };
        h.postDelayed(nextCountdownRunnable, 1000);
    }

    private void cancelNextCountdown() {
        if (nextCountdownRunnable != null) { h.removeCallbacks(nextCountdownRunnable); nextCountdownRunnable = null; }
        if (nextOverlay != null) nextOverlay.setVisibility(View.GONE);
    }

    private void seekBy(int deltaMs) {
        if (webMode || video == null || !prepared) return;
        try {
            int pos = video.getCurrentPosition();
            int d = video.getDuration();
            if (d > 0) dur = d;
            int np = Math.max(0, Math.min(pos + deltaMs, Math.max(0, dur)));
            video.seekTo(np);
            showControlsTemporarily();
        } catch (Throwable ignored) {}
    }

    private String formatSpeed(float v) {
        if (Math.abs(v - 1.0f) < 0.01f) return "1x";
        if (Math.abs(v - Math.round(v)) < 0.01f) return ((int)Math.round(v)) + "x";
        String s = String.valueOf(v);
        if (s.endsWith(".0")) s = s.substring(0, s.length()-2);
        return s + "x";
    }

    private void showSpeedDialog() {
        final String[] labels = {"0.5x","0.75x","1x","1.25x","1.5x","1.75x","2x"};
        final float[] vals = {0.5f,0.75f,1f,1.25f,1.5f,1.75f,2f};
        int checked = 2;
        for (int i=0;i<vals.length;i++) if (Math.abs(playbackSpeed-vals[i]) < 0.01f) { checked=i; break; }
        new android.app.AlertDialog.Builder(this)
                .setTitle("Скорость воспроизведения")
                .setSingleChoiceItems(labels, checked, (d,w) -> {
                    playbackSpeed = vals[w];
                    if (Math.abs(playbackSpeed - 1.0f) >= 0.01f) {
                        Ui.toast(PlayerActivity.this, "Смена скорости пока недоступна для этого потока (вызывает чёрный экран)");
                        playbackSpeed = 1.0f;
                    }
                    Store.setPlaybackSpeed(playbackSpeed);
                    if (speedBtn != null) speedBtn.setText(formatSpeed(playbackSpeed));
                    d.dismiss();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void applyPlaybackSpeed() {
        if (webMode || mediaPlayer == null) return;
        // Safety: setPlaybackParams causes black video (audio only) on some devices/streams.
        // Do not apply speed change to avoid breaking playback.
        if (Math.abs(playbackSpeed - 1.0f) < 0.01f) return;
        try {
            Ui.toast(this, "Смена скорости недоступна для этого потока на данном устройстве");
        } catch (Throwable ignored) {}
    }

    private void showSleepTimerDialog() {
        final String[] labels = {"Выкл.", "15 минут", "30 минут", "45 минут", "60 минут", "Конец серии"};
        new android.app.AlertDialog.Builder(this)
                .setTitle("Таймер сна")
                .setItems(labels, (d,w) -> {
                    cancelSleepTimer();
                    if (w == 0) { Ui.toast(PlayerActivity.this, "Таймер выключен"); }
                    else if (w == 5) { sleepAtEpisodeEnd = true; Ui.toast(PlayerActivity.this, "Остановка в конце серии"); }
                    else {
                        int mins = (w==1?15:w==2?30:w==3?45:60);
                        sleepTimerEndMs = android.os.SystemClock.elapsedRealtime() + mins * 60L * 1000L;
                        scheduleSleepTimer();
                        Ui.toast(PlayerActivity.this, "Таймер: " + mins + " мин");
                    }
                    updateTimerBtn();
                })
                .show();
    }

    private void scheduleSleepTimer() {
        if (sleepTimerRunnable != null) h.removeCallbacks(sleepTimerRunnable);
        if (sleepTimerEndMs <= 0) return;
        sleepTimerRunnable = new Runnable() {
            @Override public void run() {
                if (destroyed) return;
                long left = sleepTimerEndMs - android.os.SystemClock.elapsedRealtime();
                if (left <= 0) {
                    sleepTimerEndMs = 0;
                    updateTimerBtn();
                    try { if (!webMode && video != null && video.isPlaying()) video.pause(); } catch (Throwable ignored) {}
                    try { if (webMode) pauseWebPlayback(); } catch (Throwable ignored) {}
                    Ui.toast(PlayerActivity.this, "Таймер сна: воспроизведение остановлено");
                } else {
                    h.postDelayed(this, Math.min(1000, left));
                }
            }
        };
        h.postDelayed(sleepTimerRunnable, 1000);
    }

    private void cancelSleepTimer() {
        sleepTimerEndMs = 0;
        sleepAtEpisodeEnd = false;
        if (sleepTimerRunnable != null) { h.removeCallbacks(sleepTimerRunnable); sleepTimerRunnable = null; }
        updateTimerBtn();
    }

    private void updateTimerBtn() {
        if (timerBtn == null) return;
        if (sleepAtEpisodeEnd) { timerBtn.setText("⏱E"); timerBtn.setTextColor(Ui.ACCENT); }
        else if (sleepTimerEndMs > 0) { timerBtn.setText("⏱…"); timerBtn.setTextColor(Ui.ACCENT); }
        else { timerBtn.setText("⏱"); timerBtn.setTextColor(Ui.TEXT); }
    }

    private void showQualityDialog() {
        if (qualities.isEmpty()) return;
        final String[] labels = new String[qualities.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = qualities.get(i).label;
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Качество")
                .setSingleChoiceItems(labels, qualityIdx, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        d.dismiss();
                        if (which == qualityIdx) return;
                        int pos = 0;
                        if (video != null) {
                            try { pos = video.getCurrentPosition(); } catch (Throwable ignored) {}
                        }
                        savePositionNow();
                        qualityIdx = which;
                        Store.setQuality(qualities.get(which).label);
                        pendingStartMs = pos > 1500 ? pos : 0;
                        playNativeCurrent();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    // ------------------------------------------------------------- fullscreen

    private void showHtmlFullscreen(View view, android.webkit.WebChromeClient.CustomViewCallback callback) {
        if (destroyed || web == null) { if (callback != null) callback.onCustomViewHidden(); return; }
        if (customView != null) {
            try { if (customViewCallback != null) customViewCallback.onCustomViewHidden(); } catch (Throwable ignored) {}
            try { root.removeView(customView); } catch (Throwable ignored) {}
            customView = null; customViewCallback = null;
        }
        customView = view;
        customViewCallback = callback;
        fullscreen = true;
        try { web.setVisibility(View.GONE); } catch (Throwable ignored) {}
        if (webFsFloat != null) webFsFloat.setVisibility(View.GONE);
        if (webFsAdjustFloat != null) webFsAdjustFloat.setVisibility(View.GONE);
        try {
            customView.setBackgroundColor(Color.BLACK);
            root.addView(customView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } catch (Throwable ignored) {}
        try { setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE); } catch (Throwable ignored) {}
        setSystemBarsHidden(true);
    }

    private void hideHtmlFullscreen() {
        if (customView != null) {
            try { root.removeView(customView); } catch (Throwable ignored) {}
            customView = null;
        }
        try { if (web != null) web.setVisibility(View.VISIBLE); } catch (Throwable ignored) {}
        try { if (customViewCallback != null) customViewCallback.onCustomViewHidden(); } catch (Throwable ignored) {}
        customViewCallback = null;
        // If we entered fullscreen only because of HTML5 custom view, return to normal layout.
        if (fullscreen) {
            fullscreen = false;
            try { setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT); } catch (Throwable ignored) {}
        } else {
            try { setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED); } catch (Throwable ignored) {}
        }
        applyLayout();
    }

    private void toggleFullscreen() {
        // If HTML5 fullscreen custom view is active, exit it.
        if (customView != null) {
            try {
                if (web != null) web.evaluateJavascript("(function(){try{if(document.fullscreenElement||document.webkitFullscreenElement){if(document.exitFullscreen)document.exitFullscreen(); else if(document.webkitExitFullscreen)document.webkitExitFullscreen();} var v=document.querySelector('video'); if(v&&v.webkitExitFullScreen){v.webkitExitFullScreen();}}catch(e){}})()", null);
            } catch (Throwable ignored) {}
            hideHtmlFullscreen();
            return;
        }

        if (webMode && web != null) {
            boolean mainAnimakima = !isAltMode() && "main".equals(playerKey);
            if (mainAnimakima) {
                if (!fillMode) {
                    fullscreen = true;
                    setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                    applyLayout();
                    // Ask the player element for real fullscreen; onShowCustomView will handle it if supported.
                    try {
                        web.evaluateJavascript("(function(){try{var pv=document.getElementById('player-view');"
                                + "var t=pv&&pv.querySelector('video,iframe');"
                                + "var el=t||pv||document.documentElement;"
                                + "if(el.requestFullscreen){el.requestFullscreen();return 'r';}"
                                + "if(el.webkitRequestFullscreen){el.webkitRequestFullscreen();return 'w';}"
                                + "var v=document.querySelector('video'); if(v&&v.webkitEnterFullscreen){v.webkitEnterFullscreen();return 'v';}"
                                + "}catch(e){} return 'no';})()", null);
                    } catch (Throwable ignored) {}
                } else {
                    fullscreen = false;
                    try { web.evaluateJavascript("(function(){try{if(document.exitFullscreen)document.exitFullscreen(); if(document.webkitExitFullscreen)document.webkitExitFullscreen(); var v=document.querySelector('video'); if(v&&v.webkitExitFullScreen)v.webkitExitFullScreen();}catch(e){}})()", null); } catch (Throwable ignored) {}
                    setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                    if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT) applyLayout();
                }
                return;
            }

            // Old behavior for other players (they worked correctly before).
            if (!fillMode) {
                try {
                    web.evaluateJavascript("(function(){try{var v=document.querySelector('video');if(v){if(v.requestFullscreen){v.requestFullscreen();return 'vf';}if(v.webkitRequestFullscreen){v.webkitRequestFullscreen();return 'vw';}if(v.webkitEnterFullscreen){v.webkitEnterFullscreen();return 've';}}var fs=document.querySelector('iframe, .plyr, .player, [class*=player]');if(fs){if(fs.requestFullscreen){fs.requestFullscreen();return 'if';}if(fs.webkitRequestFullscreen){fs.webkitRequestFullscreen();return 'iw';}}}catch(e){}return 'no';})()", null);
                } catch (Throwable ignored) {}
                fullscreen = true;
                setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                applyLayout();
                try { web.evaluateJavascript("(function(){try{var pv=document.getElementById('player-view');if(pv){if(!document.getElementById('maw-style')){var st=document.createElement('style');st.id='maw-style';st.textContent='html,body{background:#000!important;margin:0!important;padding:0!important;overflow:hidden!important;height:100%!important}body *{visibility:hidden!important}#player-view{visibility:visible!important;position:fixed!important;left:0!important;top:0!important;width:100vw!important;height:100vh!important;z-index:2147483647!important;background:#000!important;padding:0!important;margin:0!important}#player-view *{visibility:visible!important}#player-view .ad-banner,#player-view .admin-notes{display:none!important}';(document.head||document.documentElement).appendChild(st);}pv.style.position='fixed';pv.style.left='0';pv.style.top='0';pv.style.width='100vw';pv.style.height='100vh';pv.style.margin='0';pv.style.padding='0';}else{var s=document.getElementById('mawfs2');if(!s){s=document.createElement('style');s.id='mawfs2';s.textContent='html,body{margin:0!important;padding:0!important;overflow:hidden!important;background:#000!important;width:100%!important;height:100%!important}';(document.head||document.documentElement).appendChild(s);}}try{window.scrollTo(0,0);}catch(e){} }catch(e){}})()", null); } catch (Throwable ignored) {}
            } else {
                fullscreen = false;
                try { web.evaluateJavascript("(function(){try{var s=document.getElementById('mawfs');if(s)s.remove();}catch(e){}})()", null); } catch (Throwable ignored) {}
                setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT) applyLayout();
            }
            return;
        }

        if (!fillMode) {
            fullscreen = true;
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            applyLayout();
        } else {
            fullscreen = false;
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT) applyLayout();
        }
    }

    private void toggleWebAdjustMode() {
        // Manual adjust exists only for "Наш плеер" (main) on Animakima.
        if (!isMainAnimakimaPlayer()) {
            webAdjustMode = false;
            if (webAdjustOverlay != null) webAdjustOverlay.setVisibility(View.GONE);
            applyWebTransform();
            return;
        }
        webAdjustMode = !webAdjustMode;
        if (webAdjustOverlay != null) {
            if (webAdjustMode) webAdjustOverlay.bringToFront();
            webAdjustOverlay.setVisibility(webAdjustMode ? View.VISIBLE : View.GONE);
        }
        if (webAdjustMode) Ui.toast(this, "Режим настройки: двигайте и масштабируйте видео");
        applyWebTransform();
    }

    private void resetWebAdjust() {
        webTx = 0f; webTy = 0f; webScale = 1f;
        applyWebTransform();
        Ui.toast(this, "Положение сброшено");
    }

    private boolean isMainAnimakimaPlayer() {
        return webMode && !isAltMode() && "main".equals(playerKey);
    }

    private void clearWebTransformState() {
        webTx = 0f; webTy = 0f; webScale = 1f;
        webAdjustMode = false;
        if (webAdjustOverlay != null) webAdjustOverlay.setVisibility(View.GONE);
        // Reset the actual View transform synchronously: if the WebView already
        // exists, ensureWeb() returns early and nothing else would clear it.
        if (webContainer != null) {
            webContainer.setTranslationX(0f);
            webContainer.setTranslationY(0f);
            webContainer.setScaleX(1f);
            webContainer.setScaleY(1f);
        }
    }

    private void applyWebTransform() {
        View target = webContainer != null ? webContainer : web;
        if (target == null) return;
        if (isMainAnimakimaPlayer()) {
            target.setTranslationX(webTx);
            target.setTranslationY(webTy);
            target.setScaleX(webScale);
            target.setScaleY(webScale);
        } else {
            // Other players (Animakima alt players and alt sources) must never
            // inherit the manual adjust: drop stored values and force identity
            // on the container, so the shared WebView is never transformed.
            webTx = 0f; webTy = 0f; webScale = 1f;
            target.setTranslationX(0f);
            target.setTranslationY(0f);
            target.setScaleX(1f);
            target.setScaleY(1f);
        }
    }

    private boolean supportsPip() {
        return Build.VERSION.SDK_INT >= 26;
    }

    private void enterPipMode() {
        if (!supportsPip()) {
            Ui.toast(this, "PiP недоступен на этом устройстве");
            return;
        }
        if (!webMode && (video == null || !prepared)) return;
        try {
            android.app.PictureInPictureParams.Builder b = new android.app.PictureInPictureParams.Builder();
            int vw = 16, vh = 9;
            if (!webMode && video != null && video.getWidth() > 0 && video.getHeight() > 0) {
                vw = video.getWidth(); vh = video.getHeight();
            } else if (stage != null && stage.getWidth() > 0 && stage.getHeight() > 0) {
                vw = stage.getWidth(); vh = stage.getHeight();
            }
            b.setAspectRatio(new android.util.Rational(Math.max(1, vw), Math.max(1, vh)));
            enterPictureInPictureMode(b.build());
        } catch (Throwable t) {
            Ui.toast(this, "PiP недоступен на этом устройстве");
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        if (isInPictureInPictureMode) {
            h.removeCallbacks(hideControls);
            controlsVisible = false;
            if (nativeControls != null) nativeControls.setVisibility(View.GONE);
            if (topBar != null) topBar.setVisibility(View.GONE);
            if (centerBox != null) centerBox.setVisibility(View.GONE);
            if (infoScroll != null) infoScroll.setVisibility(View.GONE);
            if (nextOverlay != null) nextOverlay.setVisibility(View.GONE);
        } else {
            controlsVisible = true;
            if (topBar != null) topBar.setVisibility(View.VISIBLE);
            if (!webMode) {
                if (nativeControls != null) nativeControls.setVisibility(View.VISIBLE);
                updateControls();
                showControlsTemporarily();
            }
            applyLayout();
        }
    }

    @Override
    public void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (isInPictureInPictureMode()) return;
        if (!webMode && prepared && video != null && video.isPlaying()) {
            enterPipMode();
        } else if (webMode && webReady) {
            try { enterPipMode(); } catch (Throwable ignored) {}
        }
    }

    // ------------------------------------------------------------- lifecycle

    @Override public void onBackPressed() {
        if (customView != null) {
            try {
                if (web != null && web.getWebChromeClient() != null) web.getWebChromeClient().onHideCustomView();
            } catch (Throwable ignored) {
                try { root.removeView(customView); } catch (Throwable ignored2) {}
                customView = null;
                if (customViewCallback != null) { try { customViewCallback.onCustomViewHidden(); } catch (Throwable ignored2) {} customViewCallback = null; }
                try { if (web != null) web.setVisibility(View.VISIBLE); } catch (Throwable ignored2) {}
                applyLayout();
            }
            return;
        }
        if (fullscreen) {
            toggleFullscreen();
            return;
        }
        super.onBackPressed();
    }

    @Override protected void onPause() {
        super.onPause();
        if (isInPictureInPictureMode()) {
            // Keep playback running in PiP.
            return;
        }
        if (webMode) {
            if (web != null) {
                try { web.onPause(); } catch (Throwable ignored) {}
            }
        } else if (video != null && prepared) {
            try {
                wasPlayingBeforePause = video.isPlaying();
                if (wasPlayingBeforePause) video.pause();
            } catch (Throwable ignored) {}
            savePositionNow();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (webMode) {
            if (web != null) {
                try { web.onResume(); } catch (Throwable ignored) {}
            }
        } else if (video != null && prepared && wasPlayingBeforePause) {
            wasPlayingBeforePause = false;
            try { video.start(); } catch (Throwable ignored) {}
            showControlsTemporarily();
        }
    }

    @Override protected void onStop() {
        savePositionNow();
        super.onStop();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        if (prepareTimeout != null) { h.removeCallbacks(prepareTimeout); prepareTimeout = null; }
        if (localProxy != null) { try { localProxy.stop(); } catch (Exception ignored) {} localProxy = null; }
        h.removeCallbacksAndMessages(null);
        savePositionNow();
        removeVideo();
        removeWeb();
        super.onDestroy();
    }
}
