package com.myanimeworld.app;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.myanimeworld.app.adapter.HttpGateway;
import com.myanimeworld.app.adapter.SourceRegistry;
import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.matching.MatchProfile;
import com.myanimeworld.app.models.SeasonKind;
import com.myanimeworld.app.search.SearchHistory;
import com.myanimeworld.app.search.SearchRanker;
import com.myanimeworld.app.search.UnifiedSearch;

import com.myanimeworld.app.ui.Theme;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executor;

/**
 * Search screen presentation contract plus its Android renderer.
 *
 * <p>The outer class is pure Java so JVM tests can exercise states, filters,
 * sorting and library actions without an Android runtime. AndroidScreen only
 * renders that contract and performs the asynchronous unified search.</p>
 */
public final class SearchScreen {
    public enum UiState { IDLE, LOADING, CONTENT, EMPTY, ERROR }
    public enum SortMode { RELEVANCE, YEAR, TITLE }
    public enum LibraryResult { ADDED, ALREADY_PRESENT, UNAVAILABLE, ERROR }

    /** Storage boundary used by the pure-Java controller and Android Store adapter. */
    public interface LibraryGateway {
        boolean isInLibrary(Models.Anime anime);
        boolean addToLibrary(Models.Anime anime);
    }

    /** Filter state is deliberately independent of Android CatalogFilters. */
    public static final class FilterState {
        public final Set<String> sources = new LinkedHashSet<String>();
        public final Set<String> types = new LinkedHashSet<String>();
        public final Set<String> genres = new LinkedHashSet<String>();
        public int yearFrom = 0;
        public int yearTo = 0;
        public String status = "";
        public SortMode sort = SortMode.RELEVANCE;

        public FilterState copy() {
            FilterState out = new FilterState();
            out.sources.addAll(sources);
            out.types.addAll(types);
            out.genres.addAll(genres);
            out.yearFrom = yearFrom;
            out.yearTo = yearTo;
            out.status = value(status);
            out.sort = sort == null ? SortMode.RELEVANCE : sort;
            return out;
        }

        public int activeCount() {
            int count = sources.size() + types.size() + genres.size();
            if (yearFrom > 0 || yearTo > 0 || !value(status).isEmpty()) count++;
            if (sort != SortMode.RELEVANCE) count++;
            return count;
        }

        public boolean matches(Row row) {
            if (row == null) return false;
            if (row.snapshot == null) {
                return sources.isEmpty() && types.isEmpty() && genres.isEmpty()
                        && yearFrom <= 0 && yearTo <= 0 && value(status).isEmpty();
            }
            if (!sources.isEmpty()) {
                boolean sourceMatched = false;
                for (String sourceId : row.sourceIds) {
                    if (sources.contains(sourceId)) { sourceMatched = true; break; }
                }
                if (!sourceMatched) return false;
            }
            if (!types.isEmpty() && !types.contains(value(row.snapshot.kind))) return false;
            if (!genres.isEmpty()) {
                boolean matched = false;
                for (String genre : row.genres) {
                    if (genres.contains(genre)) { matched = true; break; }
                }
                if (!matched) return false;
            }
            Integer year = row.snapshot.year;
            if (yearFrom > 0 && (year == null || year < yearFrom)) return false;
            if (yearTo > 0 && (year == null || year > yearTo)) return false;
            if (!value(status).isEmpty() && !value(status).equalsIgnoreCase(value(row.snapshot.status))) {
                return false;
            }
            return true;
        }
    }

    /** Values are exposed only when present in the loaded data. */
    public static final class FilterOptions {
        public final Set<String> sources = new LinkedHashSet<String>();
        public final Set<String> types = new LinkedHashSet<String>();
        public final Set<String> genres = new LinkedHashSet<String>();
        public final Set<String> statuses = new LinkedHashSet<String>();
        public final List<Integer> years = new ArrayList<Integer>();

        public boolean isEmpty() {
            return sources.isEmpty() && types.isEmpty() && genres.isEmpty()
                    && statuses.isEmpty() && years.isEmpty();
        }
    }

    /** One render-ready result row, including every origin of a merged result. */
    public static final class Row {
        public final SourceTitleSnapshot snapshot;
        public final Models.Anime anime;
        public final List<String> genres;
        public final List<String> sourceIds;
        public final String sourceLabel;
        public final boolean libraryAvailable;
        public double relevanceScore;
        public SearchRanker.Level relevanceLevel = SearchRanker.Level.NO_DATA;
        public int relevanceIndex;
        public int order;
        public boolean inLibrary;

        public Row(SourceTitleSnapshot snapshot, List<String> genres, LibraryGateway gateway) {
            this(snapshot, genres, gateway, null);
        }

        public Row(SourceTitleSnapshot snapshot, List<String> genres, LibraryGateway gateway,
                   List<String> sourceIds) {
            this.snapshot = snapshot;
            this.genres = new ArrayList<String>();
            if (genres != null) for (String genre : genres) {
                if (!value(genre).trim().isEmpty()) this.genres.add(genre);
            }
            this.sourceIds = new ArrayList<String>();
            if (sourceIds != null) for (String sourceId : sourceIds) {
                if (!value(sourceId).isEmpty() && !this.sourceIds.contains(sourceId)) {
                    this.sourceIds.add(sourceId);
                }
            }
            if (this.sourceIds.isEmpty() && snapshot != null && !value(snapshot.source).isEmpty()) {
                this.sourceIds.add(snapshot.source);
            }
            this.anime = toAnime(snapshot);
            this.sourceLabel = sourceLabel(this.sourceIds);
            this.libraryAvailable = gateway != null;
            this.inLibrary = false;
            if (gateway != null && anime.url != null && !anime.url.isEmpty()) {
                try {
                    this.inLibrary = gateway.isInLibrary(anime);
                } catch (RuntimeException ignored) {
                    this.inLibrary = false;
                }
            }
        }

        private static String sourceLabel(List<String> sourceIds) {
            if (sourceIds.isEmpty()) return "Источник не указан";
            StringBuilder out = new StringBuilder();
            for (String sourceId : sourceIds) {
                if (out.length() > 0) out.append(" / ");
                out.append(labelForSource(sourceId));
            }
            return out.toString();
        }
    }

    /** Pure-Java state, filtering, sorting and library action controller. */
    public static final class Controller {
        private final LibraryGateway library;
        private final List<Row> allRows = new ArrayList<Row>();
        private FilterState filters = new FilterState();
        private UnifiedSearch.SearchResult result;
        private String query = "";
        private String error = "";
        private boolean loading;
        private boolean partial;

        public Controller() {
            this(null);
        }

        public Controller(LibraryGateway library) {
            this.library = library;
        }

        public void reset() {
            result = null;
            query = "";
            error = "";
            loading = false;
            partial = false;
            allRows.clear();
        }

        public void setLoading(String query) {
            this.query = value(query);
            this.error = "";
            this.loading = true;
            this.partial = false;
            this.result = null;
            allRows.clear();
        }

        public void setError(String query, String message) {
            this.query = value(query);
            this.error = value(message);
            this.loading = false;
            this.partial = false;
            this.result = null;
            allRows.clear();
        }

        public void setResult(UnifiedSearch.SearchResult result) {
            this.result = result;
            this.query = result == null ? "" : result.query;
            this.error = result == null ? "" : result.error;
            this.loading = false;
            this.partial = false;
            allRows.clear();
            if (result == null) return;
            String rankQuery = result.normalizedQuery.isEmpty() ? result.query : result.normalizedQuery;
            List<SearchRanker.RankedResult> ranked = SearchRanker.rank(rankQuery, result.results);
            int order = 0;
            for (SearchRanker.RankedResult item : ranked) {
                Row row = new Row(item.snapshot, null, library,
                        result.sourceIds(item.snapshot));
                row.relevanceScore = item.score;
                row.relevanceLevel = item.level;
                row.relevanceIndex = item.originalIndex;
                row.order = order++;
                allRows.add(row);
            }
            this.partial = !result.errors.isEmpty() && !allRows.isEmpty();
        }

        /** Alternate plain-Java input, useful for previews and UI contract tests. */
        public void setRows(List<Row> rows) {
            allRows.clear();
            if (rows != null) for (Row row : rows) if (row != null) allRows.add(row);
            int order = 0;
            for (Row row : allRows) row.order = order++;
            result = null;
            query = "";
            error = "";
            loading = false;
            partial = false;
        }

        public List<Row> rows() {
            List<Row> out = new ArrayList<Row>();
            for (Row row : allRows) if (filters.matches(row)) out.add(row);
            sort(out);
            return out;
        }

        public List<Row> allRows() {
            return new ArrayList<Row>(allRows);
        }

        public UiState state() {
            if (loading) return UiState.LOADING;
            if (!allRows.isEmpty()) return UiState.CONTENT;
            if (!error.isEmpty() || (result != null && !result.errors.isEmpty())) return UiState.ERROR;
            return query.isEmpty() ? UiState.IDLE : UiState.EMPTY;
        }

        public boolean isPartial() {
            return partial && !allRows.isEmpty();
        }

        public String errorMessage() {
            if (!error.isEmpty()) return error;
            if (result != null && !result.errors.isEmpty()) return result.errors.get(0).message;
            return "";
        }

        public String query() {
            return query;
        }

        public List<UnifiedSearch.SourceError> sourceErrors() {
            return result == null ? new ArrayList<UnifiedSearch.SourceError>() : result.errors;
        }

        public FilterState filters() {
            return filters.copy();
        }

        public void setFilters(FilterState state) {
            filters = state == null ? new FilterState() : state.copy();
        }

        public FilterOptions filterOptions() {
            FilterOptions out = new FilterOptions();
            Set<Integer> years = new TreeSet<Integer>(Collections.reverseOrder());
            for (Row row : allRows) {
                if (row == null || row.snapshot == null) continue;
                out.sources.addAll(row.sourceIds);
                if (knownKind(row.snapshot.kind)) out.types.add(row.snapshot.kind);
                if (!value(row.snapshot.status).isEmpty()) out.statuses.add(row.snapshot.status);
                if (row.snapshot.year != null && row.snapshot.year > 0) years.add(row.snapshot.year);
                out.genres.addAll(row.genres);
            }
            out.years.addAll(years);
            return out;
        }

        /** Re-read library membership when returning from a title or library screen. */
        public void refreshLibrary() {
            if (library == null) return;
            for (Row row : allRows) {
                if (row == null || row.anime == null || value(row.anime.url).isEmpty()) continue;
                try {
                    row.inLibrary = library.isInLibrary(row.anime);
                } catch (RuntimeException ignored) {
                    row.inLibrary = false;
                }
            }
        }

        public LibraryResult toggleLibrary(Row row) {
            if (row == null || !row.libraryAvailable || row.anime == null
                    || value(row.anime.url).isEmpty()) return LibraryResult.UNAVAILABLE;
            try {
                if (row.inLibrary || library.isInLibrary(row.anime)) {
                    row.inLibrary = true;
                    markLibraryRows(row.anime.url, true);
                    return LibraryResult.ALREADY_PRESENT;
                }
                boolean added = library.addToLibrary(row.anime);
                if (!added && library.isInLibrary(row.anime)) {
                    row.inLibrary = true;
                    markLibraryRows(row.anime.url, true);
                    return LibraryResult.ALREADY_PRESENT;
                }
                row.inLibrary = added;
                if (added) markLibraryRows(row.anime.url, true);
                return added ? LibraryResult.ADDED : LibraryResult.ERROR;
            } catch (RuntimeException e) {
                return LibraryResult.ERROR;
            }
        }

        private void markLibraryRows(String url, boolean value) {
            if (url == null) return;
            for (Row row : allRows) if (url.equals(row.anime.url)) row.inLibrary = value;
        }

        private void sort(List<Row> rows) {
            final SortMode mode = filters.sort == null ? SortMode.RELEVANCE : filters.sort;
            Collections.sort(rows, new Comparator<Row>() {
                @Override public int compare(Row left, Row right) {
                    if (mode == SortMode.YEAR) {
                        int byYear = Integer.compare(year(right), year(left));
                        if (byYear != 0) return byYear;
                    } else if (mode == SortMode.TITLE) {
                        int byTitle = MatchProfile.normalize(left.anime.title)
                                .compareTo(MatchProfile.normalize(right.anime.title));
                        if (byTitle != 0) return byTitle;
                    }
                    int byScore = Double.compare(right.relevanceScore, left.relevanceScore);
                    if (byScore != 0) return byScore;
                    int byLevel = Integer.compare(left.relevanceLevel.ordinal(),
                            right.relevanceLevel.ordinal());
                    if (byLevel != 0) return byLevel;
                    int byRelevanceIndex = Integer.compare(left.relevanceIndex, right.relevanceIndex);
                    if (byRelevanceIndex != 0) return byRelevanceIndex;
                    return Integer.compare(left.order, right.order);
                }
            });
        }

        private static int year(Row row) {
            return row.snapshot != null && row.snapshot.year != null ? row.snapshot.year : -1;
        }
    }

    /** Convert adapter data to the existing card model without inventing metadata. */
    public static Models.Anime toAnime(SourceTitleSnapshot snapshot) {
        Models.Anime out = new Models.Anime();
        if (snapshot == null) return out;
        out.source = value(snapshot.source);
        out.url = value(snapshot.canonicalUrl).isEmpty()
                ? value(snapshot.originalUrl) : value(snapshot.canonicalUrl);
        out.title = value(snapshot.title);
        out.poster = value(snapshot.poster);
        out.status = value(snapshot.status);
        out.season = value(snapshot.seasonKey);
        out.year = snapshot.year == null ? 0 : snapshot.year;
        if (snapshot.episodesTotal > 0) {
            out.episodes = snapshot.episodesAvailable + " из " + snapshot.episodesTotal;
        } else if (snapshot.episodesAvailable > 0) {
            out.episodes = String.valueOf(snapshot.episodesAvailable);
        }
        try {
            out.aid = Integer.parseInt(value(snapshot.sourceKey));
        } catch (NumberFormatException ignored) {
            out.aid = 0;
        }
        return out;
    }

    private static boolean knownKind(String kind) {
        return !value(kind).isEmpty() && !SeasonKind.UNKNOWN.equals(kind) && SeasonKind.isValid(kind);
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    private static String labelForSource(String sourceId) {
        String id = value(sourceId);
        if (Source.ANIMAKIMA.equals(id) || Source.ANIMEGO.equals(id)
                || Source.ANIMEFOX.equals(id) || Source.ALL.equals(id)) {
            return Source.label(id);
        }
        return id;
    }

    /** Android renderer for the pure-Java search contract. */
    public static final class AndroidScreen extends BaseScreen {
        private static SearchHistory sharedHistory;
        private static FilterState sharedFilters;

        private final Controller controller;
        private final SearchHistory searchHistory;
        private EditText input;
        private LinearLayout suggestionsBox;
        private LinearLayout resultsBox;
        private LinearLayout filterRow;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private int gen = 0;
        private boolean focusedOnce = false;
        private List<Models.Anime> suggestions = new ArrayList<Models.Anime>();
        private Runnable debounce;
        private SearchHistory.Request activeRequest;
        private String pendingQuery = "";
        private UnifiedSearch.SearchResult pendingResult;
        private boolean restoring;

        public AndroidScreen(MainActivity act) {
            super(act);
            searchHistory = history();
            controller = new Controller(new LibraryGateway() {
                @Override public boolean isInLibrary(Models.Anime anime) {
                    return anime != null && Store.isFavorite(anime.url);
                }

                @Override public boolean addToLibrary(Models.Anime anime) {
                    return anime != null && Store.toggleFavorite(anime);
                }
            });
            FilterState initial = sharedFilters == null ? new FilterState() : sharedFilters.copy();
            if (sharedFilters == null) {
                String savedSource = Store.searchSource();
                if (!Source.ALL.equals(savedSource)) initial.sources.add(savedSource);
            }
            controller.setFilters(initial);
            SearchHistory.SessionState state = searchHistory.lastState();
            pendingQuery = state.query;
            pendingResult = state.result;
        }

        private static synchronized SearchHistory history() {
            if (sharedHistory == null) {
                sharedHistory = new SearchHistory(new SearchHistory.HistoryStore() {
                    @Override public List<String> load() {
                        return Store.searchHistory();
                    }

                    @Override public void save(List<String> values) {
                        Store.saveSearchHistory(values);
                    }

                    @Override public void clear() {
                        Store.clearSearchHistory();
                    }
                }, new Executor() {
                    @Override public void execute(Runnable command) {
                        Repo.bg(command);
                    }
                });
            }
            return sharedHistory;
        }

        @Override protected View build() {
            LinearLayout root = Theme.linear(act, LinearLayout.VERTICAL);
            root.setBackgroundColor(Theme.COLOR_BG);
            LinearLayout bar = Theme.linear(act, LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setPadding(Theme.dp(act, 6), Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_SM));
            View back = Theme.icon(act, R.drawable.ic_back, Theme.COLOR_ON_BG, 24);
            back.setPadding(Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10));
            back.setContentDescription("Назад");
            back.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { act.onBackPressed(); }
            });
            bar.addView(back, new LinearLayout.LayoutParams(Theme.dp(act, 44), Theme.dp(act, 44)));

            input = Theme.editText(act, "Поиск аниме…");
            input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
            bar.addView(input, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            View action = Theme.icon(act, R.drawable.ic_search, Theme.COLOR_ON_SURFACE_VARIANT, 20);
            action.setPadding(Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10));
            action.setContentDescription("Выполнить поиск");
            action.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { performSearch(); }
            });
            bar.addView(action, new LinearLayout.LayoutParams(Theme.dp(act, 40), Theme.dp(act, 40)));
            root.addView(bar);

            android.widget.HorizontalScrollView filterScroll = new android.widget.HorizontalScrollView(act);
            filterScroll.setHorizontalScrollBarEnabled(false);
            filterRow = Theme.linear(act, LinearLayout.HORIZONTAL);
            filterRow.setPadding(Theme.dp(act, Theme.SPACING_MD), 0, Theme.dp(act, Theme.SPACING_MD), Theme.dp(act, 4));
            filterScroll.addView(filterRow);
            root.addView(filterScroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            updateFilterBar();

            ScrollView scroll = new ScrollView(act);
            scroll.setFillViewport(true);
            scroll.setClipToPadding(false);
            LinearLayout column = Theme.linear(act, LinearLayout.VERTICAL);
            column.setPadding(0, Theme.dp(act, Theme.SPACING_SM), 0, Theme.dp(act, 28));
            scroll.addView(column, new ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            suggestionsBox = Theme.linear(act, LinearLayout.VERTICAL);
            suggestionsBox.setPadding(Theme.dp(act, Theme.SPACING_MD), 0, Theme.dp(act, Theme.SPACING_MD), 0);
            column.addView(suggestionsBox, Theme.match());
            resultsBox = Theme.linear(act, LinearLayout.VERTICAL);
            resultsBox.setPadding(Theme.dp(act, Theme.SPACING_MD), 0, Theme.dp(act, Theme.SPACING_MD), 0);
            column.addView(resultsBox, Theme.match());
            root.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
                @Override public boolean onEditorAction(TextView v, int actionId,
                                                        android.view.KeyEvent event) {
                    if (actionId == EditorInfo.IME_ACTION_SEARCH
                            || actionId == EditorInfo.IME_ACTION_DONE
                            || actionId == EditorInfo.IME_ACTION_GO) {
                        performSearch();
                        return true;
                    }
                    return false;
                }
            });
            input.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) {
                    onQueryChanged(s == null ? "" : s.toString());
                }
            });
            if (!pendingQuery.isEmpty()) {
                restoring = true;
                input.setText(pendingQuery);
                input.setSelection(pendingQuery.length());
                restoring = false;
            }
            return root;
        }

        private String sanitize(String value) {
            if (value == null) return "";
            StringBuilder out = new StringBuilder();
            boolean whitespace = false;
            for (int i = 0; i < value.length() && out.length() < 80; i++) {
                char c = value.charAt(i);
                if (c < 32) continue;
                if (Character.isWhitespace(c)) {
                    whitespace = true;
                } else {
                    if (whitespace && out.length() > 0) out.append(' ');
                    whitespace = false;
                    out.append(c);
                }
            }
            return out.toString().trim();
        }

        private void onQueryChanged(String raw) {
            final String query = sanitize(raw);
            if (restoring) return;
            pendingQuery = "";
            pendingResult = null;
            gen++;
            cancelActiveRequest();
            controller.reset();
            if (debounce != null) handler.removeCallbacks(debounce);
            resultsBox.removeAllViews();
            if (query.length() < 2) {
                renderHistory();
                return;
            }
            suggestionsBox.removeAllViews();
            debounce = new Runnable() {
                @Override public void run() { fetchSuggestions(query); }
            };
            handler.postDelayed(debounce, 320);
        }

        private void renderHistory() {
            suggestionsBox.removeAllViews();
            List<String> history = searchHistory.history();
            if (history.isEmpty()) {
                TextView hint = Theme.text(act, "Введите название аниме или выберите фильтры",
                        Theme.TEXT_BODY, Theme.COLOR_ON_SURFACE_VARIANT, false);
                hint.setPadding(0, Theme.dp(act, 6), 0, 0);
                suggestionsBox.addView(hint);
                return;
            }
            TextView title = Theme.text(act, "Недавние запросы", Theme.TEXT_LABEL,
                    Theme.COLOR_ON_SURFACE_VARIANT, true);
            title.setPadding(0, 0, 0, Theme.dp(act, 10));
            suggestionsBox.addView(title);
            FlowLayout historyFlow = new FlowLayout(act);
            historyFlow.setGaps(Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_SM));
            suggestionsBox.addView(historyFlow, Theme.match());
            for (final String query : history) {
                TextView row = Theme.chip(act, query, false);
                row.setContentDescription(row.getText());
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        input.setText(query);
                        input.setSelection(query.length());
                        performSearch();
                    }
                });
                historyFlow.addView(row);
            }
            TextView clear = Theme.pillButton(act, "Очистить историю", false, true, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    searchHistory.clear();
                    pendingQuery = "";
                    pendingResult = null;
                    renderHistory();
                }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = Theme.dp(act, Theme.SPACING_MD);
            suggestionsBox.addView(clear, clp);
        }

        private void fetchSuggestions(final String query) {
            final int requestGen = gen;
            Repo.searchSuggest(query, new Repo.Cb<List<Models.Anime>>() {
                @Override public void ok(List<Models.Anime> value, boolean stale) {
                    if (requestGen != gen) return;
                    suggestions = value == null ? new ArrayList<Models.Anime>() : value;
                    renderSuggestions();
                }

                @Override public void fail(String message) {
                    if (requestGen != gen) return;
                    suggestionsBox.removeAllViews();
                }
            });
        }

        private void renderSuggestions() {
            suggestionsBox.removeAllViews();
            if (suggestions.isEmpty()) {
                suggestionsBox.addView(Theme.text(act, "Подсказок нет", Theme.TEXT_BODY_SMALL, Theme.COLOR_ON_SURFACE_VARIANT, false));
                return;
            }
            TextView title = Theme.text(act, "Подсказки", Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, true);
            title.setPadding(0, 0, 0, Theme.dp(act, 10));
            suggestionsBox.addView(title);
            FlowLayout flow = new FlowLayout(act);
            flow.setGaps(Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_SM));
            suggestionsBox.addView(flow, Theme.match());
            for (final Models.Anime anime : suggestions) {
                TextView row = Theme.chip(act, anime.title + sourceSuffix(anime.source), false);
                row.setContentDescription(row.getText());
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { act.openTitle(anime); }
                });
                flow.addView(row);
            }
        }

        private static String sourceSuffix(String source) {
            return value(source).isEmpty() ? "" : " · " + labelForSource(source);
        }

        private void performSearch() {
            final String query = sanitize(input.getText() == null ? "" : input.getText().toString());
            if (query.isEmpty()) {
                Ui.toast(act, "Введите название аниме");
                return;
            }
            hideKeyboard();
            input.clearFocus();
            final SearchHistory.Request previous = activeRequest;
            final boolean joinActive = previous != null && !previous.isDone()
                    && previous.getKey().equals(UnifiedSearch.normalizeQuery(query));
            final int my = ++gen;
            if (!joinActive) cancelActiveRequest();
            if (debounce != null) handler.removeCallbacks(debounce);
            suggestionsBox.removeAllViews();
            controller.setLoading(query);
            renderResults();
            activeRequest = searchHistory.execute(query, new SearchHistory.SearchTask() {
                @Override public UnifiedSearch.SearchResult execute(String value) {
                    return new UnifiedSearch(
                            SourceRegistry.createDefault(new HttpGateway())).search(value);
                }
            }, new SearchHistory.Callback() {
                @Override public void onSuccess(final UnifiedSearch.SearchResult result,
                                                 boolean cached) {
                    Repo.ui(new Runnable() {
                        @Override public void run() {
                            if (my == gen) {
                                activeRequest = null;
                                controller.setResult(result);
                                renderResults();
                            }
                        }
                    });
                }

                @Override public void onError(final String message) {
                    Repo.ui(new Runnable() {
                        @Override public void run() {
                            if (my == gen) {
                                activeRequest = null;
                                controller.setError(query, message);
                                renderResults();
                            }
                        }
                    });
                }
            });
            if (joinActive && previous != null) previous.cancel();
        }

        private void cancelActiveRequest() {
            if (activeRequest != null) {
                activeRequest.cancel();
                activeRequest = null;
            }
        }

        private void renderResults() {
            if (resultsBox == null) return;
            resultsBox.removeAllViews();
            updateFilterBar();
            UiState state = controller.state();
            if (state == UiState.LOADING) {
                resultsBox.addView(Theme.loadingView(act, "Ищем «" + controller.query() + "»…"));
                return;
            }
            if (state == UiState.ERROR) {
                resultsBox.addView(Theme.errorState(act, controller.errorMessage(),
                        new View.OnClickListener() {
                            @Override public void onClick(View v) { performSearch(); }
                        }));
                return;
            }
            if (state == UiState.IDLE || state == UiState.EMPTY) {
                resultsBox.addView(Theme.emptyState(act, R.drawable.ic_search,
                        "Ничего не найдено", "Попробуйте другой запрос или измените фильтры."));
                return;
            }
            if (controller.isPartial()) {
                TextView partial = Theme.noticeCard(act, "Частично: некоторые источники недоступны ("
                        + controller.sourceErrors().size() + ")", false);
                partial.setTextColor(Theme.COLOR_WARNING);
                LinearLayout.LayoutParams plp = Theme.match();
                plp.bottomMargin = Theme.dp(act, Theme.SPACING_SM);
                resultsBox.addView(partial, plp);
            }
            List<Row> rows = controller.rows();
            if (rows.isEmpty()) {
                resultsBox.addView(Theme.emptyState(act, R.drawable.ic_search,
                        "Нет результатов с такими фильтрами", "Измените или сбросьте фильтры."));
                return;
            }
            TextView count = Theme.text(act, "Найдено: " + rows.size(), Theme.TEXT_LABEL,
                    Theme.COLOR_ON_SURFACE_VARIANT, true);
            count.setPadding(Theme.dp(act, 2), 0, 0, Theme.dp(act, Theme.SPACING_SM));
            resultsBox.addView(count);
            fillResults(rows);
        }

        private void fillResults(List<Row> rows) {
            for (final Row row : rows) {
                final Models.Anime anime = row.anime;
                View.OnClickListener open = new View.OnClickListener() {
                    @Override public void onClick(View v) { act.openTitle(anime); }
                };
                View.OnClickListener library = new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        LibraryResult result = controller.toggleLibrary(row);
                        if (result == LibraryResult.ADDED) Ui.toast(act, "Добавлено в библиотеку");
                        else if (result == LibraryResult.ALREADY_PRESENT) {
                            Ui.toast(act, "Уже в библиотеке");
                        } else Ui.toast(act, "Не удалось добавить в библиотеку");
                        renderResults();
                    }
                };
                LinearLayout card = Cards.searchResultRow(act, anime, resultMeta(row),
                        row.sourceLabel, row.inLibrary, row.libraryAvailable, open, library);
                LinearLayout.LayoutParams lp = Theme.match();
                lp.bottomMargin = Theme.dp(act, Theme.SPACING_SM);
                resultsBox.addView(card, lp);
            }
        }

        /** Secondary line under the title: year, type, status and episode count when known. */
        private static String resultMeta(Row row) {
            if (row == null || row.snapshot == null) return "";
            StringBuilder sb = new StringBuilder();
            SourceTitleSnapshot s = row.snapshot;
            if (s.year != null && s.year > 0) sb.append(s.year);
            String kind = kindLabel(s.kind);
            if (!kind.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(kind);
            }
            String status = Models.statusLabel(s.status);
            if (!value(status).trim().isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(status.trim());
            }
            if (s.episodesTotal > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(s.episodesAvailable).append(" из ").append(s.episodesTotal).append(" эп.");
            } else if (s.episodesAvailable > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append("Эп.: ").append(s.episodesAvailable);
            }
            return sb.toString();
        }

        private static String kindLabel(String kind) {
            if (SeasonKind.FILM.equals(kind)) return "Фильм";
            if (SeasonKind.OVA.equals(kind)) return "OVA";
            if (SeasonKind.SPECIAL.equals(kind)) return "Спешл";
            if (SeasonKind.SEASON.equals(kind)) return "Сериал";
            return "";
        }

        private void updateFilterBar() {
            if (filterRow == null) return;
            filterRow.removeAllViews();
            FilterState filters = controller.filters();
            TextView filter = Theme.chip(act, "Фильтры" + (filters.activeCount() > 0
                    ? " · " + filters.activeCount() : ""), filters.activeCount() > 0);
            filter.setContentDescription(filter.getText());
            filter.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showFilterDialog(); }
            });
            filterRow.addView(filter);
            TextView sort = Theme.chip(act, "Сортировка: " + sortLabel(filters.sort), false);
            sort.setContentDescription(sort.getText());
            sort.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showSortDialog(); }
            });
            filterRow.addView(sort);
        }

        private static String sortLabel(SortMode mode) {
            if (mode == SortMode.YEAR) return "по году";
            if (mode == SortMode.TITLE) return "по названию";
            return "по релевантности";
        }

        private void showSortDialog() {
            final FilterState state = controller.filters();
            final SortMode[] modes = {SortMode.RELEVANCE, SortMode.YEAR, SortMode.TITLE};
            String[] labels = {"По релевантности", "По году (новые)", "По названию"};
            int checked = state.sort == SortMode.YEAR ? 1 : state.sort == SortMode.TITLE ? 2 : 0;
            Theme.dialogBuilder(act).setTitle("Сортировка")
                    .setSingleChoiceItems(labels, checked, new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface dialog, int which) {
                            state.sort = modes[which];
                            controller.setFilters(state);
                            renderResults();
                            dialog.dismiss();
                        }
                    }).show();
        }

        private void showFilterDialog() {
            final FilterState state = controller.filters();
            final FilterOptions options = controller.filterOptions();
            // Source capabilities are known before the first request; other
            // filter values remain data-derived and appear only after loading.
            for (String sourceId : SourceRegistry.knownSourceIds()) options.sources.add(sourceId);
            final LinearLayout box = Theme.dialogContent(act);
            if (options.isEmpty()) {
                box.addView(Theme.muted(act, "Фильтры появятся после загрузки данных", Theme.TEXT_BODY));
            }
            if (!options.sources.isEmpty()) {
                addFilterSection(box, "Источник", options.sources, state.sources, true);
            }
            addFilterSection(box, "Тип", options.types, state.types, false);
            if (!options.genres.isEmpty()) {
                addFilterSection(box, "Жанры", options.genres, state.genres, false);
            }
            if (!options.statuses.isEmpty()) {
                addStatusSection(box, options.statuses, state);
            }
            final EditText yearFrom = Theme.editText(act, "От");
            final EditText yearTo = Theme.editText(act, "До");
            yearFrom.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            yearTo.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            if (state.yearFrom > 0) yearFrom.setText(String.valueOf(state.yearFrom));
            if (state.yearTo > 0) yearTo.setText(String.valueOf(state.yearTo));
            if (!options.years.isEmpty()) {
                box.addView(filterSectionLabel("Год выхода"));
                LinearLayout yearRow = Theme.linear(act, LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams ylp = Theme.match();
                ylp.topMargin = Theme.dp(act, Theme.SPACING_SM);
                box.addView(yearRow, ylp);
                yearRow.addView(yearFrom, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                View gap = new View(act);
                yearRow.addView(gap, new LinearLayout.LayoutParams(Theme.dp(act, 10), 1));
                yearRow.addView(yearTo, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            ScrollView scroll = new ScrollView(act);
            scroll.setClipToPadding(false);
            scroll.addView(box, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            Theme.dialogBuilder(act).setTitle("Фильтры поиска").setView(scroll)
                    .setPositiveButton("Применить", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface dialog, int which) {
                            state.yearFrom = parseYear(yearFrom.getText());
                            state.yearTo = parseYear(yearTo.getText());
                            if (state.yearFrom > 0 && state.yearTo > 0
                                    && state.yearFrom > state.yearTo) {
                                int tmp = state.yearFrom;
                                state.yearFrom = state.yearTo;
                                state.yearTo = tmp;
                            }
                            controller.setFilters(state);
                            persistSource(state);
                            renderResults();
                        }
                    }).setNeutralButton("Сбросить", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface dialog, int which) {
                            FilterState reset = new FilterState();
                            reset.sort = state.sort;
                            controller.setFilters(reset);
                            persistSource(reset);
                            renderResults();
                        }
                    }).setNegativeButton("Отмена", null).show();
        }

        private TextView filterSectionLabel(String title) {
            TextView label = Theme.text(act, title, Theme.TEXT_BODY, Theme.COLOR_ON_BG, true);
            LinearLayout.LayoutParams lp = Theme.match();
            lp.topMargin = Theme.dp(act, 14);
            label.setLayoutParams(lp);
            return label;
        }

        private FlowLayout filterFlow(LinearLayout box) {
            FlowLayout flow = new FlowLayout(act);
            flow.setGaps(Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_SM));
            LinearLayout.LayoutParams lp = Theme.match();
            lp.topMargin = Theme.dp(act, Theme.SPACING_SM);
            box.addView(flow, lp);
            return flow;
        }

        private void addFilterSection(LinearLayout box, String title, Set<String> values,
                                      final Set<String> target, boolean clearable) {
            if (values.isEmpty() && !clearable) return;
            box.addView(filterSectionLabel(title));
            FlowLayout flow = filterFlow(box);
            final List<TextView> chips = new ArrayList<TextView>();
            final List<String> keys = new ArrayList<String>();
            if (clearable) {
                final TextView all = Theme.chip(act, "Все", target.isEmpty());
                all.setContentDescription(all.getText());
                chips.add(all);
                keys.add(null);
                all.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        target.clear();
                        refreshMultiChips(chips, keys, target);
                    }
                });
                flow.addView(all);
            }
            for (final String value : values) {
                TextView chip = Theme.chip(act, value, target.contains(value));
                chip.setContentDescription(chip.getText());
                chips.add(chip);
                keys.add(value);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (!target.add(value)) target.remove(value);
                        refreshMultiChips(chips, keys, target);
                    }
                });
                flow.addView(chip);
            }
        }

        private static void refreshMultiChips(List<TextView> chips, List<String> keys,
                                              Set<String> target) {
            for (int i = 0; i < chips.size(); i++) {
                String key = keys.get(i);
                boolean selected = key == null ? target.isEmpty() : target.contains(key);
                Theme.setChipSelected(chips.get(i), selected);
            }
        }

        private void addStatusSection(LinearLayout box, Set<String> values,
                                      final FilterState state) {
            if (values.isEmpty()) return;
            box.addView(filterSectionLabel("Статус"));
            FlowLayout flow = filterFlow(box);
            final List<TextView> chips = new ArrayList<TextView>();
            final List<String> keys = new ArrayList<String>();
            for (final String value : values) {
                TextView chip = Theme.chip(act, value, value.equalsIgnoreCase(state.status));
                chip.setContentDescription(chip.getText());
                chips.add(chip);
                keys.add(value);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        state.status = state.status.equalsIgnoreCase(value) ? "" : value;
                        for (int i = 0; i < chips.size(); i++) {
                            Theme.setChipSelected(chips.get(i),
                                    keys.get(i).equalsIgnoreCase(state.status));
                        }
                    }
                });
                flow.addView(chip);
            }
        }

        private static int parseYear(CharSequence value) {
            try {
                int year = Integer.parseInt(value.toString().trim());
                return year >= 1900 && year <= 2099 ? year : 0;
            } catch (Exception e) {
                return 0;
            }
        }

        private void persistSource(FilterState state) {
            if (state.sources.size() == 1) Store.setSearchSource(state.sources.iterator().next());
            else Store.setSearchSource(Source.ALL);
        }

        private void hideKeyboard() {
            InputMethodManager imm = (InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        }

        private static String messageOf(Throwable error) {
            if (error == null) return "Неизвестная ошибка";
            String message = error.getMessage();
            return message == null || message.isEmpty() ? error.getClass().getSimpleName() : message;
        }

        @Override public void onShow() {
            super.onShow();
            if (input != null) {
                String current = sanitize(input.getText() == null ? "" : input.getText().toString());
                if (current.isEmpty()) {
                    renderHistory();
                } else if (controller.state() == UiState.IDLE && !pendingQuery.isEmpty()) {
                    UnifiedSearch.SearchResult restored = pendingResult;
                    if (restored == null) restored = searchHistory.getCached(current);
                    if (restored != null) {
                        controller.setResult(restored);
                        renderResults();
                    } else {
                        performSearch();
                    }
                } else if (controller.state() != UiState.IDLE) {
                    controller.refreshLibrary();
                    renderResults();
                }
            }
            sharedFilters = controller.filters();
            if (!focusedOnce) {
                focusedOnce = true;
                input.postDelayed(new Runnable() {
                    @Override public void run() {
                        input.requestFocus();
                        InputMethodManager imm = (InputMethodManager) act.getSystemService(
                                Context.INPUT_METHOD_SERVICE);
                        if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
                    }
                }, 180);
            }
        }

        @Override public void onHide() {
            sharedFilters = controller.filters();
        }

        @Override public void destroy() {
            cancelActiveRequest();
            sharedFilters = controller.filters();
            gen++;
            handler.removeCallbacksAndMessages(null);
            super.destroy();
        }
    }
}
