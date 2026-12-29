package com.myanimeworld.app;

import com.myanimeworld.app.ui.Theme;

import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.home.HomeContent;
import com.myanimeworld.app.home.HomeContentProvider;
import com.myanimeworld.app.home.HomeScreenData;
import com.myanimeworld.app.home.Recommendation;
import com.myanimeworld.app.home.RecommendationEngine;
import com.myanimeworld.app.storage.PrefStore;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;
import com.myanimeworld.app.winter.GarlandView;
import com.myanimeworld.app.winter.NewYearTreeView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Home tab: latest releases (day/week/month), recommendations, compilations. */
public class HomeScreen extends BaseScreen {
    private static final String[] DATES = {"week", "day", "month"};
    private static final String[] DATE_LABELS = {"За неделю", "Сегодня", "За месяц"};

    private final View[] tabViews = new View[DATES.length];
    private int dateIdx = 0;
    private int reqSeq = 0;
    private boolean releasesLoaded = false;
    private boolean homeLoaded = false;
    private int visibleCount = 12;
    private List<Models.Anime> currentList = new ArrayList<>();

    private FrameLayout releasesContainer;
    private LinearLayout releasesHeader;
    private LinearLayout recSection;
    private LinearLayout recRow;
    private LinearLayout recLibSection;
    private LinearLayout recLibRow;
    private LinearLayout compSection;
    private LinearLayout compRow;
    private TextView homeStatus;
    private LinearLayout continueSection;
    private LinearLayout continueRow;
    private LinearLayout sourceRow;
    private HorizontalScrollView chipsScroll;
    private String lastSource = "";
    private LinearLayout newEpisodesSection;
    private LinearLayout newEpisodesRow;
    private LinearLayout recentSection;
    private LinearLayout recentRow;
    private TextView personalEmpty;
    private TextView personalError;
    private List<Models.Anime> popular = new ArrayList<Models.Anime>();
    private int personalReqSeq = 0;
    private HomeScreenData personalData;

    public HomeScreen(MainActivity act) {
        super(act);
    }

    @Override protected View build() {
        ScrollView sv = new ScrollView(act);
        sv.setBackgroundColor(Theme.COLOR_BG);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = Theme.linear(act, LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, Theme.dp(act, 24));
        sv.addView(col, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // compact header: brand + primary actions only
        final boolean winterDecor = Theme.isWinterMode();
        LinearLayout header = Theme.linear(act, LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, Theme.SPACING_MD),
                Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_XS));
        if (winterDecor) {
            NewYearTreeView miniTree = new NewYearTreeView(act);
            LinearLayout.LayoutParams treeLp = new LinearLayout.LayoutParams(
                    Theme.dp(act, 20), Theme.dp(act, 25));
            treeLp.rightMargin = Theme.dp(act, 5);
            header.addView(miniTree, treeLp);
        }
        TextView h1 = Theme.title(act, "", Theme.TEXT_TITLE_EXTRA_LARGE);
        SpannableString ss = new SpannableString("AniWorld");
        ss.setSpan(new ForegroundColorSpan(Theme.COLOR_ON_BG), 0, 3, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ss.setSpan(new ForegroundColorSpan(Theme.COLOR_PRIMARY), 3, ss.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        h1.setText(ss);
        header.addView(h1, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView calendar = Theme.icon(act, R.drawable.ic_calendar, Theme.COLOR_ON_BG, 22);
        calendar.setPadding(Theme.dp(act, 11), Theme.dp(act, 11), Theme.dp(act, 11), Theme.dp(act, 11));
        calendar.setBackground(Theme.ripple(Theme.COLOR_SURFACE_2, 50, act));
        calendar.setContentDescription("Открыть расписание");
        calendar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { act.openSchedule(); }
        });
        LinearLayout.LayoutParams calLp = new LinearLayout.LayoutParams(Theme.dp(act, 44), Theme.dp(act, 44));
        calLp.rightMargin = Theme.dp(act, Theme.SPACING_XS);
        header.addView(calendar, calLp);
        ImageView search = Theme.icon(act, R.drawable.ic_search, Theme.COLOR_ON_PRIMARY, 22);
        search.setPadding(Theme.dp(act, 11), Theme.dp(act, 11), Theme.dp(act, 11), Theme.dp(act, 11));
        search.setBackground(Theme.ripple(Theme.COLOR_PRIMARY, 50, act));
        search.setContentDescription("Открыть поиск");
        search.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { act.openSearch(); }
        });
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(Theme.dp(act, 44), Theme.dp(act, 44));
        searchLp.rightMargin = Theme.dp(act, Theme.SPACING_SM);
        header.addView(search, searchLp);
        col.addView(header);

        if (winterDecor) {
            GarlandView garland = new GarlandView(act);
            LinearLayout.LayoutParams garlandLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(act, 22));
            garlandLp.leftMargin = Theme.dp(act, Theme.SPACING_LG);
            garlandLp.rightMargin = Theme.dp(act, Theme.SPACING_LG);
            garlandLp.bottomMargin = Theme.dp(act, 2);
            col.addView(garland, garlandLp);
        }

        // source selector (also used by search)
        HorizontalScrollView srcScroll = new HorizontalScrollView(act);
        srcScroll.setHorizontalScrollBarEnabled(false);
        sourceRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        sourceRow.setPadding(Theme.dp(act, 16), Theme.dp(act, 0), Theme.dp(act, 16), Theme.dp(act, 6));
        srcScroll.addView(sourceRow);
        col.addView(srcScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rebuildSourceRow(sourceRow);

        // continue watching
        continueSection = Theme.linear(act, LinearLayout.VERTICAL);
        continueSection.setVisibility(View.GONE);
        continueSection.addView(Theme.sectionHeader(act, "Продолжить просмотр", null, null));
        HorizontalScrollView cwScroll = new HorizontalScrollView(act);
        cwScroll.setHorizontalScrollBarEnabled(false);
        cwScroll.setClipToPadding(false);
        continueRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        continueRow.setPadding(Theme.dp(act, 16), 0, Theme.dp(act, 8), Theme.dp(act, 8));
        cwScroll.addView(continueRow);
        continueSection.addView(cwScroll);
        col.addView(continueSection);

        LinearLayout[] newEpisodes = addItemSection(col, "Новые серии");
        newEpisodesSection = newEpisodes[0];
        newEpisodesRow = newEpisodes[1];

        LinearLayout[] recent = addItemSection(col, "Недавно просмотренное");
        recentSection = recent[0];
        recentRow = recent[1];

        // releases title
        releasesHeader = Theme.sectionHeader(act, "Последние обновления", "Расписание", new View.OnClickListener() {
            @Override public void onClick(View v) { act.openSchedule(); }
        });
        releasesHeader.setVisibility(View.GONE);
        col.addView(releasesHeader);

        // release period chips (Animakima date filter; not meaningful for pure AnimeGO/AnimeFox)
        chipsScroll = new HorizontalScrollView(act);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = Theme.linear(act, LinearLayout.HORIZONTAL);
        chips.setPadding(Theme.dp(act, 16), 0, Theme.dp(act, 16), Theme.dp(act, 6));
        for (int i = 0; i < DATES.length; i++) {
            final int idx = i;
            TextView chip = Theme.chip(act, DATE_LABELS[i], i == dateIdx);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = Theme.dp(act, 8);
            chips.addView(chip, clp);
            tabViews[i] = chip;
            chip.setContentDescription(chip.getText());
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selectDate(idx); }
            });
        }
        chipsScroll.addView(chips);
        col.addView(chipsScroll);
        updateDateChipsVisibility();

        releasesContainer = new FrameLayout(act);
        col.addView(releasesContainer, Theme.match());

        // recommendations
        recSection = Theme.linear(act, LinearLayout.VERTICAL);
        recSection.setVisibility(View.GONE);
        recSection.addView(Theme.sectionHeader(act, "Советуем посмотреть", null, null));
        HorizontalScrollView recScroll = new HorizontalScrollView(act);
        recScroll.setHorizontalScrollBarEnabled(false);
        recScroll.setClipToPadding(false);
        recRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        recRow.setPadding(Theme.dp(act, 16), 0, Theme.dp(act, 8), Theme.dp(act, 8));
        recScroll.addView(recRow);
        recSection.addView(recScroll);
        col.addView(recSection);

        // personalized recommendations from local data
        recLibSection = Theme.linear(act, LinearLayout.VERTICAL);
        recLibSection.setVisibility(View.GONE);
        recLibSection.addView(Theme.sectionHeader(act, "Рекомендации для вас", null, null));
        HorizontalScrollView recLibScroll = new HorizontalScrollView(act);
        recLibScroll.setHorizontalScrollBarEnabled(false);
        recLibScroll.setClipToPadding(false);
        recLibRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        recLibRow.setPadding(Theme.dp(act, 16), 0, Theme.dp(act, 16), Theme.dp(act, 8));
        recLibScroll.addView(recLibRow);
        recLibSection.addView(recLibScroll);
        col.addView(recLibSection);

        // compilations
        compSection = Theme.linear(act, LinearLayout.VERTICAL);
        compSection.setVisibility(View.GONE);
        compSection.addView(Theme.sectionHeader(act, "Популярные подборки", null, null));
        HorizontalScrollView compScroll = new HorizontalScrollView(act);
        compScroll.setHorizontalScrollBarEnabled(false);
        compScroll.setClipToPadding(false);
        compRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        compRow.setPadding(Theme.dp(act, 16), 0, Theme.dp(act, 8), Theme.dp(act, 8));
        compScroll.addView(compRow);
        compSection.addView(compScroll);
        col.addView(compSection);

        homeStatus = Theme.noticeCard(act, "", false);
        homeStatus.setVisibility(View.GONE);
        homeStatus.setContentDescription("Повторить загрузку домашней подборки");
        homeStatus.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { loadHome(false); }
        });
        col.addView(homeStatus, Theme.noticeLp(act, Theme.SPACING_SM));

        personalEmpty = Theme.noticeCard(act, "Личная подборка пока пуста", false);
        personalEmpty.setVisibility(View.GONE);
        col.addView(personalEmpty, Theme.noticeLp(act, Theme.SPACING_SM));

        personalError = Theme.noticeCard(act,
                "Не удалось загрузить личные секции. Нажмите, чтобы повторить", true);
        personalError.setVisibility(View.GONE);
        personalError.setContentDescription("Повторить загрузку личных подборок");
        personalError.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { loadPersonalData(); }
        });
        col.addView(personalError, Theme.noticeLp(act, Theme.SPACING_SM));

        TextView footer = Theme.text(act, "Контент предоставлен сайтом animakima.ru\nПриложение не содержит видеоматериалов", Theme.TEXT_CAPTION, Theme.COLOR_ON_SURFACE_DISABLED, false);
        footer.setGravity(Gravity.CENTER);
        footer.setLineSpacing(Theme.dp(act, 2), 1.1f);
        footer.setPadding(Theme.dp(act, 16), Theme.dp(act, 20), Theme.dp(act, 16), 0);
        col.addView(footer);
        return sv;
    }

    private LinearLayout[] addItemSection(LinearLayout parent, String title) {
        LinearLayout section = Theme.linear(act, LinearLayout.VERTICAL);
        section.setVisibility(View.GONE);
        section.addView(Theme.sectionHeader(act, title, null, null));
        HorizontalScrollView scroll = new HorizontalScrollView(act);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout row = Theme.linear(act, LinearLayout.HORIZONTAL);
        row.setPadding(Theme.dp(act, 16), 0, Theme.dp(act, 8), Theme.dp(act, 8));
        scroll.addView(row);
        section.addView(scroll);
        parent.addView(section);
        return new LinearLayout[]{section, row};
    }

    private void selectDate(int idx) {
        if (idx == dateIdx && releasesLoaded) return;
        dateIdx = idx;
        for (int i = 0; i < tabViews.length; i++) {
            TextView chip = (TextView) tabViews[i];
            Theme.setChipSelected(chip, i == dateIdx);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        loadReleases(false);
    }

    @Override public void onShow() {
        if (sourceRow != null) rebuildSourceRow(sourceRow);
        updateDateChipsVisibility();
        if (personalData != null) renderPersonalData(personalData);
        loadPersonalData();
        String src = Store.searchSource();
        boolean sourceChanged = (lastSource != null && !lastSource.isEmpty() && !lastSource.equals(src));
        if (sourceChanged) {
            lastSource = src;
            releasesLoaded = false;
            homeLoaded = false;
            visibleCount = 12;
        }
        if (!releasesLoaded) loadReleases(false);
        if (!homeLoaded) loadHome(false);
    }

    private boolean isHentaiUrl(String url) {
        if (url == null) return false;
        String u = url.toLowerCase();
        return u.contains("/hentai/") || u.contains("/3d-hentai/");
    }

    /** Load personal sections from storage/cache only; never request the catalog here. */
    private void loadPersonalData() {
        final int my = ++personalReqSeq;
        final SharedPreferences prefs = act.getSharedPreferences(
                "maw_prefs", android.content.Context.MODE_PRIVATE);
        final PrefStore store = new SharedPreferencesPrefStore(prefs);
        final boolean active = StoreFacade.active(prefs);
        final List<Models.Anime> popularSnapshot = new ArrayList<Models.Anime>(popular);
        Repo.bg(new Runnable() {
            @Override public void run() {
                try {
                    final HomeScreenData data;
                    if (active) {
                        StoreFacade.HomeSnapshot snapshot = StoreFacade.homeFrom(store);
                        HomeContentProvider provider = new HomeContentProvider(store,
                                Collections.<SourceTitleSnapshot>emptyList());
                        HomeContent content;
                        List<Models.LibraryEntry> library;
                        List<Models.HistoryEntry> history;
                        List<Models.Anime> favorites;
                        if (snapshot != null) {
                            content = provider.provide(snapshot);
                            library = snapshot.library;
                            history = snapshot.history;
                            favorites = snapshot.favorites;
                        } else {
                            content = provider.provide();
                            library = Collections.<Models.LibraryEntry>emptyList();
                            history = Collections.<Models.HistoryEntry>emptyList();
                            favorites = Collections.<Models.Anime>emptyList();
                        }
                        data = HomeScreenData.fromProvider(content,
                                recommendationInput(library, history, favorites, popularSnapshot));
                    } else {
                        List<Models.LibraryEntry> library = Store.library();
                        List<Models.HistoryEntry> history = Store.history();
                        List<Models.Anime> favorites = Store.favorites();
                        data = HomeScreenData.fromLegacy(library, history,
                                recommendationInput(library, history, favorites, popularSnapshot));
                    }
                    Repo.ui(new Runnable() {
                        @Override public void run() {
                            if (my != personalReqSeq) return;
                            personalData = data;
                            renderPersonalData(data);
                        }
                    });
                } catch (final Exception e) {
                    Repo.ui(new Runnable() {
                        @Override public void run() {
                            if (my == personalReqSeq) showPersonalError();
                        }
                    });
                }
            }
        });
    }

    /** Build bounded recommendation input from stored rows and existing title-cache metadata. */
    private RecommendationEngine.Input recommendationInput(List<Models.LibraryEntry> library,
            List<Models.HistoryEntry> history, List<Models.Anime> favorites,
            List<Models.Anime> popular) {
        RecommendationEngine.Input in = new RecommendationEngine.Input();
        if (library != null) in.library.addAll(library);
        if (history != null) in.history.addAll(history);
        if (favorites != null) in.favorites.addAll(favorites);

        Map<String, Models.Anime> unique = new LinkedHashMap<String, Models.Anime>();
        addUnique(unique, library);
        addUnique(unique, history);
        addUnique(unique, favorites);
        addUnique(unique, popular);
        List<Models.Anime> bounded = new ArrayList<Models.Anime>(unique.values());
        if (bounded.size() > 60) bounded = new ArrayList<Models.Anime>(bounded.subList(0, 60));

        Map<String, Models.TitleInfo> metadata = new LinkedHashMap<String, Models.TitleInfo>();
        for (Models.Anime anime : bounded) {
            if (anime == null || anime.url == null || anime.url.isEmpty()) continue;
            Models.TitleInfo cached = Repo.cachedTitle(anime.url);
            if (cached != null) metadata.put(anime.url, cached);
        }
        in.titleMetadata.addAll(metadata.values());
        for (Models.Anime anime : bounded) {
            Models.TitleInfo info = metadata.get(anime.url);
            in.candidates.add(info == null ? titleInfo(anime) : info);
        }
        if (popular != null) {
            int count = Math.min(18, popular.size());
            for (int i = 0; i < count; i++) {
                if (popular.get(i) != null) in.popular.add(popular.get(i));
            }
        }
        return in;
    }

    private static void addUnique(Map<String, Models.Anime> out,
                                  List<? extends Models.Anime> input) {
        if (input == null) return;
        for (Models.Anime anime : input) {
            if (anime == null || anime.url == null || anime.url.isEmpty()) continue;
            String source = anime.source == null || anime.source.isEmpty()
                    ? Source.idForUrl(anime.url) : anime.source;
            String key = source + "|" + anime.url;
            if (!out.containsKey(key)) out.put(key, anime);
        }
    }

    private static Models.TitleInfo titleInfo(Models.Anime anime) {
        Models.TitleInfo info = new Models.TitleInfo();
        if (anime == null) return info;
        info.url = anime.url;
        info.title = anime.title;
        info.poster = anime.poster;
        info.status = anime.status;
        info.season = anime.season;
        info.episodes = anime.episodes;
        info.country = anime.country;
        info.added = anime.added;
        info.aid = anime.aid;
        info.source = anime.source;
        info.year = anime.year;
        info.siteRating = anime.siteRating;
        if (anime instanceof Models.TitleInfo) {
            Models.TitleInfo source = (Models.TitleInfo) anime;
            if (source.genres != null) info.genres.addAll(source.genres);
            info.altNames = source.altNames;
            info.description = source.description;
            info.fullPoster = source.fullPoster;
        }
        return info;
    }

    private void renderPersonalData(HomeScreenData data) {
        if (data == null) return;
        if (personalError != null) {
            if (data.hasWarnings()) {
                personalError.setText("Не удалось загрузить личные секции: " + data.warningMessage());
                personalError.setVisibility(View.VISIBLE);
            } else {
                personalError.setVisibility(View.GONE);
            }
        }
        renderItems(continueSection, continueRow, data.continueWatching);
        renderItems(newEpisodesSection, newEpisodesRow, data.newEpisodes);
        renderRecommendations(data.recommendations);
        renderItems(recentSection, recentRow, data.recentWatched);
        if (personalEmpty != null) {
            personalEmpty.setVisibility(data.shouldShowEmptyState() ? View.VISIBLE : View.GONE);
        }
    }

    private void renderItems(LinearLayout section, LinearLayout row, List<HomeContent.Item> items) {
        if (section == null || row == null) return;
        row.removeAllViews();
        int count = 0;
        if (items != null) {
            for (HomeContent.Item item : items) {
                if (item == null || isHentaiUrl(item.url)) continue;
                HomeScreenData.NavTarget target = HomeScreenData.target(item);
                if (target.url.isEmpty()) continue;
                row.addView(personalItemCard(item, target),
                        new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT));
                if (++count >= 10) break;
            }
        }
        section.setVisibility(count == 0 ? View.GONE : View.VISIBLE);
    }

    private LinearLayout personalItemCard(final HomeContent.Item item,
                                          final HomeScreenData.NavTarget target) {
        int w = Theme.dp(act, 124);
        LinearLayout card = Theme.linear(act, LinearLayout.VERTICAL);
        card.setPadding(0, 0, Theme.dp(act, 10), 0);
        ImageView iv = new ImageView(act);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, 12, act));
        iv.setClipToOutline(true);
        ImageLoader.load(iv, item.poster, w);
        card.addView(iv, new LinearLayout.LayoutParams(w, Cards.posterHeight(w)));
        TextView title = Theme.text(act, item.title, 14, Theme.COLOR_ON_BG, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(w,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = Theme.dp(act, 7);
        card.addView(title, titleLp);
        String sub = item.episodeLabel == null || item.episodeLabel.isEmpty()
                ? Models.WatchStatus.label(item.watchStatus) : item.episodeLabel;
        if (item.progressKnown && item.positionMs > 0) sub += " · " + Ui.formatTime(item.positionMs);
        TextView subtitle = Theme.text(act, sub, 12, Theme.COLOR_ON_SURFACE_VARIANT, false);
        subtitle.setMaxLines(1);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Theme.dp(act, 2);
        card.addView(subtitle, subLp);
        card.setContentDescription(item.title);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (target.useByUrl) act.openTitleByUrl(target.url);
                else act.openTitle(target.url, target.title, target.poster,
                        target.statusHint, target.episodesHint);
            }
        });
        return card;
    }

    private void renderRecommendations(List<Recommendation> recommendations) {
        if (recLibSection == null || recLibRow == null) return;
        recLibRow.removeAllViews();
        int count = 0;
        if (recommendations != null) {
            int w = Theme.dp(act, 124);
            for (Recommendation recommendation : recommendations) {
                if (recommendation == null || recommendation.anime == null
                        || isHentaiUrl(recommendation.anime.url)) continue;
                final HomeScreenData.NavTarget target = HomeScreenData.target(recommendation);
                if (target.url.isEmpty()) continue;
                LinearLayout card = Cards.carouselAnimeCard(act, recommendation.anime, w,
                        new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                act.openTitle(target.url, target.title, target.poster,
                                        target.statusHint, target.episodesHint);
                            }
                        });
                if (recommendation.reason != null && !recommendation.reason.isEmpty()) {
                    TextView reason = Theme.text(act, recommendation.reason, 12, Theme.COLOR_PRIMARY, false);
                    reason.setMaxLines(2);
                    reason.setEllipsize(TextUtils.TruncateAt.END);
                    LinearLayout.LayoutParams reasonLp = new LinearLayout.LayoutParams(w,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    reasonLp.topMargin = Theme.dp(act, 4);
                    card.addView(reason, reasonLp);
                }
                recLibRow.addView(card, new LinearLayout.LayoutParams(w,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                if (++count >= 10) break;
            }
        }
        recLibSection.setVisibility(count == 0 ? View.GONE : View.VISIBLE);
    }

    private void showPersonalError() {
        if (personalError != null) {
            personalError.setText("Не удалось загрузить личные секции. Нажмите, чтобы повторить");
            personalError.setVisibility(View.VISIBLE);
        }
        if (personalEmpty != null) personalEmpty.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------- releases

    private void loadReleases(boolean force) {
        final int my = ++reqSeq;
        releasesContainer.removeAllViews();
        boolean firstLoad = !releasesLoaded;
        if (releasesHeader != null) releasesHeader.setVisibility(firstLoad ? View.GONE : View.VISIBLE);
        if (sourceRow != null && sourceRow.getParent() instanceof View) ((View) sourceRow.getParent()).setVisibility(firstLoad ? View.GONE : View.VISIBLE);
        releasesContainer.addView(Theme.loadingView(act, "Загружаем обновления…", firstLoad));
        final String src = Store.searchSource();
        lastSource = src;
        if (Source.ANIMAKIMA.equals(src)) {
            Repo.releases(DATES[dateIdx], force, new Repo.Cb<List<Models.Anime>>() {
                @Override public void ok(List<Models.Anime> value, boolean stale) {
                    if (my != reqSeq) return;
                    currentList = value == null ? new ArrayList<Models.Anime>() : new ArrayList<Models.Anime>(value);
                    releasesLoaded = true;
                    renderReleases(stale);
                }
                @Override public void fail(String message) {
                    if (my != reqSeq) return;
                    releasesContainer.removeAllViews();
                    if (releasesHeader != null) releasesHeader.setVisibility(View.VISIBLE);
                    if (sourceRow != null && sourceRow.getParent() instanceof View) ((View) sourceRow.getParent()).setVisibility(View.VISIBLE);
                    releasesContainer.addView(Theme.errorState(act, message, new View.OnClickListener() {
                        @Override public void onClick(View v) { loadReleases(true); }
                    }));
                }
            });
            return;
        }
        if (Source.ALL.equals(src)) {
            final java.util.concurrent.atomic.AtomicInteger left = new java.util.concurrent.atomic.AtomicInteger(3);
            final java.util.ArrayList<Models.Anime> aList = new java.util.ArrayList<Models.Anime>();
            final java.util.ArrayList<Models.Anime> goList = new java.util.ArrayList<Models.Anime>();
            final java.util.ArrayList<Models.Anime> foxList = new java.util.ArrayList<Models.Anime>();
            final java.util.ArrayList<String> errs = new java.util.ArrayList<String>();
            final Runnable finish = new Runnable() {
                @Override public void run() {
                    if (my != reqSeq) return;
                    ArrayList<Models.Anime> merged = new ArrayList<Models.Anime>();
                    // interleave: one from each source per round for visible mix
                    int max = Math.max(aList.size(), Math.max(goList.size(), foxList.size()));
                    java.util.HashSet<String> seen = new java.util.HashSet<String>();
                    for (int i = 0; i < max; i++) {
                        if (i < aList.size()) { Models.Anime a = aList.get(i); String k=a.url; if (k==null||seen.add(k)) merged.add(a); }
                        if (i < goList.size()) { Models.Anime a = goList.get(i); String k=a.url; if (k==null||seen.add(k)) merged.add(a); }
                        if (i < foxList.size()) { Models.Anime a = foxList.get(i); String k=a.url; if (k==null||seen.add(k)) merged.add(a); }
                    }
                    if (merged.isEmpty() && !errs.isEmpty()) {
                        releasesContainer.removeAllViews();
                        if (releasesHeader != null) releasesHeader.setVisibility(View.VISIBLE);
                        if (sourceRow != null && sourceRow.getParent() instanceof View) ((View) sourceRow.getParent()).setVisibility(View.VISIBLE);
                        releasesContainer.addView(Theme.errorState(act, errs.get(0), new View.OnClickListener() {
                            @Override public void onClick(View v) { loadReleases(true); }
                        }));
                        return;
                    }
                    currentList = merged;
                    releasesLoaded = true;
                    renderReleases(false);
                }
            };
            Repo.Cb<List<Models.Anime>> cbA = new Repo.Cb<List<Models.Anime>>() {
                @Override public void ok(List<Models.Anime> value, boolean stale) { synchronized (aList) { if (value!=null) aList.addAll(value); if (left.decrementAndGet()==0) Repo.ui(finish); } }
                @Override public void fail(String message) { synchronized (aList) { if(message!=null) errs.add(message); if (left.decrementAndGet()==0) Repo.ui(finish); } }
            };
            Repo.Cb<List<Models.Anime>> cbGo = new Repo.Cb<List<Models.Anime>>() {
                @Override public void ok(List<Models.Anime> value, boolean stale) { synchronized (aList) { if (value!=null) goList.addAll(value); if (left.decrementAndGet()==0) Repo.ui(finish); } }
                @Override public void fail(String message) { synchronized (aList) { if(message!=null) errs.add(message); if (left.decrementAndGet()==0) Repo.ui(finish); } }
            };
            Repo.Cb<List<Models.Anime>> cbFox = new Repo.Cb<List<Models.Anime>>() {
                @Override public void ok(List<Models.Anime> value, boolean stale) { synchronized (aList) { if (value!=null) foxList.addAll(value); if (left.decrementAndGet()==0) Repo.ui(finish); } }
                @Override public void fail(String message) { synchronized (aList) { if(message!=null) errs.add(message); if (left.decrementAndGet()==0) Repo.ui(finish); } }
            };
            Repo.releases(DATES[dateIdx], force, cbA);
            AltRepo.animeGoUpdates(cbGo);
            AltRepo.catalog(Source.ANIMEFOX, 1, cbFox);
            return;
        }
        if (Source.ANIMEGO.equals(src)) {
            AltRepo.animeGoUpdates(new Repo.Cb<List<Models.Anime>>() {
                @Override public void ok(List<Models.Anime> value, boolean stale) {
                    if (my != reqSeq) return;
                    currentList = value == null ? new ArrayList<Models.Anime>() : new ArrayList<Models.Anime>(value);
                    releasesLoaded = true;
                    renderReleases(false);
                }
                @Override public void fail(String message) {
                    if (my != reqSeq) return;
                    releasesContainer.removeAllViews();
                    if (releasesHeader != null) releasesHeader.setVisibility(View.VISIBLE);
                    if (sourceRow != null && sourceRow.getParent() instanceof View) ((View) sourceRow.getParent()).setVisibility(View.VISIBLE);
                    releasesContainer.addView(Theme.errorState(act, message, new View.OnClickListener() {
                        @Override public void onClick(View v) { loadReleases(true); }
                    }));
                }
            });
            return;
        }
        AltRepo.catalog(src, 1, new Repo.Cb<List<Models.Anime>>() {
            @Override public void ok(List<Models.Anime> value, boolean stale) {
                if (my != reqSeq) return;
                currentList = value == null ? new ArrayList<Models.Anime>() : new ArrayList<Models.Anime>(value);
                releasesLoaded = true;
                renderReleases(false);
            }
            @Override public void fail(String message) {
                if (my != reqSeq) return;
                releasesContainer.removeAllViews();
                releasesContainer.addView(Theme.errorState(act, message, new View.OnClickListener() {
                    @Override public void onClick(View v) { loadReleases(true); }
                }));
            }
        });
    }

    private void renderReleases(boolean stale) {
        updateDateChipsVisibility();
        if (releasesHeader != null) releasesHeader.setVisibility(View.VISIBLE);
        if (sourceRow != null && sourceRow.getParent() instanceof View) ((View) sourceRow.getParent()).setVisibility(View.VISIBLE);
        releasesContainer.removeAllViews();
        if (currentList.isEmpty()) {
            String src = Store.searchSource();
            String msg = Source.ANIMEFOX.equals(src) ? "Не удалось загрузить последние тайтлы" : "Обновлений пока нет";
            TextView empty = Theme.text(act, msg, 14, Theme.COLOR_ON_SURFACE_VARIANT, false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(Theme.dp(act, 16), Theme.dp(act, 34), Theme.dp(act, 16), Theme.dp(act, 34));
            releasesContainer.addView(empty);
            return;
        }
        LinearLayout wrap = Theme.linear(act, LinearLayout.VERTICAL);
        if (stale) {
            TextView st = Theme.text(act, "Нет сети — показаны сохранённые данные", Theme.TEXT_CAPTION, Theme.COLOR_ON_SURFACE_VARIANT, false);
            st.setPadding(Theme.dp(act, 16), Theme.dp(act, 4), Theme.dp(act, 16), Theme.dp(act, 8));
            wrap.addView(st);
        }
        LinearLayout grid = Theme.linear(act, LinearLayout.VERTICAL);
        int columns = Theme.screenW(act) < Theme.dp(act, 340) ? 2 : 3;
        int show = Math.min(visibleCount, currentList.size());
        List<Models.Anime> part = new ArrayList<>(currentList.subList(0, show));
        Cards.fillGrid(act, grid, part, columns, 12, 8, new Cards.OnAnimeClick() {
            @Override public void onClick(Models.Anime a) { act.openTitle(a); }
        });
        wrap.addView(grid, Theme.match());

        int left = currentList.size() - show;
        if (left > 0) {
            TextView more = Theme.button(act, "Показать ещё (" + left + ")", false, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    visibleCount += 12;
                    renderReleases(false);
                }
            });
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.leftMargin = Theme.dp(act, 16);
            mlp.rightMargin = Theme.dp(act, 16);
            mlp.topMargin = Theme.dp(act, 2);
            mlp.bottomMargin = Theme.dp(act, 6);
            wrap.addView(more, mlp);
        }
        releasesContainer.addView(wrap);
    }

    // ----------------------------------------------------------- home extra

    private void loadHome(boolean force) {
        homeStatus.setVisibility(View.GONE);
        Repo.home(force, new Repo.Cb<Models.HomeData>() {
            @Override public void ok(Models.HomeData h, boolean stale) {
                homeLoaded = true;
                renderHome(h);
            }

            @Override public void fail(String message) {
                if (recSection.getVisibility() != View.VISIBLE && compSection.getVisibility() != View.VISIBLE) {
                    homeStatus.setText("Не удалось загрузить подборки. Нажмите, чтобы повторить");
                    homeStatus.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    private void renderHome(Models.HomeData h) {
        if (h == null) h = new Models.HomeData();
        if (h.recommended == null) h.recommended = new ArrayList<Models.Anime>();
        if (h.compilations == null) h.compilations = new ArrayList<Models.Compilation>();
        popular = new ArrayList<Models.Anime>(h.recommended);
        recRow.removeAllViews();
        int cw = Theme.dp(act, 124);
        List<Models.Anime> rec = h.recommended;
        if (rec.size() > 18) rec = rec.subList(0, 18);
        for (final Models.Anime a : rec) {
            LinearLayout card = Cards.carouselAnimeCard(act, a, cw, new View.OnClickListener() {
                @Override public void onClick(View v) { act.openTitle(a); }
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(cw, ViewGroup.LayoutParams.WRAP_CONTENT);
            p.rightMargin = Theme.dp(act, 10);
            recRow.addView(card, p);
        }
        recSection.setVisibility(recRow.getChildCount() > 0 ? View.VISIBLE : View.GONE);

        compRow.removeAllViews();
        for (final Models.Compilation comp : h.compilations) {
            if (comp.url == null || !comp.url.startsWith("/compilations/")) continue;
            LinearLayout tile = Cards.compilationTile(act, comp, 218, new View.OnClickListener() {
                @Override public void onClick(View v) { act.openCompilation(comp.url, comp.title); }
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Theme.dp(act, 218), ViewGroup.LayoutParams.WRAP_CONTENT);
            p.rightMargin = Theme.dp(act, 10);
            compRow.addView(tile, p);
        }
        compSection.setVisibility(compRow.getChildCount() > 0 ? View.VISIBLE : View.GONE);

        loadPersonalData();
    }

    private void updateDateChipsVisibility() {
        if (chipsScroll == null) return;
        String src = Store.searchSource();
        boolean show = (Source.ANIMAKIMA.equals(src) || Source.ALL.equals(src)) && releasesLoaded;
        chipsScroll.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void rebuildSourceRow(final LinearLayout row) {
        row.removeAllViews();
        TextView label = Theme.text(act, "Источник", Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, true);
        label.setPadding(0, 0, Theme.dp(act, 10), 0);
        row.addView(label);
        String cur = Store.searchSource();
        for (final String id : Source.IDS) {
            boolean sel = id.equals(cur);
            TextView chip = Theme.chip(act, Source.label(id), sel);
            chip.setPadding(Theme.dp(act, 12), Theme.dp(act, 7), Theme.dp(act, 12), Theme.dp(act, 7));
            chip.setContentDescription(chip.getText());
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Store.setSearchSource(id);
                    rebuildSourceRow(row);
                    updateDateChipsVisibility();
                    String msg = Source.ALL.equals(id) ? "Режим: все источники" : "Источник: " + Source.label(id);
                    Ui.toast(act, msg);
                    lastSource = id;
                    releasesLoaded = false;
                    homeLoaded = false;
                    visibleCount = 12;
                    loadReleases(false);
                    loadHome(false);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Theme.dp(act, 8);
            row.addView(chip, lp);
        }
    }
}
