package com.myanimeworld.app;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import com.myanimeworld.app.storage.SharedPreferencesPrefStore;
import com.myanimeworld.app.sync.ProgressSynchronizer;

import com.myanimeworld.app.ui.Theme;

import java.util.ArrayList;
import java.util.List;
import android.widget.TextView;

/** Anime title page: poster, meta, description, episodes, player selection. */
public class TitleScreen extends BaseScreen {
    private final String urlPath;
    private final String titleHint;
    private final String posterHint;
    private final String statusHint;
    private final String episodesHint;

    private Models.TitleInfo info;
    private boolean started = false;
    private boolean loaded = false;
    private int loadSeq = 0;
    private String selectedPlayer = "";
    private Models.HistoryEntry hist;
    private boolean isFav = false;
    private boolean watchedUpdateRunning = false;

    private LinearLayout body;
    private ImageView favIcon;
    private TextView primaryBtn;
    private TextView favBtn;
    private TextView dlBtn;
    private TextView statusBtn;
    private TextView progressTv;
    private TextView conflictTv;
    private TextView notifyTv;
    private FlowLayout playersFlow;
    private TextView playerNote;
    private ScrollView sv;

    public TitleScreen(MainActivity act, String urlPath, String titleHint, String posterHint, String statusHint, String episodesHint) {
        super(act);
        this.urlPath = urlPath;
        this.titleHint = titleHint == null ? "" : titleHint;
        this.posterHint = posterHint == null ? "" : posterHint;
        this.statusHint = statusHint == null ? "" : statusHint;
        this.episodesHint = episodesHint == null ? "" : episodesHint;
    }

    @Override protected View build() {
        LinearLayout root = Theme.linear(act, LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.COLOR_BG);
        favIcon = Theme.icon(act, R.drawable.ic_heart, Theme.COLOR_ON_BG, 24);
        favIcon.setPadding(Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10));
        favIcon.setBackground(Theme.ripple(Theme.COLOR_SURFACE, 50, act));
        favIcon.setContentDescription("Добавить в избранное");
        favIcon.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleFav(); }
        });
        LinearLayout bar = Theme.topBar(act, titleHint.isEmpty() ? "Аниме" : titleHint, new View.OnClickListener() {
            @Override public void onClick(View v) { act.onBackPressed(); }
        }, favIcon);
        root.addView(bar);

        sv = new ScrollView(act);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        body = Theme.linear(act, LinearLayout.VERTICAL);
        body.setPadding(0, 0, 0, Theme.dp(act, 30));
        sv.addView(body, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    @Override public void onShow() {
        if (!started) {
            started = true;
            load(false);
            return;
        }
        if (loaded && info != null) {
            hist = Store.findHistory(urlPath);
            String newPlayer = resolveInitialPlayer();
            if (!newPlayer.equals(selectedPlayer)) {
                selectedPlayer = newPlayer;
                if (playersFlow != null) rebuildPlayersFlow();
            }
            refreshFav();
            updatePrimaryAction();
            updateStatusUi();
        }
    }

    private void load(boolean force) {
        final int my = ++loadSeq;
        body.removeAllViews();
        body.addView(Theme.loadingView(act, "Загружаем страницу аниме…"));
        Repo.Cb<Models.TitleInfo> cb = new Repo.Cb<Models.TitleInfo>() {
            @Override public void ok(Models.TitleInfo value, boolean stale) {
                if (my != loadSeq) return;
                info = value;
                loaded = true;
                Store.recordOpen(info);
                hist = Store.findHistory(urlPath);
                selectedPlayer = resolveInitialPlayer();
                refreshFav();
                renderBody(stale);
            }

            @Override public void fail(final String message) {
                if (my != loadSeq) return;
                body.removeAllViews();
                LinearLayout err = Theme.errorState(act, message, new View.OnClickListener() {
                    @Override public void onClick(View v) { load(true); }
                });
                if (!posterHint.isEmpty()) {
                    // keep an error view simple
                }
                body.addView(err);
            }
        };
        if (Source.isAlt(Source.idForUrl(urlPath))) AltRepo.title(urlPath, cb);
        else Repo.title(urlPath, force, cb);
    }

    private String resolveInitialPlayer() {
        if (info == null || info.players.isEmpty()) return "";
        String pref = Store.playerPref();
        if (pref != null && !pref.equals("auto")) {
            for (Models.Player p : info.players) if (p.key.equals(pref)) return p.key;
        }
        for (Models.Player p : info.players) if (p.key.equals("main")) return "main";
        return info.players.get(0).key;
    }

    private String playerLabel(Models.Player p) {
        if ("main".equals(p.key)) return "Наш плеер · без рекламы";
        if (p.name != null && !p.name.isEmpty()) return p.name;
        switch (p.key) {
            case "cdnvh": return "Плеер CDN";
            case "kodik": return "Плеер Kodik";
            case "alloha": return "Плеер Alloha";
            default: return p.key;
        }
    }

    // ------------------------------------------------------------- rendering

    private void renderBody(boolean stale) {
        body.removeAllViews();
        if (stale) {
            TextView st = Theme.text(act, "Нет сети — показаны сохранённые данные", 11, Theme.COLOR_ON_SURFACE_DISABLED, false);
            st.setPadding(Theme.dp(act, 16), Theme.dp(act, 4), Theme.dp(act, 16), 0);
            body.addView(st, Theme.match());
        }
        body.addView(buildHero());

        // action buttons (adaptive: primary on its own row, secondary row below)
        LinearLayout actions = Theme.linear(act, LinearLayout.VERTICAL);
        actions.setPadding(Theme.dp(act, 16), Theme.dp(act, 14), Theme.dp(act, 16), Theme.dp(act, 4));
        primaryBtn = Theme.button(act, "Смотреть", true, new View.OnClickListener() {
            @Override public void onClick(View v) { playPrimary(); }
        });
        primaryBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        primaryBtn.setPadding(Theme.dp(act, 14), Theme.dp(act, 13), Theme.dp(act, 14), Theme.dp(act, 13));
        actions.addView(primaryBtn, Theme.match());

        LinearLayout actions2 = Theme.linear(act, LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams a2lp = Theme.match();
        a2lp.topMargin = Theme.dp(act, 10);
        actions.addView(actions2, a2lp);

        favBtn = Theme.button(act, "В избранное", false, new View.OnClickListener() {
            @Override public void onClick(View v) { toggleFav(); }
        });
        favBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        favBtn.setPadding(Theme.dp(act, 14), Theme.dp(act, 12), Theme.dp(act, 14), Theme.dp(act, 12));
        LinearLayout.LayoutParams flp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        flp2.rightMargin = Theme.dp(act, 10);
        actions2.addView(favBtn, flp2);

        dlBtn = Theme.button(act, "Скачать", false, new View.OnClickListener() {
            @Override public void onClick(View v) { showDownloadDialog(); }
        });
        dlBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        dlBtn.setPadding(Theme.dp(act, 14), Theme.dp(act, 12), Theme.dp(act, 14), Theme.dp(act, 12));
        actions2.addView(dlBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(actions, Theme.match());
        updatePrimaryAction();
        updateFavButton();

        // site notice: licensing / regional availability
        if (info.notice != null && !info.notice.isEmpty()) {
            body.addView(buildNoticeCard());
        }

        // status / library row
        LinearLayout statusRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        statusRow.setPadding(Theme.dp(act, 16), Theme.dp(act, 6), Theme.dp(act, 16), 0);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusBtn = Theme.button(act, "Статус: Без статуса", false, new View.OnClickListener() {
            @Override public void onClick(View v) { showStatusDialog(); }
        });
        statusBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusBtn.setPadding(Theme.dp(act, 12), Theme.dp(act, 10), Theme.dp(act, 12), Theme.dp(act, 10));
        statusRow.addView(statusBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView rateBtn = Theme.button(act, "Оценка", false, new View.OnClickListener() {
            @Override public void onClick(View v) { showRatingDialog(); }
        });
        rateBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        rateBtn.setPadding(Theme.dp(act, 12), Theme.dp(act, 10), Theme.dp(act, 12), Theme.dp(act, 10));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.leftMargin = Theme.dp(act, 8);
        statusRow.addView(rateBtn, rlp);
        body.addView(statusRow, Theme.match());
        progressTv = Theme.text(act, "", 12, Theme.COLOR_ON_SURFACE_VARIANT, false);
        progressTv.setPadding(Theme.dp(act, 16), Theme.dp(act, 8), Theme.dp(act, 16), 0);
        body.addView(progressTv, Theme.match());
        conflictTv = Theme.text(act, "", 12, Theme.COLOR_ERROR, true);
        conflictTv.setPadding(Theme.dp(act, 16), Theme.dp(act, 8), Theme.dp(act, 16), 0);
        conflictTv.setVisibility(View.GONE);
        conflictTv.setContentDescription("Разрешить конфликт прогресса");
        conflictTv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showConflictDialog(); }
        });
        body.addView(conflictTv, Theme.match());
        notifyTv = Theme.text(act, "", 12, Theme.COLOR_PRIMARY, true);
        notifyTv.setPadding(Theme.dp(act, 16), Theme.dp(act, 8), Theme.dp(act, 16), 0);
        notifyTv.setContentDescription("Уведомления о новых сериях");
        notifyTv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (info == null) return;
                String st = Store.getWatchStatus(urlPath);
                if (st == null || st.isEmpty()) return;
                boolean muted = Store.isNotifyMuted(urlPath);
                Store.setNotifyMuted(urlPath, !muted);
                Ui.toast(act, muted ? "Уведомления о новых сериях включены" : "Уведомления о новых сериях отключены");
                updateStatusUi();
            }
        });
        body.addView(notifyTv, Theme.match());
        updateStatusUi();

        // description
        if (info.description != null && !info.description.isEmpty()) {
            body.addView(sectionDivider());
            body.addView(sectionTitle("Описание"));
            final TextView desc = Theme.text(act, info.description, 14, Theme.COLOR_ON_SURFACE, false);
            desc.setLineSpacing(Theme.dp(act, 3), 1.12f);
            desc.setPadding(Theme.dp(act, 16), 0, Theme.dp(act, 16), 0);
            final boolean longText = info.description.length() > 280;
            if (longText) {
                desc.setMaxLines(6);
                desc.setEllipsize(TextUtils.TruncateAt.END);
            }
            body.addView(desc, Theme.match());
            if (longText) {
                final TextView toggle = Theme.text(act, "Читать полностью", 13, Theme.COLOR_PRIMARY, true);
                toggle.setPadding(Theme.dp(act, 16), Theme.dp(act, 8), Theme.dp(act, 16), Theme.dp(act, 4));
                toggle.setContentDescription("Читать полностью");
                toggle.setOnClickListener(new View.OnClickListener() {
                    boolean expanded = false;
                    @Override public void onClick(View v) {
                        expanded = !expanded;
                        if (expanded) {
                            desc.setMaxLines(Integer.MAX_VALUE);
                            desc.setEllipsize(null);
                            toggle.setText("Свернуть");
                            toggle.setContentDescription("Свернуть описание");
                        } else {
                            desc.setMaxLines(6);
                            desc.setEllipsize(TextUtils.TruncateAt.END);
                            toggle.setText("Читать полностью");
                            toggle.setContentDescription("Читать полностью");
                        }
                    }
                });
                body.addView(toggle, Theme.match());
            }
        }

        // meta
        if (!info.meta.isEmpty()) {
            body.addView(sectionDivider());
            body.addView(sectionTitle("Информация"));
            LinearLayout card = Theme.linear(act, LinearLayout.VERTICAL);
            card.setBackground(Theme.rounded(Theme.COLOR_SURFACE, 16, act));
            card.setPadding(Theme.dp(act, 14), Theme.dp(act, 8), Theme.dp(act, 14), Theme.dp(act, 8));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.leftMargin = Theme.dp(act, 16);
            clp.rightMargin = Theme.dp(act, 16);
            boolean first = true;
            for (String k : info.meta.keySet()) {
                if (!first) card.addView(Theme.divider(act), Theme.match());
                first = false;
                LinearLayout row = Theme.linear(act, LinearLayout.HORIZONTAL);
                row.setPadding(0, Theme.dp(act, 9), 0, Theme.dp(act, 9));
                TextView kt = Theme.text(act, k, 13, Theme.COLOR_ON_SURFACE_VARIANT, false);
                row.addView(kt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView vt = Theme.text(act, info.meta.get(k), 13, Theme.COLOR_ON_BG, true);
                vt.setGravity(Gravity.END);
                vt.setMaxLines(2);
                vt.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f);
                vlp.leftMargin = Theme.dp(act, 10);
                row.addView(vt, vlp);
                card.addView(row, Theme.match());
            }
            body.addView(card, clp);
        }

        // other seasons / parts (from the site's "Порядок просмотра" / chronology section)
        if (!info.seasonCards.isEmpty()) {
            body.addView(sectionDivider());
            body.addView(sectionTitle("Сезоны"));
            HorizontalScrollView seasonScroll = new HorizontalScrollView(act);
            seasonScroll.setHorizontalScrollBarEnabled(false);
            seasonScroll.setClipToPadding(false);
            LinearLayout seasonRow = Theme.linear(act, LinearLayout.HORIZONTAL);
            seasonRow.setPadding(Theme.dp(act, 16), 0, Theme.dp(act, 16), Theme.dp(act, 8));
            int cw = Theme.dp(act, 124);
            for (final Models.Anime a : info.seasonCards) {
                LinearLayout card = Cards.carouselAnimeCard(act, a, cw, new View.OnClickListener() {
                    @Override public void onClick(View v) { act.openTitle(a); }
                });
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(cw, ViewGroup.LayoutParams.WRAP_CONTENT);
                p.rightMargin = Theme.dp(act, 10);
                seasonRow.addView(card, p);
            }
            seasonScroll.addView(seasonRow);
            body.addView(seasonScroll, Theme.match());
        }

        // players
        body.addView(sectionDivider());
        body.addView(sectionTitle("Плееры"));
        playersFlow = new FlowLayout(act);
        playersFlow.setPadding(Theme.dp(act, 16), 0, Theme.dp(act, 16), 0);
        body.addView(playersFlow, Theme.match());
        playerNote = Theme.text(act, "", 12, Theme.COLOR_ON_SURFACE_VARIANT, false);
        playerNote.setLineSpacing(Theme.dp(act, 2), 1.12f);
        playerNote.setPadding(Theme.dp(act, 16), Theme.dp(act, 10), Theme.dp(act, 16), 0);
        body.addView(playerNote, Theme.match());
        rebuildPlayersFlow();

        // episodes (collapsed to a short list; the current episode is always visible)
        if (info.episodeList.isEmpty() && Source.ANIMEFOX.equals(Source.idForUrl(urlPath))) {
            String epMeta = info.episodes == null ? "" : info.episodes.trim();
            if (epMeta.isEmpty()) epMeta = info.metaValue("Эпизоды");
            boolean multi = false;
            if (!epMeta.isEmpty()) {
                java.util.regex.Matcher mm = java.util.regex.Pattern.compile("(\\d+)").matcher(epMeta);
                if (mm.find()) { try { multi = Integer.parseInt(mm.group(1)) > 1; } catch (Exception ignored) {} }
                if (!multi && epMeta.contains("/")) multi = true;
            }
            if (multi) {
                body.addView(sectionDivider());
                body.addView(sectionTitle("Серии"));
                TextView note = Theme.text(act, "Список серий на AnimeFox недоступен (плеер один). Выберите серию внутри плеера, если он это поддерживает, или откройте страницу на сайте.", 13, Theme.COLOR_ON_SURFACE_VARIANT, false);
                note.setLineSpacing(Theme.dp(act, 2), 1.12f);
                note.setPadding(Theme.dp(act, 16), 0, Theme.dp(act, 16), 0);
                body.addView(note, Theme.match());
                final String siteUrl = Source.resolve(Source.baseFor(Source.ANIMEFOX), urlPath);
                TextView openSite = Theme.button(act, "Открыть на сайте", false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (!Ui.openUrl(act, siteUrl)) Ui.toast(act, "Не удалось открыть ссылку");
                    }
                });
                openSite.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                openSite.setPadding(Theme.dp(act, 14), Theme.dp(act, 10), Theme.dp(act, 14), Theme.dp(act, 10));
                LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                olp.leftMargin = Theme.dp(act, 16);
                olp.topMargin = Theme.dp(act, 10);
                body.addView(openSite, olp);
            }
        }
        if (!info.episodeList.isEmpty()) {
            Store.setTotalEpisodesKnown(urlPath, info.episodeList.size());
            body.addView(sectionDivider());
            LinearLayout epHeader = Theme.linear(act, LinearLayout.HORIZONTAL);
            epHeader.setGravity(Gravity.CENTER_VERTICAL);
            epHeader.setPadding(Theme.dp(act, 16), Theme.dp(act, 14), Theme.dp(act, 16), Theme.dp(act, 8));
            View epAccent = new View(act);
            epAccent.setBackground(Theme.rounded(Theme.COLOR_PRIMARY, 2, act));
            LinearLayout.LayoutParams ealp = new LinearLayout.LayoutParams(Theme.dp(act, 3), Theme.dp(act, 16));
            ealp.rightMargin = Theme.dp(act, 8);
            epHeader.addView(epAccent, ealp);
            TextView epTitle = Theme.title(act, "Эпизоды", 17);
            epHeader.addView(epTitle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView epCount = Theme.text(act, String.valueOf(info.episodeList.size()), 12, Theme.COLOR_ON_SURFACE_VARIANT, true);
            epCount.setPadding(Theme.dp(act, 8), Theme.dp(act, 2), Theme.dp(act, 8), Theme.dp(act, 2));
            epCount.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, 10, act));
            LinearLayout.LayoutParams eclp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            eclp.leftMargin = Theme.dp(act, 8);
            epHeader.addView(epCount, eclp);
            // spacer
            epHeader.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));
            TextView epActions = Theme.text(act, "Отметить…", 13, Theme.COLOR_PRIMARY, true);
            epActions.setPadding(Theme.dp(act, 8), Theme.dp(act, 6), 0, Theme.dp(act, 6));
            epActions.setContentDescription("Отметить серии");
            epActions.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showEpisodeActions(); }
            });
            epHeader.addView(epActions, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            body.addView(epHeader, Theme.match());
            final LinearLayout epWrap = Theme.linear(act, LinearLayout.VERTICAL);
            body.addView(epWrap, Theme.match());
            final int collapsed = 15;
            final boolean[] expanded = {false};
            final Runnable[] rebuild = new Runnable[1];
            rebuild[0] = new Runnable() {
                @Override public void run() {
                    epWrap.removeAllViews();
                    Models.LibraryEntry le = Store.getLibraryEntry(urlPath);
                    int limit = expanded[0] ? info.episodeList.size() : Math.min(collapsed, info.episodeList.size());
                    String currentSid = (hist != null && hist.sid != null) ? hist.sid : "";
                    if (!expanded[0] && !currentSid.isEmpty()) {
                        int wi = info.episodeIndexBySid(currentSid);
                        if (wi >= limit) limit = Math.min(info.episodeList.size(), wi + 1);
                    }
                    FlowLayout flow = new FlowLayout(act);
                    flow.setPadding(Theme.dp(act, 16), 0, Theme.dp(act, 16), Theme.dp(act, 4));
                    for (int i = 0; i < limit; i++) {
                        final int idx = i;
                        final Models.Episode ep = info.episodeList.get(i);
                        boolean watched = le != null && le.isWatched(ep.sid, idx);
                        if (!watched && le == null) {
                            watched = StoreFacade.isEpisodeWatched(act.getSharedPreferences(
                                    "maw_prefs", android.content.Context.MODE_PRIVATE), urlPath, ep.sid, idx);
                        }
                        watched = watched || (!currentSid.isEmpty() && currentSid.equals(ep.sid));
                        boolean current = !currentSid.isEmpty() && currentSid.equals(ep.sid);
                        TextView chip = episodeChip(ep.label, watched, current);
                        chip.setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) { launchEpisode(idx); }
                        });
                        chip.setOnLongClickListener(new View.OnLongClickListener() {
                            @Override public boolean onLongClick(View v) {
                                toggleEpisodeWatched(idx);
                                rebuild[0].run();
                                updateStatusUi();
                                return true;
                            }
                        });
                        flow.addView(chip);
                    }
                    epWrap.addView(flow, Theme.match());
                    if (info.episodeList.size() > collapsed) {
                        final TextView toggle = Theme.text(act, expanded[0] ? "Свернуть список серий" : "Показать все " + info.episodeList.size() + " серий", 13, Theme.COLOR_PRIMARY, true);
                        toggle.setPadding(Theme.dp(act, 16), Theme.dp(act, 8), Theme.dp(act, 16), Theme.dp(act, 4));
                        toggle.setContentDescription("Показать все серии");
                        toggle.setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                expanded[0] = !expanded[0];
                                toggle.setContentDescription(expanded[0] ? "Свернуть список серий" : "Показать все серии");
                                rebuild[0].run();
                            }
                        });
                        epWrap.addView(toggle, Theme.match());
                    }
                    TextView hint = Theme.text(act, "Долгое нажатие по серии — отметить просмотренной/непросмотренной", 11, Theme.COLOR_ON_SURFACE_DISABLED, false);
                    hint.setPadding(Theme.dp(act, 16), Theme.dp(act, 4), Theme.dp(act, 16), 0);
                    epWrap.addView(hint, Theme.match());
                }
            };
            rebuild[0].run();
        }
    }

    private LinearLayout buildHero() {
        LinearLayout hero = Theme.linear(act, LinearLayout.HORIZONTAL);
        hero.setPadding(Theme.dp(act, 16), Theme.dp(act, 6), Theme.dp(act, 16), Theme.dp(act, 4));
        int pw = Theme.dp(act, 122);
        ImageView poster = new ImageView(act);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, 16, act));
        poster.setClipToOutline(true);
        String p = info.poster != null && !info.poster.isEmpty() ? info.poster : posterHint;
        ImageLoader.load(poster, p, pw);
        hero.addView(poster, new LinearLayout.LayoutParams(pw, Cards.posterHeight(pw)));

        LinearLayout col = Theme.linear(act, LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = Theme.dp(act, 14);
        hero.addView(col, clp);

        TextView t = Theme.title(act, info.title, 20);
        t.setMaxLines(4);
        t.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(t, Theme.match());
        if (info.altNames != null && !info.altNames.isEmpty()) {
            TextView alt = Theme.text(act, info.altNames, 12, Theme.COLOR_ON_SURFACE_VARIANT, false);
            alt.setMaxLines(2);
            alt.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams alp = Theme.match();
            alp.topMargin = Theme.dp(act, 4);
            col.addView(alt, alp);
        }

        FlowLayout badges = new FlowLayout(act);
        badges.setGaps(Theme.dp(act, 6), Theme.dp(act, 6));
        LinearLayout.LayoutParams blp = Theme.match();
        blp.topMargin = Theme.dp(act, 10);
        col.addView(badges, blp);
        String st = info.status != null && !info.status.isEmpty() ? info.status : statusHint;
        if (st != null && !st.isEmpty()) {
            boolean ong = st.equalsIgnoreCase("Ongoing") || st.equalsIgnoreCase("Анонс") || st.equalsIgnoreCase("Announcement");
            badges.addView(Theme.badge(act, Models.statusLabel(st), ong ? Theme.COLOR_PRIMARY : Theme.COLOR_SURFACE_3, ong ? Theme.COLOR_ON_PRIMARY : Theme.COLOR_ON_BG));
        }
        String year = info.year();
        if (!year.isEmpty()) badges.addView(Theme.badge(act, year, Theme.COLOR_SURFACE_3, Theme.COLOR_ON_BG));
        String eps = info.episodesTotal();
        if (eps.isEmpty()) eps = info.episodes != null ? info.episodes : "";
        if (eps.isEmpty()) eps = episodesHint;
        if (!eps.isEmpty()) badges.addView(Theme.badge(act, "Эп.: " + eps, Theme.COLOR_SURFACE_3, Theme.COLOR_ON_BG));
        String age = info.age();
        if (!age.isEmpty()) badges.addView(Theme.badge(act, age, Theme.COLOR_SURFACE_3, Theme.COLOR_ON_BG));
        String season = info.seasonNo();
        if (!season.isEmpty() && !season.equals("1")) badges.addView(Theme.badge(act, "Сезон " + season, Theme.COLOR_SURFACE_3, Theme.COLOR_ON_BG));

        if (!info.genres.isEmpty()) {
            FlowLayout genres = new FlowLayout(act);
            genres.setGaps(Theme.dp(act, 6), Theme.dp(act, 6));
            LinearLayout.LayoutParams glp = Theme.match();
            glp.topMargin = Theme.dp(act, 10);
            col.addView(genres, glp);
            int count = 0;
            for (final Models.Genre g : info.genres) {
                if (count++ >= 8) break;
                TextView gc = Theme.text(act, g.name, 11, Theme.COLOR_PRIMARY, true);
                gc.setPadding(Theme.dp(act, 8), Theme.dp(act, 4), Theme.dp(act, 8), Theme.dp(act, 4));
                gc.setBackground(Theme.ripple(Theme.COLOR_PRIMARY_GHOST, 8, act));
                gc.setContentDescription("Открыть жанр " + g.name);
                gc.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String slug = g.slug == null ? "" : g.slug.trim();
                        boolean isUrl = slug.startsWith("http://") || slug.startsWith("https://");
                        boolean isPath = slug.startsWith("/");
                        String src = info != null ? info.source : Source.ANIMAKIMA;
                        boolean animeFoxGenre = isUrl ? slug.contains("animefox.org/") : (Source.ANIMEFOX.equals(src) && isPath);
                        boolean animeGoGenre = isUrl ? (slug.contains("animego.me/") || slug.contains("animego.")) : (Source.ANIMEGO.equals(src) && isPath && (slug.contains("/anime/genre/") || slug.contains("/genre/")));
                        // For AnimeGO, only open real genre/filter paths as listing; others fall back.
                        if (Source.ANIMEGO.equals(src) && !isUrl) {
                            animeGoGenre = isPath && slug.contains("/genre/");
                        }
                        if (animeFoxGenre) {
                            act.openGenre(Source.ANIMEFOX, slug, g.name);
                        } else if (animeGoGenre) {
                            act.openGenre(Source.ANIMEGO, slug, g.name);
                        } else {
                            act.openCatalogWithGenre(g.name);
                        }
                    }
                });
                genres.addView(gc);
            }
        }
        return hero;
    }

    /** Card shown when the site says the title is licensed elsewhere or unavailable in the region. */
    private LinearLayout buildNoticeCard() {
        LinearLayout card = Theme.linear(act, LinearLayout.VERTICAL);
        card.setBackground(Theme.roundedStroke(Theme.COLOR_SURFACE, Theme.COLOR_WARNING_STROKE, 1, 14, act));
        card.setPadding(Theme.dp(act, 14), Theme.dp(act, 12), Theme.dp(act, 14), Theme.dp(act, 12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = Theme.dp(act, 16);
        clp.rightMargin = Theme.dp(act, 16);
        clp.topMargin = Theme.dp(act, 12);
        card.setLayoutParams(clp);

        TextView head = Theme.text(act, "Просмотр на сайте недоступен", 13, Theme.COLOR_WARNING, true);
        card.addView(head, Theme.match());
        TextView msg = Theme.text(act, info.notice, 13, Theme.COLOR_ON_BG, false);
        msg.setLineSpacing(Theme.dp(act, 2), 1.12f);
        LinearLayout.LayoutParams mlp = Theme.match();
        mlp.topMargin = Theme.dp(act, 5);
        card.addView(msg, mlp);

        TextView tip = Theme.text(act, "Совет: переезд в другую страну 😉", 12, Theme.COLOR_ON_SURFACE_DISABLED, false);
        LinearLayout.LayoutParams tlp = Theme.match();
        tlp.topMargin = Theme.dp(act, 8);
        card.addView(tip, tlp);

        if (info.noticeUrl != null && !info.noticeUrl.isEmpty()) {
            String site = info.noticeSite == null ? "" : info.noticeSite;
            String label = site.isEmpty() ? "Открыть ссылку" : "Открыть на " + site;
            TextView open = Theme.button(act, label, true, new View.OnClickListener() {
                @Override public void onClick(View v) { openNoticeUrl(); }
            });
            open.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            open.setPadding(Theme.dp(act, 14), Theme.dp(act, 9), Theme.dp(act, 14), Theme.dp(act, 9));
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            olp.topMargin = Theme.dp(act, 10);
            card.addView(open, olp);
        }
        return card;
    }

    private void openNoticeUrl() {
        if (info == null || info.noticeUrl == null || info.noticeUrl.isEmpty()) return;
        if (!Ui.openUrl(act, info.noticeUrl)) Ui.toast(act, "Не удалось открыть ссылку");
    }

    private void showUnavailableDialog() {
        if (info == null) return;
        String msg = info.notice != null && !info.notice.isEmpty()
                ? info.notice
                : "Для этого тайтла нет доступных плееров.";
        AlertDialog.Builder b = Theme.dialogBuilder(act)
                .setTitle("Просмотр недоступен")
                .setMessage(msg)
                .setNegativeButton("Закрыть", null);
        if (info.noticeUrl != null && !info.noticeUrl.isEmpty()) {
            String site = info.noticeSite == null ? "" : info.noticeSite;
            b.setPositiveButton(site.isEmpty() ? "Открыть ссылку" : "Открыть на " + site, new android.content.DialogInterface.OnClickListener() {
                @Override public void onClick(android.content.DialogInterface d, int w) { openNoticeUrl(); }
            });
        }
        b.show();
    }

    private View sectionDivider() {
        View v = new View(act);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Theme.dp(act, 0.8f)));
        lp.leftMargin = Theme.dp(act, 16);
        lp.rightMargin = Theme.dp(act, 16);
        lp.topMargin = Theme.dp(act, 10);
        v.setLayoutParams(lp);
        v.setBackgroundColor(Theme.COLOR_DIVIDER);
        return v;
    }

    private View sectionTitle(String text) {
        LinearLayout row = Theme.linear(act, LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Theme.dp(act, 16), Theme.dp(act, 18), Theme.dp(act, 16), Theme.dp(act, 8));
        View accent = new View(act);
        accent.setBackground(Theme.rounded(Theme.COLOR_PRIMARY, 2, act));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(Theme.dp(act, 3), Theme.dp(act, 16));
        alp.rightMargin = Theme.dp(act, 8);
        row.addView(accent, alp);
        TextView t = Theme.title(act, text, 17);
        row.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private TextView episodeChip(String label, boolean watched, boolean current) {
        boolean active = watched || current;
        TextView chip = Theme.text(act, label, 13, active ? Theme.COLOR_ON_PRIMARY : Theme.COLOR_ON_BG, active);
        chip.setContentDescription(label);
        chip.setSingleLine(true);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(Theme.dp(act, 13), Theme.dp(act, 9), Theme.dp(act, 13), Theme.dp(act, 9));
        if (watched) {
            chip.setBackground(Theme.ripple(Theme.COLOR_PRIMARY, 12, act));
        } else if (current) {
            chip.setBackground(Theme.rippleStroke(Theme.COLOR_SURFACE_2, Theme.COLOR_PRIMARY, 2, 12, act));
            chip.setTextColor(Theme.COLOR_ON_BG);
        } else {
            chip.setBackground(Theme.rippleStroke(Theme.COLOR_SURFACE, Theme.COLOR_DIVIDER, 1, 12, act));
        }
        return chip;
    }

    private void rebuildPlayersFlow() {
        if (playersFlow == null) return;
        playersFlow.removeAllViews();
        if (info == null) return;
        if (info.players.isEmpty()) {
            boolean hasNotice = info.notice != null && !info.notice.isEmpty();
            TextView none = Theme.text(act, hasNotice ? info.notice : "Для этого тайтла нет доступных плееров", 13, Theme.COLOR_ON_SURFACE_VARIANT, false);
            playersFlow.addView(none);
            if (hasNotice) {
                playerNote.setText(info.noticeUrl != null && !info.noticeUrl.isEmpty()
                        ? "Так указано на странице сайта. Официальный источник — по кнопке выше."
                        : "Так указано на странице сайта — источник может появиться позже.");
            } else {
                playerNote.setText("Попробуйте открыть страницу позже — источник может появиться.");
            }
            return;
        }
        for (final Models.Player p : info.players) {
            boolean sel = p.key.equals(selectedPlayer);
            TextView chip = Theme.chip(act, playerLabel(p), sel);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (p.key.equals(selectedPlayer)) return;
                    selectedPlayer = p.key;
                    Store.setPlayerPref(p.key);
                    rebuildPlayersFlow();
                    updatePrimaryAction();
                }
            });
            playersFlow.addView(chip);
        }
        if ("main".equals(selectedPlayer)) {
            playerNote.setText("«Наш плеер» открывает плеер сайта во встроенном WebView с блокировкой рекламы. "
                    + "Если у серии доступен прямой HLS-поток, приложение может воспроизвести его напрямую (тогда работают выбор качества/скорость/таймер нативно).");
        } else if (Source.isAlt(Source.idForUrl(urlPath))) {
            playerNote.setText("Альтернативный источник (" + Source.label(Source.idForUrl(urlPath)) + "): плеер открывается во встроенном WebView. Если перевод/плеер помечен как «(ошибка)» или не запускается, выберите другой. Скачивание для alt-источников — best-effort: прямая ссылка извлекается не для всех плееров.");
        } else {
            playerNote.setText("Веб-плеер сайта: реклама и всплывающие окна блокируются на сетевом уровне. Если плеер не запустился, выберите другой источник.");
        }
    }

    // -------------------------------------------------------------- actions

    private void updatePrimaryAction() {
        if (primaryBtn == null || info == null) return;
        String label = "▶  Смотреть";
        int idx = -1;
        if (hist != null && hist.sid != null && !hist.sid.isEmpty()) {
            idx = info.episodeIndexBySid(hist.sid);
        }
        String epLabel = "";
        if (idx >= 0) {
            epLabel = info.episodeList.get(idx).label;
        } else if (!info.episodeList.isEmpty()) {
            epLabel = info.episodeList.get(0).label;
        }
        if (!epLabel.isEmpty()) label += " · " + epLabel;
        primaryBtn.setText(label);
        primaryBtn.setContentDescription(label);
    }

    private void playPrimary() {
        if (info == null) return;
        if (info.players.isEmpty()) { showUnavailableDialog(); return; }
        if (hist != null && hist.sid != null && !hist.sid.isEmpty()) {
            int idx = info.episodeIndexBySid(hist.sid);
            if (idx >= 0) {
                launchEpisode(idx);
                return;
            }
        }
        if (!info.episodeList.isEmpty()) {
            launchEpisode(0);
            return;
        }
        if (Source.isAlt(Source.idForUrl(urlPath))) { launchAltCurrent(-1); return; }
        // film / single video without episode list
        String player = selectedPlayer;
        PlayerActivity.launch(act, urlPath, "", -1, "", player, info.title);
    }

    private void launchEpisode(int idx) {
        if (info == null) return;
        if (Source.isAlt(Source.idForUrl(urlPath))) { launchAltCurrent(idx); return; }
        if (idx < 0 || idx >= info.episodeList.size()) return;
        if (info.players.isEmpty()) { showUnavailableDialog(); return; }
        Models.Episode ep = info.episodeList.get(idx);
        PlayerActivity.launch(act, urlPath, ep.sid, idx, ep.label, selectedPlayer, info.title);
    }

    private void launchAltCurrent(final int idx) {
        if (info == null) return;
        if (info.players.isEmpty()) { showUnavailableDialog(); return; }
        final Models.Player chosen = resolveSelectedPlayer();
        final String epLabel = (idx >= 0 && idx < info.episodeList.size()) ? info.episodeList.get(idx).label : "";
        Ui.toast(act, "Подготовка плеера…");
        resolveAltEpisodeWebUrl(chosen, idx, new Repo.Cb<String>() {
            @Override public void ok(String webUrl, boolean stale) {
                if (webUrl != null && !webUrl.isEmpty()) openAltWeb(chosen, webUrl, epLabel);
                else openAltWeb(chosen, chosen == null ? "" : chosen.url, epLabel);
            }
            @Override public void fail(String message) {
                openAltWeb(chosen, chosen == null ? "" : chosen.url, epLabel);
            }
        });
    }

    private Models.Player resolveSelectedPlayer() {
        if (info == null || info.players == null || info.players.isEmpty()) return null;
        for (Models.Player cand : info.players) if (cand != null && cand.key.equals(selectedPlayer)) return cand;
        return info.players.get(0);
    }

    /** Resolve embed/web player URL for an alt episode (best-effort, same logic as playback). */
    private void resolveAltEpisodeWebUrl(final Models.Player chosen, final int idx, final Repo.Cb<String> cb) {
        if (info == null || chosen == null) { cb.fail("Нет данных плеера"); return; }
        final String epSid = (idx >= 0 && idx < info.episodeList.size()) ? info.episodeList.get(idx).sid : "";

        // AnimeFox iframePlayer AJAX episode (sid = afep:<postId>:<name=value>)
        if (Source.ANIMEFOX.equals(info.source) && epSid != null && epSid.startsWith("afep:")) {
            String[] parts = epSid.split(":", 3);
            final String postId = parts.length > 1 ? parts[1] : "";
            String selRaw = parts.length > 2 ? parts[2] : "";
            // accept both "series=1" (new) and legacy "1"
            if (selRaw != null && !selRaw.isEmpty() && !selRaw.contains("=")) selRaw = "series=" + selRaw;
            final String sel = selRaw;
            if (!postId.isEmpty()) {
                AltRepo.animeFoxEpisodePlayer(urlPath, postId, sel, new Repo.Cb<String>() {
                    @Override public void ok(String webUrl, boolean stale) {
                        if (webUrl != null && !webUrl.isEmpty()) cb.ok(webUrl, stale);
                        else cb.ok(chosen.url == null ? "" : chosen.url, stale);
                    }
                    @Override public void fail(String message) { cb.ok(chosen.url == null ? "" : chosen.url, false); }
                });
                return;
            }
        }

        // AnimeGO: for a specific episode fetch that episode's providers so the URL matches the episode.
        if (Source.ANIMEGO.equals(info.source) && epSid != null && !epSid.isEmpty()) {
            AltRepo.animeGoEpisodePlayers(urlPath, epSid, new Repo.Cb<String>() {
                @Override public void ok(String content, boolean stale) {
                    String web = chosen.url == null ? "" : chosen.url.trim();
                    if (content != null && !content.isEmpty()) {
                        try {
                            Models.TitleInfo tmp = new Models.TitleInfo();
                            AltParser.parseAnimeGoPlayerContent(tmp, content);
                            // prefer same translation+provider
                            Models.Player match = null;
                            for (Models.Player cand : tmp.players) {
                                if (eq(cand.translation, chosen.translation) && eq(cand.provider, chosen.provider) && !cand.broken) { match = cand; break; }
                            }
                            if (match == null) {
                                for (Models.Player cand : tmp.players) {
                                    if (eq(cand.translation, chosen.translation) && !cand.broken) { match = cand; break; }
                                }
                            }
                            if (match == null) {
                                for (Models.Player cand : tmp.players) { if (!cand.broken) { match = cand; break; } }
                            }
                            if (match != null && match.url != null && !match.url.trim().isEmpty()) web = match.url.trim();
                        } catch (Exception ignored) {}
                    }
                    cb.ok(web, false);
                }
                @Override public void fail(String message) {
                    cb.ok(chosen.url == null ? "" : chosen.url, false);
                }
            });
            return;
        }

        // AnimeFox: episode may carry its own player URL
        if (Source.ANIMEFOX.equals(info.source) && epSid != null && (epSid.startsWith("http://") || epSid.startsWith("https://") || epSid.startsWith("//"))) {
            cb.ok(epSid, false);
            return;
        }
        cb.ok(chosen.url == null ? "" : chosen.url, false);
    }

    private boolean eq(String a, String b) {
        if (a == null) a = "";
        if (b == null) b = "";
        return a.equals(b);
    }

    private void openAltWeb(Models.Player p, String web, String epLabel) {
        if (p == null) return;
        if (p.broken && (web == null || web.trim().isEmpty())) {
            Ui.toast(act, "Этот перевод/плеер помечен как проблемный. Выберите другой.");
            return;
        }
        String w = web == null ? "" : web.trim();
        if (w.isEmpty()) { Ui.toast(act, "У этого плеера нет ссылки для запуска"); return; }
        w = Source.resolve(Source.baseFor(Source.idForUrl(urlPath)), w);
        PlayerActivity.launchAlt(act, urlPath, w, urlPath, info == null ? "" : info.source, info == null ? titleHint : info.title, epLabel);
        if (info != null) Store.recordOpen(info);
    }

    private void refreshFav() {
        isFav = Store.isFavorite(urlPath);
        if (favIcon != null) {
            favIcon.setImageResource(isFav ? R.drawable.ic_heart_fill : R.drawable.ic_heart);
            favIcon.setColorFilter(isFav ? Theme.COLOR_SECONDARY : Theme.COLOR_ON_BG);
            favIcon.setContentDescription(isFav ? "Удалить из избранного" : "Добавить в избранное");
        }
        updateFavButton();
    }

    private void updateFavButton() {
        if (favBtn == null) return;
        favBtn.setText(isFav ? "В избранном" : "В избранное");
        favBtn.setContentDescription(isFav ? "Удалить из избранного" : "Добавить в избранное");
        if (isFav) {
            favBtn.setTextColor(Theme.COLOR_SECONDARY);
            favBtn.setBackground(Theme.rippleStroke(Theme.COLOR_SECONDARY_SOFT, Theme.COLOR_SECONDARY_STROKE, 1, 16, act));
        } else {
            favBtn.setTextColor(Theme.COLOR_ON_BG);
            favBtn.setBackground(Theme.rippleStroke(Theme.COLOR_SURFACE_2, Theme.COLOR_DIVIDER, 1, 16, act));
        }
    }

    private void toggleFav() {
        if (info == null) return;
        boolean added = Store.toggleFavorite(info);
        isFav = added;
        refreshFav();
        Ui.toast(act, added ? "Добавлено в избранное" : "Удалено из избранного");
    }
    private void updateStatusUi() {
        if (statusBtn == null) return;
        String st = Store.getWatchStatus(urlPath);
        statusBtn.setText("Статус: " + Models.WatchStatus.label(st));
        statusBtn.setContentDescription(statusBtn.getText());
        if (st == null || st.isEmpty()) {
            statusBtn.setTextColor(Theme.COLOR_ON_BG);
            statusBtn.setBackground(Theme.rippleStroke(Theme.COLOR_SURFACE_2, Theme.COLOR_DIVIDER, 1, 16, act));
        } else {
            statusBtn.setTextColor(Theme.COLOR_ON_PRIMARY);
            statusBtn.setBackground(Theme.ripple(Theme.COLOR_PRIMARY, 16, act));
        }
        if (progressTv != null) {
            Models.LibraryEntry le = Store.getLibraryEntry(urlPath);
            if (le == null) { progressTv.setText(""); progressTv.setVisibility(View.GONE); }
            else {
                int total = le.totalEpisodesKnown;
                if (total <= 0 && info != null && info.episodeList != null) total = info.episodeList.size();
                StringBuilder sb = new StringBuilder();
                sb.append("Просмотрено серий: ").append(le.watchedCount);
                int announcedTotal = 0;
                try { if (info != null) { String et = info.episodesTotal(); if (et != null) { java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(et); if (m.find()) announcedTotal = Integer.parseInt(m.group(1)); } } } catch (Throwable ignored) {}
                if (total > 0) {
                    sb.append(" из ").append(total);
                    if (announcedTotal > 0 && announcedTotal != total) {
                        sb.append(" доступных (всего по анонсу: ").append(announcedTotal).append(")");
                    }
                    sb.append(" (").append(le.progressPercent()).append("%)");
                } else if (announcedTotal > 0) {
                    sb.append(" (всего по анонсу: ").append(announcedTotal).append(")");
                }
                if (le.lastEpLabel != null && !le.lastEpLabel.isEmpty()) sb.append(" · Последняя: ").append(le.lastEpLabel);
                if (le.rating > 0) sb.append(" · Оценка: ").append(le.rating).append("/10");
                progressTv.setText(sb.toString());
                progressTv.setVisibility(View.VISIBLE);
            }
        }
        if (conflictTv != null) {
            final StoreFacade.ConflictInfo conflict = StoreFacade.conflictForUrl(
                    act.getSharedPreferences("maw_prefs", android.content.Context.MODE_PRIVATE), urlPath);
            conflictTv.setVisibility(conflict == null ? View.GONE : View.VISIBLE);
            if (conflict != null) {
                conflictTv.setText("Конфликт прогресса: " + conflict.episodeLabel
                        + " — нажмите для разрешения");
            }
        }
        if (notifyTv != null) {
            String curSt = Store.getWatchStatus(urlPath);
            if (curSt == null || curSt.isEmpty()) {
                notifyTv.setVisibility(View.GONE);
            } else {
                boolean muted = Store.isNotifyMuted(urlPath);
                boolean watching = Models.WatchStatus.WATCHING.equals(curSt);
                if (muted) {
                    notifyTv.setText("🔕 Уведомления о новых сериях: выключены (нажмите, чтобы включить)");
                    notifyTv.setTextColor(Theme.COLOR_ON_SURFACE_VARIANT);
                } else if (watching) {
                    notifyTv.setText("🔔 Уведомления о новых сериях: включены (нажмите, чтобы отключить)");
                    notifyTv.setTextColor(Theme.COLOR_PRIMARY);
                } else {
                    notifyTv.setText("🔔 Уведомления о новых сериях включены, но приходят только для статуса «Смотрю»");
                    notifyTv.setTextColor(Theme.COLOR_ON_SURFACE_VARIANT);
                }
                notifyTv.setVisibility(View.VISIBLE);
                notifyTv.setContentDescription(notifyTv.getText());
            }
        }
    }

    private void showStatusDialog() {
        if (info == null) return;
        final String[] vals = Models.WatchStatus.values();
        final String[] labels = Models.WatchStatus.labels();
        String cur = Store.getWatchStatus(urlPath);
        int checked = 5;
        for (int i = 0; i < vals.length; i++) if (vals[i].equals(cur)) { checked = i; break; }
        Theme.dialogBuilder(act)
                .setTitle("Статус просмотра")
                .setSingleChoiceItems(labels, checked, (d, w) -> {
                    Store.setWatchStatus(info, vals[w]);
                    if (Models.WatchStatus.WATCHING.equals(vals[w]) || Models.WatchStatus.PLANNED.equals(vals[w])
                            || Models.WatchStatus.COMPLETED.equals(vals[w]) || Models.WatchStatus.ON_HOLD.equals(vals[w])
                            || Models.WatchStatus.DROPPED.equals(vals[w])) {
                        // ensure in library
                    }
                    updateStatusUi();
                    Ui.toast(act, "Статус: " + Models.WatchStatus.label(vals[w]));
                    d.dismiss();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showConflictDialog() {
        final StoreFacade.ConflictInfo conflict = StoreFacade.conflictForUrl(
                act.getSharedPreferences("maw_prefs", android.content.Context.MODE_PRIVATE), urlPath);
        if (conflict == null) return;
        ConflictDialog.show(act, new SharedPreferencesPrefStore(
                act.getSharedPreferences("maw_prefs", android.content.Context.MODE_PRIVATE)),
                conflict, new Runnable() {
                    @Override public void run() { rerender(); }
                });
    }

    private void syncProgress(Models.TitleInfo target, String sid) {
        if (target == null) return;
        if (target.url == null || target.url.isEmpty()) target.url = urlPath;
        if (target.source == null || target.source.isEmpty()) target.source = Source.idForUrl(urlPath);
        ProgressSynchronizer.syncPlayer(new SharedPreferencesPrefStore(
                act.getSharedPreferences("maw_prefs", android.content.Context.MODE_PRIVATE)), target, sid);
    }

    private void syncAllProgress() {
        ProgressSynchronizer.start(new SharedPreferencesPrefStore(
                act.getSharedPreferences("maw_prefs", android.content.Context.MODE_PRIVATE)));
    }

    private void toggleEpisodeWatched(int idx) {
        if (info == null || idx < 0 || idx >= info.episodeList.size()) return;
        updateEpisodesWatched(idx, idx, null, true, false, null);
    }

    /** Run watched-state storage and synchronization off the UI thread. */
    private void updateEpisodesWatched(final int fromIndex, final int toIndex,
            final Boolean watched, final boolean ensureWatching, final boolean syncAll,
            final String message) {
        if (info == null || watchedUpdateRunning || info.episodeList == null) return;
        final Models.TitleInfo target = info;
        final int from = Math.max(0, fromIndex);
        final int to = Math.min(toIndex, target.episodeList.size() - 1);
        if (from > to) return;
        watchedUpdateRunning = true;
        Repo.bg(new Runnable() {
            @Override public void run() {
                final boolean[] newWatched = new boolean[1];
                try {
                    final android.content.SharedPreferences prefs = act.getSharedPreferences(
                            "maw_prefs", android.content.Context.MODE_PRIVATE);
                    if (watched == null) {
                        if (from != to) throw new IllegalArgumentException("Toggle requires one episode");
                        Models.Episode ep = target.episodeList.get(from);
                        Models.LibraryEntry le = Store.getLibraryEntry(target.url);
                        boolean current = le != null && le.isWatched(ep.sid, from);
                        if (!current && le == null) {
                            current = StoreFacade.isEpisodeWatched(prefs, target.url, ep.sid, from);
                        }
                        newWatched[0] = !current;
                        Store.markEpisodeWatched(target, ep.sid, from, newWatched[0]);
                    } else {
                        newWatched[0] = watched.booleanValue();
                        if (from == to) {
                            Models.Episode ep = target.episodeList.get(from);
                            Store.markEpisodeWatched(target, ep.sid, from, newWatched[0]);
                        } else {
                            Store.markEpisodesWatched(target, from, to, newWatched[0]);
                        }
                    }
                    if (!syncAll) {
                        Models.Episode ep = target.episodeList.get(from);
                        syncProgress(target, ep.sid);
                    }
                    if (ensureWatching && newWatched[0]) {
                        String st = Store.getWatchStatus(target.url);
                        if (st == null || st.isEmpty()) {
                            Store.setWatchStatus(target, Models.WatchStatus.WATCHING);
                        }
                    }
                    if (syncAll) syncAllProgress();
                    Repo.ui(new Runnable() {
                        @Override public void run() {
                            watchedUpdateRunning = false;
                            if (info != target) return;
                            if (message != null) {
                                Ui.toast(act, message);
                            } else {
                                Ui.toast(act, newWatched[0]
                                        ? "Серия отмечена просмотренной"
                                        : "Серия отмечена как непросмотренная");
                            }
                            rerender();
                            updateStatusUi();
                        }
                    });
                } catch (final Exception e) {
                    Repo.ui(new Runnable() {
                        @Override public void run() {
                            watchedUpdateRunning = false;
                            if (info == target) Ui.toast(act, "Не удалось обновить отметки серий");
                        }
                    });
                }
            }
        });
    }

    private void showRatingDialog() {
        if (info == null) return;
        final String[] labels = {"Без оценки","1","2","3","4","5","6","7","8","9","10"};
        Models.LibraryEntry le = Store.getLibraryEntry(urlPath);
        int cur = le == null ? 0 : le.rating;
        int checked = Math.max(0, Math.min(10, cur));
        Theme.dialogBuilder(act)
                .setTitle("Оценка")
                .setSingleChoiceItems(labels, checked, (d,w) -> {
                    Store.setRating(info, w);
                    updateStatusUi();
                    Ui.toast(act, w == 0 ? "Оценка снята" : "Оценка: " + w + "/10");
                    d.dismiss();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showEpisodeActions() {
        if (info == null || info.episodeList == null || info.episodeList.isEmpty()) return;
        final String[] opts = {"Отметить все просмотренными", "Сбросить отметки", "Отметить до текущей серии", "Отмена"};
        Theme.dialogBuilder(act)
                .setTitle("Эпизоды")
                .setItems(opts, (d,w) -> {
                    if (w == 0) {
                        Store.markAllEpisodesWatched(info, true);
                        String st = Store.getWatchStatus(urlPath);
                        if (st == null || st.isEmpty()) Store.setWatchStatus(info, Models.WatchStatus.WATCHING);
                        Ui.toast(act, "Все серии отмечены просмотренными");
                        syncAllProgress();
                        rerender();
                    } else if (w == 1) {
                        Store.markAllEpisodesWatched(info, false);
                        Ui.toast(act, "Отметки серий сброшены");
                        syncAllProgress();
                        rerender();
                    } else if (w == 2) {
                        int upto = -1;
                        Models.HistoryEntry h = Store.findHistory(urlPath);
                        if (h != null && h.sid != null) upto = info.episodeIndexBySid(h.sid);
                        if (upto < 0) { Ui.toast(act, "Сначала откройте серию"); return; }
                        for (int i=0;i<=upto && i<info.episodeList.size();i++) {
                            Models.Episode ep = info.episodeList.get(i);
                            Store.markEpisodeWatched(info, ep.sid, i, true);
                        }
                        String st = Store.getWatchStatus(urlPath);
                        if (st == null || st.isEmpty()) Store.setWatchStatus(info, Models.WatchStatus.WATCHING);
                        Ui.toast(act, "Отмечены серии до текущей");
                        syncAllProgress();
                        rerender();
                    }
                })
                .show();
    }

    private void rerender() {
        if (info == null) return;
        hist = Store.findHistory(urlPath);
        renderBody(false);
    }

    // ------------------------------------------------------------- downloads

    private void showDownloadDialog() {
        if (info == null) return;
        if (info.episodeList == null || info.episodeList.isEmpty()) {
            Ui.toast(act, "У этого тайтла нет серий для скачивания");
            return;
        }
        final String[] opts = {"Скачать текущую серию", "Скачать весь тайтл", "Отмена"};
        Theme.dialogBuilder(act)
                .setTitle("Скачать")
                .setItems(opts, (d, w) -> {
                    if (w == 0) downloadSingleEpisode();
                    else if (w == 1) downloadWholeTitle();
                    else d.dismiss();
                })
                .show();
    }

    private void downloadSingleEpisode() {
        if (info == null) return;
        Models.Episode target = null;
        int idx = -1;
        if (hist != null && hist.sid != null && !hist.sid.isEmpty()) {
            idx = info.episodeIndexBySid(hist.sid);
            if (idx >= 0) target = info.episodeList.get(idx);
        }
        if (target == null && !info.episodeList.isEmpty()) {
            target = info.episodeList.get(0);
            idx = 0;
        }
        final boolean alt = Source.isAlt(Source.idForUrl(urlPath));
        if (target == null || idx < 0) {
            if (alt) {
                // no episode list but alt player may still have a direct/embed URL
                downloadAltEpisode(null, -1, "Видео");
                return;
            }
            Ui.toast(act, "Не удалось определить серию для скачивания");
            return;
        }
        final Models.Episode t = target;
        final int i = idx;
        if (DownloadQueue.fileDone(act, info.url, info.title, i + 1)) { Ui.toast(act, "Серия уже загружена"); return; }

        if (alt) {
            downloadAltEpisode(t, i, t.label == null || t.label.isEmpty() ? ("Серия " + (i + 1)) : t.label);
            return;
        }

        final String sid = t.sid;
        DownloadUtil.linkFor(sid, new Repo.Cb<String>() {
            @Override public void ok(String url, boolean stale) {
                if (url == null || url.isEmpty()) { Ui.toast(act, "Ссылка на скачивание недоступна"); return; }
                if (DownloadQueue.fileDone(act, info.url, info.title, i + 1)) { Ui.toast(act, "Серия уже загружена"); return; }
                DownloadQueue.get(act).enqueue(info, t, url);
                Ui.toast(act, "Загрузка серии добавлена");
            }
            @Override public void fail(String message) { Ui.toast(act, "Не удалось получить ссылку: " + message); }
        });
    }

    private void downloadAltEpisode(final Models.Episode ep, final int idx, final String label) {
        if (info == null) return;
        final Models.Player chosen = resolveSelectedPlayer();
        if (chosen == null) { Ui.toast(act, "Сначала выберите плеер"); return; }
        Ui.toast(act, "Ищем прямую ссылку для скачивания…");
        resolveAltEpisodeWebUrl(chosen, idx, new Repo.Cb<String>() {
            @Override public void ok(String webUrl, boolean stale) {
                String w = webUrl == null ? "" : webUrl.trim();
                if (w.isEmpty()) w = chosen.url == null ? "" : chosen.url.trim();
                if (w.isEmpty()) { Ui.toast(act, "У выбранного плеера нет ссылки для скачивания"); return; }
                final String embed = Source.resolve(Source.baseFor(Source.idForUrl(urlPath)), w);
                DownloadUtil.resolveDirectMediaUrl(urlPath, embed, new Repo.Cb<String>() {
                    @Override public void ok(String directUrl, boolean stale2) {
                        if (directUrl == null || directUrl.isEmpty()) {
                            Ui.toast(act, "Прямая ссылка не найдена. Попробуйте другой плеер/перевод.");
                            return;
                        }
                        if (directUrl.toLowerCase(java.util.Locale.US).contains(".m3u8")) {
                            Ui.toast(act, "Найдена HLS (m3u8) ссылка: может сохраниться только плейлист, не полноценное видео.");
                        }
                        final int epIndex = idx >= 0 ? idx : 0;
                        final Models.Episode useEp = ep != null ? ep : new Models.Episode("alt_" + epIndex, label);
                        final Models.TitleInfo useInfo;
                        if (ep != null && idx >= 0 && info.episodeIndexBySid(useEp.sid) >= 0) {
                            useInfo = info;
                        } else {
                            // alt case with no episode list: build temp info so DownloadQueue can index it
                            Models.TitleInfo tmp = new Models.TitleInfo();
                            tmp.url = info.url;
                            tmp.title = info.title;
                            tmp.poster = info.poster;
                            tmp.source = info.source;
                            for (int k = 0; k <= epIndex; k++) {
                                if (k == epIndex) tmp.episodeList.add(useEp);
                                else tmp.episodeList.add(new Models.Episode("alt_" + k, "Серия " + (k + 1)));
                            }
                            useInfo = tmp;
                        }
                        if (DownloadQueue.fileDone(act, useInfo.url, useInfo.title, epIndex + 1)) { Ui.toast(act, "Серия уже загружена"); return; }
                        DownloadQueue.get(act).enqueue(useInfo, useEp, directUrl);
                        Ui.toast(act, "Загрузка добавлена: " + label);
                    }
                    @Override public void fail(String message) {
                        Ui.toast(act, message == null || message.isEmpty() ? "Не удалось извлечь прямую ссылку" : message);
                    }
                });
            }
            @Override public void fail(String message) {
                Ui.toast(act, "Не удалось подготовить плеер для скачивания: " + (message == null ? "" : message));
            }
        });
    }

    private void downloadWholeTitle() {
        if (info == null || info.episodeList == null) return;
        final List<Models.Episode> candidates = new ArrayList<>();
        for (Models.Episode ep : info.episodeList) {
            if (ep == null || ep.sid == null || ep.sid.isEmpty()) continue;
            int epIdx = info.episodeIndexBySid(ep.sid);
            int fileIdx = epIdx >= 0 ? epIdx + 1 : -1;
            if (fileIdx < 0) continue;
            if (DownloadQueue.fileDone(act, info.url, info.title, fileIdx)) continue;
            boolean queued = false;
            for (DownloadItem it : DownloadQueue.get(act).snapshot()) {
                if (it.titleKey.equals(info.url) && it.epIndex == fileIdx
                        && (it.state == DownloadItem.WAITING || it.state == DownloadItem.DOWNLOADING || it.state == DownloadItem.PAUSED || it.state == DownloadItem.FINISHED)) {
                    queued = true; break;
                }
            }
            if (!queued) candidates.add(ep);
        }
        if (candidates.isEmpty()) {
            Ui.toast(act, "Все доступные серии уже загружены или в очереди");
            return;
        }
        final boolean alt = Source.isAlt(Source.idForUrl(urlPath));
        if (alt) {
            downloadWholeTitleAlt(candidates);
            return;
        }
        final List<String> sids = new ArrayList<>();
        for (Models.Episode ep : candidates) sids.add(ep.sid);
        Ui.toast(act, "Проверяем доступные серии...");
        DownloadUtil.linksFor(sids, new Repo.Cb<List<String>>() {
            @Override public void ok(List<String> urls, boolean stale) {
                final List<Models.Episode> avail = new ArrayList<>();
                final List<String> availUrls = new ArrayList<>();
                for (int i = 0; i < urls.size() && i < candidates.size(); i++) {
                    if (urls.get(i) != null) { avail.add(candidates.get(i)); availUrls.add(urls.get(i)); }
                }
                if (avail.isEmpty()) {
                    Ui.toast(act, "Для этого тайтла нет доступных серий для скачивания");
                    return;
                }
                int n = avail.size();
                String msg = "Будет загружено " + n + " " + (n == 1 ? "серия" : (n < 5 ? "серии" : "серий")) + ". Продолжить?";
                Ui.confirm(act, "Скачать весь тайтл", msg, "Продолжить", new Runnable() {
                    @Override public void run() {
                        int added = 0;
                        for (int i = 0; i < avail.size(); i++) {
                            DownloadQueue.get(act).enqueue(info, avail.get(i), availUrls.get(i));
                            added++;
                        }
                        Ui.toast(act, added > 0 ? "Добавлено в очередь: " + added : "Нечего добавлять");
                    }
                });
            }
            @Override public void fail(String message) {
                Ui.toast(act, "Не удалось получить ссылки: " + message);
            }
        });
    }

    private void downloadWholeTitleAlt(final List<Models.Episode> candidates) {
        final Models.Player chosen = resolveSelectedPlayer();
        if (chosen == null) { Ui.toast(act, "Сначала выберите плеер"); return; }
        final int total = candidates.size();
        final String msg = "Для alt-источника ссылки будут извлекаться по одной (best-effort). "
                + "Будет проверено " + total + " " + (total == 1 ? "серия" : (total < 5 ? "серии" : "серий")) + ". "
                + "Некоторые плееры (например Kodik) могут не дать прямую ссылку. Продолжить?";
        Ui.confirm(act, "Скачать серии (alt)", msg, "Продолжить", new Runnable() {
            @Override public void run() {
                Ui.toast(act, "Ищем прямые ссылки… Это может занять время.");
                resolveAltDownloadsSequential(candidates, chosen, 0, new ArrayList<Models.Episode>(), new ArrayList<String>());
            }
        });
    }

    private void resolveAltDownloadsSequential(final List<Models.Episode> candidates, final Models.Player chosen,
                                               final int pos, final List<Models.Episode> availEps, final List<String> availUrls) {
        if (pos >= candidates.size()) {
            if (availEps.isEmpty()) {
                Ui.toast(act, "Не удалось извлечь прямые ссылки. Попробуйте другой плеер/перевод.");
                return;
            }
            int added = 0;
            for (int i = 0; i < availEps.size(); i++) {
                DownloadQueue.get(act).enqueue(info, availEps.get(i), availUrls.get(i));
                added++;
            }
            final int addedFinal = added;
            final int skipped = candidates.size() - availEps.size();
            String m = "Добавлено в очередь: " + addedFinal;
            if (skipped > 0) m += ". Не удалось извлечь: " + skipped;
            Ui.toast(act, m);
            return;
        }
        final Models.Episode ep = candidates.get(pos);
        final int idx = info.episodeIndexBySid(ep.sid);
        resolveAltEpisodeWebUrl(chosen, idx, new Repo.Cb<String>() {
            @Override public void ok(String webUrl, boolean stale) {
                String w = webUrl == null ? "" : webUrl.trim();
                if (w.isEmpty()) w = chosen.url == null ? "" : chosen.url.trim();
                if (w.isEmpty()) {
                    resolveAltDownloadsSequential(candidates, chosen, pos + 1, availEps, availUrls);
                    return;
                }
                final String embed = Source.resolve(Source.baseFor(Source.idForUrl(urlPath)), w);
                DownloadUtil.resolveDirectMediaUrl(urlPath, embed, new Repo.Cb<String>() {
                    @Override public void ok(String directUrl, boolean stale2) {
                        if (directUrl != null && !directUrl.isEmpty()) {
                            availEps.add(ep);
                            availUrls.add(directUrl);
                        }
                        resolveAltDownloadsSequential(candidates, chosen, pos + 1, availEps, availUrls);
                    }
                    @Override public void fail(String message) {
                        resolveAltDownloadsSequential(candidates, chosen, pos + 1, availEps, availUrls);
                    }
                });
            }
            @Override public void fail(String message) {
                resolveAltDownloadsSequential(candidates, chosen, pos + 1, availEps, availUrls);
            }
        });
    }
}
