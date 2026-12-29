package com.myanimeworld.app;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.myanimeworld.app.library.LibraryQuery;
import com.myanimeworld.app.progress.UnifiedProgressService;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;

import com.myanimeworld.app.ui.Theme;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Personal library: status collection cards, progress cards, sorting, search, quick status/rating changes.
 * Favorites remain a separate mechanism (own tab) and are never merged with watch statuses.
 */
public class LibraryScreen extends BaseScreen {
    private LinearLayout content;
    private LinearLayout tabsRow;
    private LinearLayout searchWrap;
    private EditText searchInput;
    private boolean searchOpen = false;
    private String query = "";
    private int tab = 0; // 0=all collections, 1..5 statuses, 6=favorites
    private List<LibraryQuery.Row> currentRows = new ArrayList<LibraryQuery.Row>();
    private List<Models.LibraryEntry> currentEntries = new ArrayList<Models.LibraryEntry>();
    private List<Models.Anime> currentFavorites = new ArrayList<Models.Anime>();
    private ScrollView scrollView;
    private LinearLayout flatContainer;
    private LinearLayout flatHeader;
    private GridView gridView;
    private LibraryGridAdapter gridAdapter;
    private int[] tabCounts;
    private int gridPosterHeight;
    private PreparedData preparedData;
    private int loadGeneration = 0;
    private boolean visible = false;
    private String sortMode = "updated";
    private Map<String, List<Models.LibraryEntry>> sectionEntries =
            new HashMap<String, List<Models.LibraryEntry>>();
    private android.os.Handler searchHandler;
    private final Runnable searchRefresh = new Runnable() {
        @Override public void run() { renderPrepared(); }
    };
    private Map<Models.LibraryEntry, LibraryQuery.Row> rowByEntry = new IdentityHashMap<Models.LibraryEntry, LibraryQuery.Row>();
    private Map<String, LibraryQuery.Row> rowsByUrl = new HashMap<String, LibraryQuery.Row>();
    private Map<String, LibraryQuery.Row> rowsByUrlSource = new HashMap<String, LibraryQuery.Row>();
    private Map<String, Models.LibraryEntry> entriesByUrl = new HashMap<String, Models.LibraryEntry>();
    private Map<String, StoreFacade.ConflictInfo> conflicts = new HashMap<String, StoreFacade.ConflictInfo>();

    private static final String[] TAB_LABELS = {"Все", "Смотрю", "Запланировано", "Просмотрено", "Отложено", "Брошено", "Избранное"};
    private static final String[] TAB_STATUS = {null, Models.WatchStatus.WATCHING, Models.WatchStatus.PLANNED, Models.WatchStatus.COMPLETED, Models.WatchStatus.ON_HOLD, Models.WatchStatus.DROPPED, "__fav__"};

    /** Data-only result of a background load; no Android views cross threads. */
    private static final class PreparedData {
        List<LibraryQuery.Row> rows = new ArrayList<LibraryQuery.Row>();
        List<Models.LibraryEntry> entries = new ArrayList<Models.LibraryEntry>();
        List<Models.Anime> favorites = new ArrayList<Models.Anime>();
        Map<Models.LibraryEntry, LibraryQuery.Row> rowByEntry =
                new IdentityHashMap<Models.LibraryEntry, LibraryQuery.Row>();
        Map<String, LibraryQuery.Row> rowsByUrl = new HashMap<String, LibraryQuery.Row>();
        Map<String, LibraryQuery.Row> rowsByUrlSource = new HashMap<String, LibraryQuery.Row>();
        Map<String, Models.LibraryEntry> entriesByUrl = new HashMap<String, Models.LibraryEntry>();
        Map<String, StoreFacade.ConflictInfo> conflicts = new HashMap<String, StoreFacade.ConflictInfo>();
        Map<String, List<Models.LibraryEntry>> sections = new HashMap<String, List<Models.LibraryEntry>>();
        int[] tabCounts = new int[TAB_LABELS.length];
        String sortMode = "updated";
    }

    private static final String[] SORT_KEYS = {"updated", "title", "rating", "progress", "added"};
    private static final String[] SORT_LABELS = {"По активности просмотра", "По названию", "По оценке", "По прогрессу", "По дате добавления"};

    // status accent colors for collection tiles / chips
    private static int statusColor(String status) {
        if (Models.WatchStatus.WATCHING.equals(status)) return Theme.COLOR_PRIMARY;
        if (Models.WatchStatus.PLANNED.equals(status)) return Theme.COLOR_STATUS_PLANNED;
        if (Models.WatchStatus.COMPLETED.equals(status)) return Theme.COLOR_SUCCESS;
        if (Models.WatchStatus.ON_HOLD.equals(status)) return Theme.COLOR_STATUS_ON_HOLD;
        if (Models.WatchStatus.DROPPED.equals(status)) return Theme.COLOR_ERROR;
        return Theme.COLOR_ON_SURFACE_VARIANT;
    }

    public LibraryScreen(MainActivity act) { super(act); }

    @Override protected View build() {
        LinearLayout root = Theme.linear(act, LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.COLOR_BG);

        LinearLayout header = Theme.linear(act, LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 14), Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_XS));
        LinearLayout titleCol = Theme.linear(act, LinearLayout.VERTICAL);
        titleCol.addView(Theme.title(act, "Библиотека", Theme.TEXT_HEADLINE));
        TextView sub = Theme.text(act, "Все тайтлы, статусы, прогресс и избранное", Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        LinearLayout.LayoutParams slp = Theme.match(); slp.topMargin = Theme.dp(act, 2);
        titleCol.addView(sub, slp);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView search = Theme.icon(act, R.drawable.ic_search, Theme.COLOR_ON_BG, 22);
        search.setPadding(Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10));
        search.setBackground(Theme.ripple(Theme.COLOR_SURFACE, Theme.RADIUS_CIRCLE, act));
        search.setContentDescription("Поиск в библиотеке");
        search.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleSearch(); }
        });
        header.addView(search, new LinearLayout.LayoutParams(Theme.dp(act, 44), Theme.dp(act, 44)));
        ImageView collections = Theme.icon(act, R.drawable.ic_catalog, Theme.COLOR_ON_BG, 22);
        collections.setPadding(Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10));
        collections.setBackground(Theme.ripple(Theme.COLOR_SURFACE, Theme.RADIUS_CIRCLE, act));
        collections.setContentDescription("Открыть коллекции");
        collections.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { act.push(new CollectionsScreen(act)); }
        });
        LinearLayout.LayoutParams collectionsLp = new LinearLayout.LayoutParams(
                Theme.dp(act, 44), Theme.dp(act, 44));
        collectionsLp.leftMargin = Theme.dp(act, 6);
        header.addView(collections, collectionsLp);
        ImageView stats = Theme.icon(act, R.drawable.ic_stats, Theme.COLOR_ON_BG, 22);
        stats.setPadding(Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10));
        stats.setBackground(Theme.ripple(Theme.COLOR_SURFACE, Theme.RADIUS_CIRCLE, act));
        stats.setContentDescription("Открыть статистику");
        stats.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { act.openStats(); }
        });
        LinearLayout.LayoutParams statsLp = new LinearLayout.LayoutParams(
                Theme.dp(act, 44), Theme.dp(act, 44));
        statsLp.leftMargin = Theme.dp(act, 6);
        header.addView(stats, statsLp);
        root.addView(header);

        // collapsible in-library search
        searchWrap = Theme.linear(act, LinearLayout.HORIZONTAL);
        searchWrap.setGravity(Gravity.CENTER_VERTICAL);
        searchWrap.setPadding(Theme.dp(act, Theme.SPACING_LG), 0, Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 6));
        searchWrap.setVisibility(View.GONE);
        searchHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        searchInput = Theme.editText(act, "Поиск в библиотеке…");
        searchInput.setSingleLine(true);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                query = s == null ? "" : s.toString().trim();
                renderPrepared();
                if (searchHandler != null) {
                    searchHandler.removeCallbacks(searchRefresh);
                    searchHandler.postDelayed(searchRefresh, 250);
                }
            }
        });
        searchWrap.addView(searchInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView clearSearch = Theme.text(act, "✕", Theme.TEXT_TITLE_SMALL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        clearSearch.setPadding(Theme.dp(act, Theme.SPACING_MD), Theme.dp(act, 10), Theme.dp(act, Theme.SPACING_XS), Theme.dp(act, 10));
        clearSearch.setContentDescription("Очистить поиск");
        clearSearch.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { searchInput.setText(""); }
        });
        searchWrap.addView(clearSearch);
        root.addView(searchWrap);

        HorizontalScrollView hs = new HorizontalScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        tabsRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        tabsRow.setPadding(Theme.dp(act, Theme.SPACING_MD), Theme.dp(act, Theme.SPACING_XS), Theme.dp(act, Theme.SPACING_MD), Theme.dp(act, Theme.SPACING_SM));
        hs.addView(tabsRow, new HorizontalScrollView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(hs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scrollView = new ScrollView(act);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);
        content = Theme.linear(act, LinearLayout.VERTICAL);
        content.setPadding(0, Theme.dp(act, 6), 0, Theme.dp(act, 28));
        scrollView.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scrollView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        flatContainer = Theme.linear(act, LinearLayout.VERTICAL);
        flatContainer.setVisibility(View.GONE);
        flatHeader = Theme.linear(act, LinearLayout.VERTICAL);
        flatContainer.addView(flatHeader, Theme.match());
        int gridPad = Theme.dp(act, Theme.SPACING_MD);
        int gridGap = Theme.dp(act, Theme.SPACING_MD);
        int gridCellW = (Theme.screenW(act) - gridPad * 2 - gridGap) / 2;
        if (gridCellW < Theme.dp(act, 100)) gridCellW = Theme.dp(act, 150);
        gridPosterHeight = Cards.posterHeight(gridCellW);
        gridView = new GridView(act);
        gridView.setNumColumns(2);
        gridView.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        gridView.setHorizontalSpacing(gridGap);
        gridView.setVerticalSpacing(gridGap);
        gridView.setClipToPadding(false);
        gridView.setVerticalScrollBarEnabled(false);
        gridView.setHorizontalScrollBarEnabled(false);
        gridView.setSelector(new android.graphics.drawable.ColorDrawable(Theme.COLOR_TRANSPARENT));
        gridView.setPadding(gridPad, 0, gridPad, Theme.dp(act, 28));
        flatContainer.addView(gridView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(flatContainer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    @Override public void onHide() {
        visible = false;
        loadGeneration++;
        if (searchHandler != null) searchHandler.removeCallbacks(searchRefresh);
    }

    @Override public void destroy() {
        visible = false;
        loadGeneration++;
        if (searchHandler != null) searchHandler.removeCallbacksAndMessages(null);
    }

    private void toggleSearch() {
        searchOpen = !searchOpen;
        searchWrap.setVisibility(searchOpen ? View.VISIBLE : View.GONE);
        if (searchOpen) {
            searchInput.requestFocus();
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) act.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(searchInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        } else {
            if (searchHandler != null) searchHandler.removeCallbacks(searchRefresh);
            if (searchInput != null) searchInput.setText("");
            query = "";
            refresh();
        }
        rebuildTabs();
    }

    @Override public void onShow() {
        visible = true;
        if (tabsRow == null) return;
        refresh();
    }

    private void selectTab(int index) {
        tab = index;
        refresh();
    }

    private void rebuildTabs() {
        if (tabsRow.getChildCount() != TAB_LABELS.length) {
            tabsRow.removeAllViews();
            for (int i = 0; i < TAB_LABELS.length; i++) {
                final int idx = i;
                TextView chip = Theme.chip(act, TAB_LABELS[i], false);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.rightMargin = Theme.dp(act, Theme.SPACING_SM);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { selectTab(idx); }
                });
                tabsRow.addView(chip, lp);
            }
        }
        for (int i = 0; i < TAB_LABELS.length; i++) {
            TextView chip = (TextView) tabsRow.getChildAt(i);
            boolean sel = i == tab;
            int count = countForTab(i);
            String label = TAB_LABELS[i] + (count > 0 ? " " + count : "");
            int dotColor = tabDotColor(i, sel);
            if (dotColor != 0) {
                SpannableString text = new SpannableString("● " + label);
                text.setSpan(new ForegroundColorSpan(dotColor), 0, 1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                chip.setText(text);
            } else {
                chip.setText(label);
            }
            Theme.setChipSelected(chip, sel);
            chip.setTypeface(android.graphics.Typeface.create(
                    sel ? Theme.FONT_MEDIUM : Theme.FONT_REGULAR, android.graphics.Typeface.NORMAL));
            chip.setContentDescription(label);
        }
    }

    /** Status color for the small dot inside a filter chip; 0 = no dot. */
    private int tabDotColor(int index, boolean selected) {
        if (index <= 0) return 0;
        if (selected) return Theme.COLOR_ON_PRIMARY;
        if (index == TAB_LABELS.length - 1) return Theme.COLOR_SECONDARY;
        return statusColor(TAB_STATUS[index]);
    }

    private void applyPreparedData(PreparedData data) {
        preparedData = data;
        currentRows = data.rows;
        currentEntries = data.entries;
        currentFavorites = data.favorites;
        rowByEntry = data.rowByEntry;
        rowsByUrl = data.rowsByUrl;
        rowsByUrlSource = data.rowsByUrlSource;
        entriesByUrl = data.entriesByUrl;
        conflicts = data.conflicts;
        sectionEntries = data.sections;
        tabCounts = data.tabCounts;
        sortMode = data.sortMode;
    }

    private PreparedData loadPreparedData(android.content.SharedPreferences preferences,
                                          SharedPreferencesPrefStore store) {
        PreparedData data = new PreparedData();
        data.sortMode = Store.librarySort();
        List<LibraryQuery.Row> rows = null;
        StoreFacade.HomeSnapshot snapshot = null;
        if (StoreFacade.active(preferences)) {
            snapshot = StoreFacade.homeFrom(store);
            if (snapshot != null) {
                try {
                    rows = LibraryQuery.fromSnapshot(snapshot, new UnifiedProgressService(store));
                } catch (Exception ignored) {
                    // Fall back to the legacy projection if canonical data is unreadable.
                }
            }
        }
        if (rows == null) rows = LibraryQuery.fromEntries(Store.library());
        data.rows = LibraryQuery.explicitStatusOnly(rows);
        data.entries = entries(data.rows);
        if (snapshot != null && snapshot.favorites != null) {
            data.favorites.addAll(snapshot.favorites);
        } else {
            List<Models.Anime> favorites = Store.favorites();
            if (favorites != null) data.favorites.addAll(favorites);
        }
        data.tabCounts[0] = data.rows.size();
        data.tabCounts[6] = data.favorites.size();
        Set<String> urls = new HashSet<String>();
        for (LibraryQuery.Row row : data.rows) {
            if (row == null || row.entry == null) continue;
            Models.LibraryEntry entry = row.entry;
            data.rowByEntry.put(entry, row);
            String url = safe(entry.url);
            String source = safe(entry.source);
            if (!url.isEmpty()) {
                urls.add(url);
                if (!data.rowsByUrl.containsKey(url)) data.rowsByUrl.put(url, row);
                if (!data.entriesByUrl.containsKey(url)) data.entriesByUrl.put(url, entry);
                String rowKey = url + "|" + source;
                if (!data.rowsByUrlSource.containsKey(rowKey)) data.rowsByUrlSource.put(rowKey, row);
            }
            for (int i = 1; i <= 5; i++) {
                if (TAB_STATUS[i].equals(entry.watchStatus)) data.tabCounts[i]++;
            }
        }
        for (Models.Anime favorite : data.favorites) {
            if (favorite != null && !safe(favorite.url).isEmpty()) urls.add(safe(favorite.url));
        }
        for (String url : urls) {
            data.conflicts.put(url, StoreFacade.conflictForUrl(snapshot, url));
        }
        // Favorite cards may need a library entry even when the favorite is not in the library.
        for (Models.Anime favorite : data.favorites) {
            if (favorite == null) continue;
            String url = safe(favorite.url);
            if (url.isEmpty() || data.entriesByUrl.containsKey(url)) continue;
            Models.LibraryEntry entry = Store.getLibraryEntry(url);
            if (entry != null) data.entriesByUrl.put(url, entry);
        }
        String[] statuses = {Models.WatchStatus.WATCHING, Models.WatchStatus.PLANNED,
                Models.WatchStatus.COMPLETED, Models.WatchStatus.ON_HOLD,
                Models.WatchStatus.DROPPED};
        for (String status : statuses) {
            data.sections.put(status, LibraryQuery.query(data.entries, "", status, data.sortMode));
        }
        return data;
    }

    private static Models.LibraryEntry favoriteEntry(Models.Anime anime,
            Map<String, Models.LibraryEntry> entriesByUrl) {
        if (anime == null) return new Models.LibraryEntry();
        Models.LibraryEntry entry = entriesByUrl.get(anime.url);
        if (entry != null) return entry;
        entry = new Models.LibraryEntry();
        entry.url = anime.url; entry.title = anime.title; entry.poster = anime.poster; entry.status = anime.status;
        entry.season = anime.season; entry.episodes = anime.episodes; entry.country = anime.country;
        entry.year = anime.year; entry.siteRating = anime.siteRating;
        return entry;
    }

    private int countForTab(int i) {
        return tabCounts == null ? 0 : tabCounts[i];
    }

    // ------------------------------------------------------------- sorting

    private static String safe(String s) { return s == null ? "" : s; }

    private List<Models.LibraryEntry> entries(List<LibraryQuery.Row> rows) {
        List<Models.LibraryEntry> out = new ArrayList<Models.LibraryEntry>();
        if (rows != null) for (LibraryQuery.Row row : rows) {
            if (row != null && row.entry != null) out.add(row.entry);
        }
        return out;
    }

    private LibraryQuery.Row rowFor(Models.LibraryEntry entry) {
        if (entry == null) return null;
        LibraryQuery.Row row = rowByEntry.get(entry);
        if (row != null) return row;
        String url = safe(entry.url);
        if (!url.isEmpty()) {
            row = rowsByUrlSource.get(url + "|" + safe(entry.source));
            if (row == null) row = rowsByUrl.get(url);
            if (row != null) return row;
        }
        row = LibraryQuery.fromEntries(java.util.Collections.singletonList(entry)).get(0);
        rowByEntry.put(entry, row);
        return row;
    }

    private StoreFacade.ConflictInfo conflictFor(String url) {
        if (url == null || url.isEmpty()) return null;
        return conflicts.containsKey(url) ? conflicts.get(url) : null;
    }

    private String sortLabel() {
        for (int i = 0; i < SORT_KEYS.length; i++) if (SORT_KEYS[i].equals(sortMode)) return SORT_LABELS[i];
        return SORT_LABELS[0];
    }

    private void showSortDialog() {
        final String cur = sortMode;
        int checked = 0;
        for (int i = 0; i < SORT_KEYS.length; i++) if (SORT_KEYS[i].equals(cur)) { checked = i; break; }
        Theme.dialogBuilder(act)
                .setTitle("Сортировка библиотеки")
                .setSingleChoiceItems(SORT_LABELS, checked, (d, w) -> {
                    Store.setLibrarySort(SORT_KEYS[w]);
                    d.dismiss();
                    refresh();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    /** Compact toolbar above a grid: sort chip on the left, item summary on the right. */
    private LinearLayout buildToolbar(String summary) {
        LinearLayout row = Theme.linear(act, LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 2),
                Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, Theme.SPACING_SM));
        TextView sortChip = Theme.text(act, "⇅ " + sortLabel(), Theme.TEXT_LABEL, Theme.COLOR_PRIMARY, true);
        sortChip.setPadding(Theme.dp(act, Theme.SPACING_MD), Theme.dp(act, 7),
                Theme.dp(act, Theme.SPACING_MD), Theme.dp(act, 7));
        sortChip.setBackground(Theme.rippleStroke(Theme.COLOR_SURFACE_2, Theme.COLOR_DIVIDER,
                1, Theme.RADIUS_LG, act));
        sortChip.setContentDescription("Сортировка: " + sortLabel());
        sortChip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSortDialog(); }
        });
        row.addView(sortChip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (summary != null && !summary.isEmpty()) {
            TextView sum = Theme.text(act, summary, Theme.TEXT_CAPTION,
                    Theme.COLOR_ON_SURFACE_VARIANT, false);
            sum.setSingleLine(true);
            sum.setEllipsize(TextUtils.TruncateAt.END);
            sum.setGravity(Gravity.END);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            slp.leftMargin = Theme.dp(act, Theme.SPACING_MD);
            row.addView(sum, slp);
        }
        return row;
    }

    // ------------------------------------------------------------- rendering

    private void refresh() {
        if (!visible || tabsRow == null) return;
        final int generation = ++loadGeneration;
        final android.content.SharedPreferences preferences = act.getSharedPreferences(
                "maw_prefs", android.content.Context.MODE_PRIVATE);
        final SharedPreferencesPrefStore store = new SharedPreferencesPrefStore(preferences);
        rebuildTabs();
        if (preparedData == null) showLoading();
        else renderPrepared();
        Repo.bg(new Runnable() {
            @Override public void run() {
                final PreparedData data;
                try {
                    data = loadPreparedData(preferences, store);
                } catch (final Exception e) {
                    Repo.ui(new Runnable() {
                        @Override public void run() {
                            if (generation == loadGeneration && visible) showLoadError();
                        }
                    });
                    return;
                }
                Repo.ui(new Runnable() {
                    @Override public void run() {
                        if (generation != loadGeneration || !visible) return;
                        applyPreparedData(data);
                        rebuildTabs();
                        renderPrepared();
                    }
                });
            }
        });
    }

    private void renderPrepared() {
        if (content == null) return;
        if (preparedData == null) { showLoading(); return; }
        if (query != null && !query.isEmpty()) { renderSearchResults(); return; }
        String st = TAB_STATUS[tab];
        if ("__fav__".equals(st)) { renderFavorites(); return; }
        if (st == null) { renderAllGrid(); return; }
        renderStatusGrid(st, TAB_LABELS[tab]);
    }

    private void showLoading() {
        if (content == null) return;
        showScrollContent();
        LinearLayout loading = Theme.linear(act, LinearLayout.VERTICAL);
        loading.setGravity(Gravity.CENTER_HORIZONTAL);
        loading.setPadding(0, Theme.dp(act, 48), 0, 0);
        ProgressBar progress = new ProgressBar(act);
        loading.addView(progress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView label = Theme.text(act, "Загрузка библиотеки…", Theme.TEXT_BODY,
                Theme.COLOR_ON_SURFACE_VARIANT, false);
        label.setPadding(0, Theme.dp(act, Theme.SPACING_MD), 0, 0);
        loading.addView(label);
        content.addView(loading, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void showLoadError() {
        if (content == null) return;
        showScrollContent();
        content.addView(Theme.emptyState(act, R.drawable.ic_heart,
                "Не удалось загрузить библиотеку",
                "Данные хранилища повреждены или недоступны. Попробуйте ещё раз."), Theme.match());
        TextView retry = Theme.text(act, "Повторить", Theme.TEXT_BODY, Theme.COLOR_PRIMARY, true);
        retry.setContentDescription("Повторить загрузку библиотеки");
        retry.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { refresh(); }
        });
        content.addView(retry, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void showScrollContent() {
        scrollView.setVisibility(View.VISIBLE);
        flatContainer.setVisibility(View.GONE);
        content.removeAllViews();
    }

    private void showFlatContent() {
        scrollView.setVisibility(View.GONE);
        flatContainer.setVisibility(View.VISIBLE);
        content.removeAllViews();
        flatHeader.removeAllViews();
    }

    private void setFlatHeader(View... views) {
        for (View view : views) flatHeader.addView(view, Theme.match());
    }

    private void setGridItems(List<Models.LibraryEntry> items, boolean favorites) {
        if (gridAdapter == null) {
            gridAdapter = new LibraryGridAdapter(items, favorites);
            gridView.setAdapter(gridAdapter);
        } else {
            gridAdapter.update(items, favorites);
        }
        gridView.setSelection(0);
    }

    private void renderSearchResults() {
        List<Models.LibraryEntry> source = new ArrayList<Models.LibraryEntry>(currentEntries);
        Set<String> urls = new HashSet<String>();
        for (Models.LibraryEntry e : source) urls.add(safe(e.url));
        for (Models.Anime f : currentFavorites) {
            if (!urls.add(safe(f.url))) continue;
            Models.LibraryEntry e = new Models.LibraryEntry();
            e.url = f.url; e.title = f.title; e.poster = f.poster; e.status = f.status;
            e.season = f.season; e.episodes = f.episodes; e.year = f.year; e.siteRating = f.siteRating;
            source.add(e);
        }
        List<Models.LibraryEntry> list = LibraryQuery.query(source, query, null, sortMode);
        if (list.isEmpty()) {
            showScrollContent();
            content.addView(Theme.emptyState(act, R.drawable.ic_search, "В библиотеке ничего не найдено",
                    "По запросу «" + query + "» нет сохранённых тайтлов."));
            return;
        }
        showFlatContent();
        setFlatHeader(buildToolbar("Найдено: " + list.size()));
        setGridItems(list, false);
    }

    /** "Все" tab: one uniform two-column grid instead of per-status carousels. */
    private void renderAllGrid() {
        List<Models.LibraryEntry> list = LibraryQuery.query(currentEntries, "", null, sortMode);
        if (list.isEmpty()) {
            showScrollContent();
            content.addView(Theme.emptyState(act, R.drawable.ic_heart,
                    "Библиотека пуста",
                    "Откройте тайтл и выберите статус: «Смотрю», «Запланировано», «Просмотрено» и т.д. Избранное хранится отдельно."));
            return;
        }
        showFlatContent();
        setFlatHeader(buildToolbar("Все тайтлы · " + list.size()));
        setGridItems(list, false);
    }

    /** Favorites and library are separate, but a favorite's card may show its library progress if present. */
    private Models.LibraryEntry entryForFavorite(Models.Anime a) {
        return favoriteEntry(a, entriesByUrl);
    }

    private void renderStatusGrid(String status, String title) {
        List<Models.LibraryEntry> list = sectionEntries.get(status);
        if (list == null) list = new ArrayList<Models.LibraryEntry>();
        if (list.isEmpty()) {
            showScrollContent();
            content.addView(Theme.emptyState(act, R.drawable.ic_heart, "В этом списке пока пусто",
                    "Откройте тайтл и выберите статус «" + title + "»."));
            return;
        }
        showFlatContent();
        setFlatHeader(buildToolbar(title + " · " + list.size()));
        setGridItems(list, false);
    }

    private void renderFavorites() {
        if (currentFavorites.isEmpty()) {
            showScrollContent();
            content.addView(Theme.emptyState(act, R.drawable.ic_heart, "В избранном пока пусто",
                    "Нажмите сердечко на странице аниме, чтобы добавить его сюда."));
            return;
        }
        List<Models.LibraryEntry> list = new ArrayList<Models.LibraryEntry>();
        for (Models.Anime favorite : currentFavorites) list.add(entryForFavorite(favorite));
        showFlatContent();
        setFlatHeader(buildToolbar("Избранное · " + currentFavorites.size()));
        setGridItems(list, true);
    }



    private final class LibraryGridAdapter extends BaseAdapter {
        private List<Models.LibraryEntry> items;
        private boolean favorites;

        LibraryGridAdapter(List<Models.LibraryEntry> items, boolean favorites) {
            update(items, favorites);
        }

        void update(List<Models.LibraryEntry> items, boolean favorites) {
            this.items = items == null ? new ArrayList<Models.LibraryEntry>() : items;
            this.favorites = favorites;
            notifyDataSetChanged();
        }

        @Override public int getCount() { return items.size(); }
        @Override public Models.LibraryEntry getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            View card = bindLibraryCard(convertView, getItem(position), favorites);
            if (!(card.getLayoutParams() instanceof AbsListView.LayoutParams)) {
                card.setLayoutParams(new AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            return card;
        }
    }

    // ------------------------------------------------------------- cards

    private final class LibraryCardHolder {
        LinearLayout card;
        ImageView poster;
        TextView rating;
        ProgressBar progress;
        TextView title;
        TextView status;
        TextView meta;
        TextView conflict;
        TextView last;
        TextView open;
        TextView next;
        TextView play;
        Models.LibraryEntry entry;
        LibraryQuery.Row row;
        LibraryQuery.PlaybackTarget playback;
        StoreFacade.ConflictInfo conflictInfo;
        boolean fromFavorites;
        String posterPath;
        int statusTint;
        int progressTint;
    }

    private TextView addCardText(LinearLayout card, String text, float size, int color,
                                 boolean bold, float topMarginDp, boolean singleLine) {
        TextView view = Theme.text(act, text, size, color, bold);
        if (singleLine) {
            view.setSingleLine(true);
            view.setEllipsize(TextUtils.TruncateAt.END);
        }
        LinearLayout.LayoutParams lp = Theme.match();
        lp.topMargin = Theme.dp(act, topMarginDp);
        card.addView(view, lp);
        return view;
    }

    private View createLibraryCard(final LibraryCardHolder h) {
        h.card = Theme.linear(act, LinearLayout.VERTICAL);
        h.card.setBackground(Theme.rippleStroke(Theme.COLOR_SURFACE, Theme.COLOR_DIVIDER,
                1, Theme.RADIUS_LG, act));
        h.card.setPadding(Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_SM),
                Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, 10));
        h.card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (h.entry != null) act.openTitle(h.entry);
            }
        });
        h.card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                if (h.entry != null) showItemMenu(h.entry, h.fromFavorites);
                return true;
            }
        });

        FrameLayout posterBox = new FrameLayout(act);
        posterBox.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, Theme.RADIUS_MD, act));
        posterBox.setClipToOutline(true);
        ImageView placeholder = Theme.icon(act, R.drawable.ic_tv,
                Theme.COLOR_ON_SURFACE_DISABLED, 26);
        posterBox.addView(placeholder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        h.poster = new ImageView(act);
        h.poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        posterBox.addView(h.poster, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        h.rating = Theme.badge(act, "", Theme.COLOR_RATING_BADGE, Theme.COLOR_CHART_WARM);
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        rlp.topMargin = Theme.dp(act, 6);
        rlp.rightMargin = Theme.dp(act, 6);
        posterBox.addView(h.rating, rlp);
        h.rating.setVisibility(View.GONE);

        h.status = Theme.text(act, "", 11, Theme.COLOR_ON_BG, true);
        h.status.setSingleLine(true);
        h.status.setEllipsize(TextUtils.TruncateAt.END);
        h.status.setPadding(Theme.dp(act, 7), Theme.dp(act, 3), Theme.dp(act, 7), Theme.dp(act, 3));
        h.status.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (h.entry != null) showStatusDialog(h.entry, h.fromFavorites);
            }
        });
        FrameLayout.LayoutParams stlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START);
        stlp.leftMargin = Theme.dp(act, 6);
        stlp.bottomMargin = Theme.dp(act, 6);
        posterBox.addView(h.status, stlp);

        int posterH = gridPosterHeight > 0 ? gridPosterHeight : Theme.dp(act, 210);
        h.card.addView(posterBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, posterH));

        h.progress = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        h.progress.setMax(100);
        h.progress.setProgressBackgroundTintList(ColorStateList.valueOf(Theme.COLOR_SURFACE_3));
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(act, 4));
        pblp.topMargin = Theme.dp(act, 8);
        h.card.addView(h.progress, pblp);

        h.title = Theme.text(act, "", Theme.TEXT_BODY_SMALL, Theme.COLOR_ON_BG, true);
        h.title.setMaxLines(2);
        h.title.setEllipsize(TextUtils.TruncateAt.END);
        h.title.setMinHeight(Theme.dp(act, 34));
        LinearLayout.LayoutParams tlp = Theme.match();
        tlp.topMargin = Theme.dp(act, 7);
        h.card.addView(h.title, tlp);

        h.meta = addCardText(h.card, "", 11, Theme.COLOR_ON_SURFACE_VARIANT, false, 4, true);
        h.conflict = addCardText(h.card, "Конфликт прогресса — разрешить", 11,
                Theme.COLOR_ERROR, true, 4, true);
        h.conflict.setContentDescription("Разрешить конфликт прогресса");
        h.conflict.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (h.conflictInfo != null) showConflictDialog(h.conflictInfo);
            }
        });
        h.conflict.setVisibility(View.GONE);
        h.last = addCardText(h.card, "", 11, Theme.COLOR_PRIMARY, true, 4, true);
        h.last.setVisibility(View.GONE);
        h.open = addCardText(h.card, "Открыть", 11, Theme.COLOR_PRIMARY, true, 4, true);
        h.open.setVisibility(View.GONE);
        h.next = addCardText(h.card, "", 11, Theme.COLOR_ON_SURFACE_VARIANT, false, 2, true);
        h.next.setVisibility(View.GONE);
        h.play = addCardText(h.card, "", 11, Theme.COLOR_PRIMARY, true, 6, true);
        h.play.setGravity(Gravity.CENTER);
        h.play.setPadding(Theme.dp(act, 8), Theme.dp(act, 6), Theme.dp(act, 8), Theme.dp(act, 6));
        h.play.setBackground(Theme.ripple(Theme.COLOR_PRIMARY_SOFT, Theme.RADIUS_SM, act));
        h.play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                LibraryQuery.PlaybackTarget target = h.playback;
                if (target != null && target.available) {
                    PlayerActivity.launch(act, target.url, target.sid, target.index,
                            target.label, "", target.title);
                }
            }
        });
        h.play.setVisibility(View.GONE);
        h.card.setTag(h);
        return h.card;
    }

    private View bindLibraryCard(View convertView, Models.LibraryEntry e, boolean fromFavorites) {
        final LibraryCardHolder h;
        if (convertView != null && convertView.getTag() instanceof LibraryCardHolder) {
            h = (LibraryCardHolder) convertView.getTag();
        } else {
            h = new LibraryCardHolder();
            convertView = createLibraryCard(h);
        }
        h.entry = e;
        h.fromFavorites = fromFavorites;
        h.row = rowFor(e);
        h.playback = h.row.playback;

        String posterPath = safe(e.poster);
        if (!posterPath.equals(h.posterPath)
                || (!posterPath.isEmpty() && h.poster.getDrawable() == null)) {
            h.posterPath = posterPath;
            ImageLoader.load(h.poster, e.poster, Theme.dp(act, 130));
        }
        if (e.rating > 0) {
            h.rating.setText("★ " + e.rating);
            h.rating.setVisibility(View.VISIBLE);
        } else {
            h.rating.setVisibility(View.GONE);
        }

        int total = h.row.totalEpisodes;
        int watched = h.row.watchedCount;
        int pct = h.row.progressPercent;
        h.progress.setProgress(pct);
        int progressTint = statusColor(e.watchStatus);
        if (h.progressTint != progressTint) {
            h.progressTint = progressTint;
            h.progress.setProgressTintList(ColorStateList.valueOf(progressTint));
        }
        h.title.setText(h.row.displayTitle);

        int statusTint = statusColor(e.watchStatus);
        h.status.setText(Models.WatchStatus.label(e.watchStatus));
        if (h.statusTint != statusTint) {
            h.statusTint = statusTint;
            h.status.setTextColor(statusTint);
            h.status.setBackground(Theme.rippleStroke(
                    Theme.COLOR_RATING_BADGE,
                    (statusTint & Theme.COLOR_RGB_MASK) | 0x99000000,
                    1, Theme.RADIUS_SM, act));
        }
        h.status.setContentDescription(h.status.getText());

        String meta;
        if (total > 0) {
            meta = watched + " из " + total + " эп. · " + pct + "%";
        } else if (watched > 0) {
            meta = "Просмотрено эп.: " + watched;
        } else if (!h.row.lastEpisodeLabel.isEmpty()) {
            meta = h.row.lastEpisodeLabel;
        } else if (e.year > 0 || e.siteRating > 0) {
            StringBuilder sbm = new StringBuilder();
            if (e.year > 0) sbm.append(e.year);
            if (e.siteRating > 0) {
                if (sbm.length() > 0) sbm.append(" · ");
                sbm.append("рейтинг ").append(e.siteRating).append("/10");
            }
            meta = sbm.toString();
        } else {
            meta = "Нет прогресса";
        }
        h.meta.setText(meta);

        String descTitle = h.row.displayTitle == null || h.row.displayTitle.isEmpty()
                ? safe(e.title) : h.row.displayTitle;
        h.card.setContentDescription(descTitle + ", "
                + Models.WatchStatus.label(e.watchStatus) + ", " + meta);

        h.conflictInfo = conflictFor(e.url);
        if (h.conflictInfo != null) {
            h.conflict.setText("Конфликт прогресса — разрешить");
            h.conflict.setVisibility(View.VISIBLE);
        } else {
            h.conflict.setVisibility(View.GONE);
        }

        boolean showLast = !h.row.lastEpisodeLabel.isEmpty() && h.row.hasProgress;
        h.last.setVisibility(showLast ? View.VISIBLE : View.GONE);
        if (showLast) h.last.setText("▶ " + h.row.lastEpisodeLabel);
        boolean showOpen = !showLast && (h.playback == null || !h.playback.available);
        h.open.setVisibility(showOpen ? View.VISIBLE : View.GONE);
        boolean showNext = !h.row.nextEpisodeLabel.isEmpty();
        h.next.setVisibility(showNext ? View.VISIBLE : View.GONE);
        if (showNext) h.next.setText("Следующая: " + h.row.nextEpisodeLabel);
        boolean showPlay = h.playback != null && h.playback.available;
        h.play.setVisibility(showPlay ? View.VISIBLE : View.GONE);
        if (showPlay) {
            h.play.setText(h.row.hasProgress ? "▶ Продолжить" : "▶ Смотреть");
            h.play.setContentDescription(h.play.getText());
        }
        return convertView;
    }

    private View buildLibraryCard(final Models.LibraryEntry e, final boolean fromFavorites, final boolean fixedGrid) {
        return bindLibraryCard(null, e, fromFavorites);
    }



    // ------------------------------------------------------------- dialogs

    private void showConflictDialog(final StoreFacade.ConflictInfo conflict) {
        ConflictDialog.show(act, new SharedPreferencesPrefStore(
                act.getSharedPreferences("maw_prefs", android.content.Context.MODE_PRIVATE)),
                conflict, new Runnable() {
                    @Override public void run() { refresh(); }
                });
    }

    private void showStatusDialog(final Models.LibraryEntry e, final boolean fromFavorites) {
        final String[] vals = {Models.WatchStatus.WATCHING, Models.WatchStatus.PLANNED, Models.WatchStatus.COMPLETED, Models.WatchStatus.ON_HOLD, Models.WatchStatus.DROPPED};
        final String[] labels = {"Смотрю", "Запланировано", "Просмотрено", "Отложено", "Брошено"};
        int checked = -1;
        for (int i = 0; i < vals.length; i++) if (vals[i].equals(e.watchStatus)) { checked = i; break; }
        Theme.dialogBuilder(act)
                .setTitle("Статус: " + (e.title == null ? "" : e.title))
                .setSingleChoiceItems(labels, checked, (d, w) -> {
                    Store.setWatchStatus(e, vals[w]);
                    d.dismiss();
                    Ui.toast(act, "Статус: " + labels[w]);
                    refresh();
                })
                .setNeutralButton("Убрать из библиотеки", (d, w) -> confirmRemove(e))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showRatingDialog(final Models.LibraryEntry e) {
        final String[] labels = {"Без оценки", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10"};
        int checked = Math.max(0, Math.min(10, e.rating));
        Theme.dialogBuilder(act)
                .setTitle("Оценка: " + (e.title == null ? "" : e.title))
                .setSingleChoiceItems(labels, checked, (d, w) -> {
                    Store.setRating(e, w);
                    d.dismiss();
                    Ui.toast(act, w == 0 ? "Оценка снята" : "Оценка: " + w + "/10");
                    refresh();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showItemMenu(final Models.LibraryEntry e, final boolean fromFavorites) {
        final List<String> opts = new ArrayList<String>();
        opts.add("Сменить статус…");
        opts.add("Изменить оценку…");
        opts.add("Убрать из библиотеки");
        if (fromFavorites) opts.add("Убрать из избранного");
        final String[] arr = opts.toArray(new String[0]);
        Theme.dialogBuilder(act)
                .setTitle(e.title == null ? "" : e.title)
                .setItems(arr, (d, w) -> {
                    String opt = arr[w];
                    if (opt.startsWith("Сменить статус")) showStatusDialog(e, fromFavorites);
                    else if (opt.startsWith("Изменить оценку")) showRatingDialog(e);
                    else if (opt.startsWith("Убрать из библиотеки")) confirmRemove(e);
                    else if (opt.startsWith("Убрать из избранного")) {
                        Store.removeFavorite(e.url);
                        refresh();
                    }
                })
                .show();
    }

    private void confirmRemove(final Models.LibraryEntry e) {
        Ui.confirm(act, "Убрать из библиотеки?", "«" + (e.title == null ? "" : e.title) + "» будет удалён из библиотеки. История просмотров сохранится.", "Убрать", new Runnable() {
            @Override public void run() {
                Store.removeFromLibrary(e.url);
                Ui.toast(act, "Убрано из библиотеки");
                refresh();
            }
        });
    }
}
