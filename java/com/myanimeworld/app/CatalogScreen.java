package com.myanimeworld.app;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.myanimeworld.app.ui.Theme;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Catalog tab: categories, persisted filters/sorting, genre quick chips, paginated grid, ongoings hub. */
public class CatalogScreen extends BaseScreen {
    private static final String[] TAB_LABELS = {"Сериалы", "Фильмы", "OVA", "Онгоинги", "Анонсы"};
    private static final String[] TAB_PATHS = {"/serials/", "/films/", "/ova/", null, "/announcement/"};
    private static final int TAB_ONGOINGS = 3;

    private static final int[] MIN_EP_VALUES = {0, 12, 24, 50, 100};
    private static final String[] MIN_EP_LABELS = {"Любое", "12+", "24+", "50+", "100+"};
    private static final int[] MIN_RATING_VALUES = {0, 6, 7, 8, 9};
    private static final String[] MIN_RATING_LABELS = {"Любой", "6+", "7+", "8+", "9+"};

    private ScrollView sv;
    private LinearLayout content;
    private HorizontalScrollView tabScroll;
    private LinearLayout tabRow;
    private HorizontalScrollView filterScroll;
    private LinearLayout filterRow;
    private HorizontalScrollView activeScroll;
    private LinearLayout activeRow;
    private HorizontalScrollView genreScroll;
    private LinearLayout genreRow;
    private HorizontalScrollView afSectionScroll;
    private LinearLayout afSectionRow;
    private String afSection = "/anime/"; // AnimeFox: /anime/ or /hentai/
    private final TextView[] tabChips = new TextView[TAB_LABELS.length];

    private LinearLayout filtersToggleRow;
    private TextView filtersToggleText;
    private ImageView filtersToggleIcon;
    private LinearLayout filtersBody;
    private boolean filtersExpanded = false;

    private int activeTab = 0;
    private CatalogFilters filters = new CatalogFilters();
    private List<Models.Genre> genres = new ArrayList<>();
    private boolean genresRequested = false;
    private List<Models.Genre> altGenres = new ArrayList<Models.Genre>();
    private final LinkedHashSet<String> selectedAltGenres = new LinkedHashSet<String>();
    private boolean altGenresRequested = false;
    private String altGenresSource = "";

    private final List<Models.Anime> items = new ArrayList<>();
    private LinearLayout grid;
    private LinearLayout footer;
    private int page = 0;
    private boolean hasNext = true;
    private boolean loading = false;
    private int seq = 0;
    private String lastSource = "";
    private boolean started = false;
    private boolean forceNext = false;
    private boolean ongoingsLoaded = false;
    private int altPage = 1;
    private boolean altHasNext = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable pendingReload;

    public CatalogScreen(MainActivity act) {
        super(act);
        filters = Store.catalogFilters();
        filtersExpanded = filters != null && (filters.activeCount() > 0 || !"default".equals(filters.sort));
    }

    @Override protected View build() {
        LinearLayout rootCol = Theme.linear(act, LinearLayout.VERTICAL);
        rootCol.setBackgroundColor(Theme.COLOR_BG);

        // header
        LinearLayout header = Theme.linear(act, LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Theme.dp(act, 16), Theme.dp(act, 14), Theme.dp(act, 8), Theme.dp(act, 4));
        TextView h1 = Theme.title(act, "Каталог", 25);
        header.addView(h1, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView refresh = Theme.icon(act, R.drawable.ic_refresh, Theme.COLOR_ON_BG, 22);
        refresh.setPadding(Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10));
        refresh.setBackground(Theme.ripple(Theme.COLOR_SURFACE, 50, act));
        refresh.setContentDescription("Обновить каталог");
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                forceNext = true;
                if (activeTab == TAB_ONGOINGS) loadOngoings(true);
                else reload();
            }
        });
        header.addView(refresh, new LinearLayout.LayoutParams(Theme.dp(act, 44), Theme.dp(act, 44)));
        ImageView calendar = Theme.icon(act, R.drawable.ic_calendar, Theme.COLOR_ON_BG, 22);
        calendar.setPadding(Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10));
        calendar.setBackground(Theme.ripple(Theme.COLOR_SURFACE, 50, act));
        calendar.setContentDescription("Открыть расписание");
        calendar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { act.openSchedule(); }
        });
        header.addView(calendar, new LinearLayout.LayoutParams(Theme.dp(act, 44), Theme.dp(act, 44)));
        ImageView search = Theme.icon(act, R.drawable.ic_search, Theme.COLOR_ON_BG, 24);
        search.setPadding(Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 10));
        search.setBackground(Theme.ripple(Theme.COLOR_SURFACE, 50, act));
        search.setContentDescription("Открыть поиск");
        search.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { act.openSearch(); }
        });
        header.addView(search, new LinearLayout.LayoutParams(Theme.dp(act, 44), Theme.dp(act, 44)));
        rootCol.addView(header);

        // category chips
        tabScroll = new HorizontalScrollView(act);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        tabRow.setPadding(Theme.dp(act, 16), Theme.dp(act, 4), Theme.dp(act, 16), Theme.dp(act, 6));
        for (int i = 0; i < TAB_LABELS.length; i++) {
            final int idx = i;
            TextView chip = Theme.chip(act, TAB_LABELS[i], i == activeTab);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Theme.dp(act, 8);
            tabRow.addView(chip, lp);
            tabChips[i] = chip;
            chip.setContentDescription(chip.getText());
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selectTab(idx); }
            });
        }
        tabScroll.addView(tabRow);
        rootCol.addView(tabScroll);

        // filters/genres block (collapsible)
        filtersToggleRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        filtersToggleRow.setGravity(Gravity.CENTER_VERTICAL);
        filtersToggleRow.setPadding(Theme.dp(act, 16), Theme.dp(act, 2), Theme.dp(act, 16), Theme.dp(act, 2));
        filtersToggleRow.setBackground(Theme.ripple(Theme.COLOR_TRANSPARENT, 10, act));
        filtersToggleRow.setContentDescription("Фильтры и жанры");
        filtersToggleText = Theme.text(act, "Фильтры и жанры", 14, Theme.COLOR_ON_BG, true);
        filtersToggleRow.addView(filtersToggleText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        filtersToggleIcon = Theme.icon(act, R.drawable.ic_chevron_down, Theme.COLOR_ON_SURFACE_VARIANT, 20);
        filtersToggleRow.addView(filtersToggleIcon, new LinearLayout.LayoutParams(Theme.dp(act, 20), Theme.dp(act, 20)));
        filtersToggleRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                filtersExpanded = !filtersExpanded;
                updateFiltersVisibility();
            }
        });
        rootCol.addView(filtersToggleRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // active filter summary chips (visible when present, even when collapsed)
        activeScroll = new HorizontalScrollView(act);
        activeScroll.setHorizontalScrollBarEnabled(false);
        activeScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        activeRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        activeRow.setPadding(Theme.dp(act, 16), Theme.dp(act, 0), Theme.dp(act, 16), Theme.dp(act, 4));
        activeScroll.addView(activeRow);
        activeScroll.setVisibility(View.GONE);
        rootCol.addView(activeScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        filtersBody = Theme.linear(act, LinearLayout.VERTICAL);

        // filter bar: filters / sort / reset
        filterScroll = new HorizontalScrollView(act);
        filterScroll.setHorizontalScrollBarEnabled(false);
        filterScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        filterRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        filterRow.setPadding(Theme.dp(act, 16), Theme.dp(act, 0), Theme.dp(act, 16), Theme.dp(act, 4));
        filterScroll.addView(filterRow);
        filtersBody.addView(filterScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // genre chips
        genreScroll = new HorizontalScrollView(act);
        genreScroll.setHorizontalScrollBarEnabled(false);
        genreRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        genreRow.setPadding(Theme.dp(act, 16), Theme.dp(act, 2), Theme.dp(act, 16), Theme.dp(act, 8));
        genreScroll.addView(genreRow);
        genreScroll.setVisibility(View.GONE);
        filtersBody.addView(genreScroll);

        rootCol.addView(filtersBody, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // AnimeFox section selector (Anime / Hentai)
        afSectionScroll = new HorizontalScrollView(act);
        afSectionScroll.setHorizontalScrollBarEnabled(false);
        afSectionScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        afSectionRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        afSectionRow.setPadding(Theme.dp(act, 16), Theme.dp(act, 2), Theme.dp(act, 16), Theme.dp(act, 6));
        afSectionScroll.addView(afSectionRow);
        afSectionScroll.setVisibility(View.GONE);
        rootCol.addView(afSectionScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rebuildAfSectionRow();

        // scrollable content
        sv = new ScrollView(act);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        content = Theme.linear(act, LinearLayout.VERTICAL);
        content.setPadding(0, Theme.dp(act, 4), 0, Theme.dp(act, 28));
        sv.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int scrollX, int scrollY, int oldScrollX, int oldScrollY) {
                if (scrollY > oldScrollY && !loading && activeTab != TAB_ONGOINGS) {
                    View child = sv.getChildAt(0);
                    if (child != null && scrollY + sv.getHeight() + Theme.dp(act, 420) >= child.getBottom()) {
                        if (isAltCatalog()) {
                            if (altHasNext) loadAltCatalogPage(altPage + 1, seq, true);
                        } else if (hasNext && !hasClientRefine()) {
                            loadPage(page + 1, seq, true);
                        }
                    }
                }
            }
        });
        rootCol.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        rebuildFilterBar();
        return rootCol;
    }

    private boolean hasClientRefine() {
        return filters.activeClientCount() > 0 || !"default".equals(filters.sort);
    }

    @Override public void onShow() {
        updateControlsVisibility();
        if (!genresRequested) loadGenres();
        String src = Store.searchSource();
        boolean sourceChanged = (lastSource != null && !lastSource.isEmpty() && !lastSource.equals(src));
        if (!started || sourceChanged) {
            started = true;
            lastSource = src;
            if (activeTab == TAB_ONGOINGS && Source.ANIMAKIMA.equals(src)) loadOngoings(false);
            else reload();
        } else {
            rebuildFilterBar();
            // library/downloads could have changed while the tab was hidden: refresh client-side filters
            if (activeTab != TAB_ONGOINGS) {
                if (Source.ANIMAKIMA.equals(src)) {
                    if (hasClientRefine() && grid != null && !items.isEmpty()) reapplyClient();
                    else if (hasClientRefine()) reload();
                } else {
                    if (!items.isEmpty() && (hasClientRefine() || filters.activeCount() > 0)) reapplyClient();
                }
            }
        }
    }

    /** Preselect a genre (from a genre chip on another screen) and reload. */
    public void presetGenre(String genreName) {
        if (genreName == null || genreName.isEmpty()) return;
        filters.genres.clear();
        filters.genres.add(genreName);
        saveFilters();
        view(); // make sure the screen is built
        rebuildFilterBar();
        if (activeTab == TAB_ONGOINGS) selectTab(0);
        rebuildGenreChips();
        started = true;
        reload();
    }

    private void saveFilters() {
        Store.saveCatalogFilters(filters);
    }

    // ------------------------------------------------------------- genres

    private void loadAltGenresIfNeeded() {
        final String src = Store.searchSource();
        if (!Source.ANIMEGO.equals(src)) {
            altGenresRequested = false;
            altGenresSource = "";
            altGenres = new ArrayList<Models.Genre>();
            selectedAltGenres.clear();
            rebuildAltGenreChips();
            return;
        }
        if (altGenresRequested && src.equals(altGenresSource)) return;
        altGenresRequested = true;
        altGenresSource = src;
        AltRepo.animeGoGenres(new Repo.Cb<List<Models.Genre>>() {
            @Override public void ok(List<Models.Genre> value, boolean stale) {
                altGenres = value == null ? new ArrayList<Models.Genre>() : value;
                rebuildAltGenreChips();
                updateFiltersVisibility();
            }
            @Override public void fail(String message) { /* silent, filters still work */ }
        });
    }

    private void rebuildAltGenreChips() {
        if (genreRow == null) return;
        if (!Source.ANIMEGO.equals(Store.searchSource())) return;
        genreRow.removeAllViews();
        if (altGenres.isEmpty()) {
            genreScroll.setVisibility(View.GONE);
            return;
        }
        // "All genres" chip
        final TextView all = Theme.chip(act, "Все жанры", selectedAltGenres.isEmpty());
        all.setContentDescription(all.getText());
        all.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (selectedAltGenres.isEmpty()) return;
                selectedAltGenres.clear();
                rebuildAltGenreChips();
                reload();
            }
        });
        LinearLayout.LayoutParams lp0 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp0.rightMargin = Theme.dp(act, 8);
        genreRow.addView(all, lp0);
        for (final Models.Genre g : altGenres) {
            final boolean sel = selectedAltGenres.contains(g.slug);
            TextView chip = Theme.chip(act, g.name, sel);
            chip.setContentDescription(chip.getText());
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (selectedAltGenres.contains(g.slug)) selectedAltGenres.remove(g.slug);
                    else selectedAltGenres.add(g.slug);
                    rebuildAltGenreChips();
                    reload();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Theme.dp(act, 8);
            genreRow.addView(chip, lp);
        }
        updateFiltersVisibility();
    }

    private void loadGenres() {
        genresRequested = true;
        Repo.genres(false, new Repo.Cb<List<Models.Genre>>() {
            @Override public void ok(List<Models.Genre> value, boolean stale) {
                genres = value;
                if (!genres.isEmpty()) {
                    rebuildGenreChips();
                    updateControlsVisibility();
                }
            }

            @Override public void fail(String message) {
                genresRequested = false; // try again next time the tab is shown
            }
        });
    }

    private void rebuildGenreChips() {
        if (genreRow == null) return;
        genreRow.removeAllViews();
        final Set<String> selected = filters.genres;
        TextView all = Theme.chip(act, "Все жанры", selected.isEmpty());
        all.setContentDescription(all.getText());
        all.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (selected.isEmpty()) return;
                selected.clear();
                saveFilters();
                rebuildGenreChips();
                rebuildFilterBar();
                scheduleReload();
            }
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.rightMargin = Theme.dp(act, 8);
        genreRow.addView(all, alp);
        for (final Models.Genre g : genres) {
            boolean sel = selected.contains(g.name);
            TextView chip = Theme.chip(act, g.name, sel);
            chip.setTextSize(12);
            chip.setPadding(Theme.dp(act, 12), Theme.dp(act, 6), Theme.dp(act, 12), Theme.dp(act, 6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Theme.dp(act, 8);
            genreRow.addView(chip, lp);
            chip.setContentDescription(chip.getText());
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (selected.contains(g.name)) selected.remove(g.name);
                    else selected.add(g.name);
                    saveFilters();
                    rebuildGenreChips();
                    rebuildFilterBar();
                    scheduleReload();
                }
            });
        }
        // if a preset genre is not present in the list yet, show it as selected
        for (final String name : selected) {
            boolean known = false;
            for (Models.Genre g : genres) if (g.name.equals(name)) { known = true; break; }
            if (!known) {
                TextView chip = Theme.chip(act, name, true);
                chip.setTextSize(12);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.rightMargin = Theme.dp(act, 8);
                genreRow.addView(chip, lp);
                chip.setContentDescription(chip.getText());
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        selected.remove(name);
                        saveFilters();
                        rebuildGenreChips();
                        rebuildFilterBar();
                        scheduleReload();
                    }
                });
            }
        }
    }

    private void scheduleReload() {
        if (pendingReload != null) handler.removeCallbacks(pendingReload);
        pendingReload = new Runnable() {
            @Override public void run() { reload(); }
        };
        handler.postDelayed(pendingReload, 280);
    }

    // ------------------------------------------------------------ filter bar

    private static String join(Iterable<String> parts, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(sep);
            sb.append(p);
        }
        return sb.toString();
    }

    private String altGenreName(String slug) {
        if (slug == null) return "";
        for (Models.Genre g : altGenres) {
            if (slug.equals(g.slug)) return g.name;
        }
        return slug;
    }

    private List<String> activeSummary() {
        List<String> out = new ArrayList<String>();
        if (!filters.genres.isEmpty()) out.add("Жанры: " + join(filters.genres, ", "));
        if (Source.ANIMEGO.equals(Store.searchSource()) && !selectedAltGenres.isEmpty()) {
            ArrayList<String> names = new ArrayList<String>();
            for (String s : selectedAltGenres) names.add(altGenreName(s));
            out.add("Жанры: " + join(names, ", "));
        }
        if (filters.yearFrom > 0 || filters.yearTo > 0) {
            String y;
            if (filters.yearFrom > 0 && filters.yearTo > 0) y = filters.yearFrom + "–" + filters.yearTo;
            else if (filters.yearFrom > 0) y = "с " + filters.yearFrom;
            else y = "по " + filters.yearTo;
            out.add("Год: " + y);
        }
        if (!filters.ages.isEmpty()) out.add("Возраст: " + join(filters.ages, ", "));
        if (!filters.types.isEmpty()) {
            List<String> tl = new ArrayList<String>();
            for (String t : filters.types) {
                String lab = t;
                for (int i = 0; i < CatalogFilters.TYPE_KEYS.length; i++) {
                    if (CatalogFilters.TYPE_KEYS[i].equals(t)) { lab = CatalogFilters.TYPE_LABELS[i]; break; }
                }
                tl.add(lab);
            }
            out.add("Тип: " + join(tl, ", "));
        }
        if (filters.highRating) out.add("Высокий рейтинг сайта");
        if (filters.minEpisodes > 0) out.add("Эпизодов от " + filters.minEpisodes);
        if (filters.minRating > 0) out.add("Рейтинг сайта от " + filters.minRating);
        if (filters.onlyAvailable) out.add("Есть вышедшие серии");
        if (filters.onlyDownloaded) out.add("Только скачанные");
        if (filters.libraryStatus != null && !filters.libraryStatus.isEmpty()) {
            out.add("Библиотека: " + CatalogFilters.libLabel(filters.libraryStatus));
        }
        return out;
    }

    private boolean isAltCatalog() {
        String src = Store.searchSource();
        return src != null && !Source.ANIMAKIMA.equals(src);
    }

    private void updateControlsVisibility() {
        boolean alt = isAltCatalog();
        boolean ong = activeTab == TAB_ONGOINGS;
        boolean af = Source.ANIMEFOX.equals(Store.searchSource());
        if (tabScroll != null) tabScroll.setVisibility(alt ? View.GONE : View.VISIBLE);
        if (afSectionScroll != null) afSectionScroll.setVisibility(af ? View.VISIBLE : View.GONE);
        updateFiltersVisibility();
    }

    private void updateFiltersVisibility() {
        boolean alt = isAltCatalog();
        boolean ong = activeTab == TAB_ONGOINGS;
        boolean showBlock = !ong;
        boolean animakimaGenres = showBlock && !alt && !genres.isEmpty();
        boolean animeGoGenres = showBlock && Source.ANIMEGO.equals(Store.searchSource()) && !altGenres.isEmpty();
        boolean showGenres = animakimaGenres || animeGoGenres;
        if (filtersToggleRow != null) filtersToggleRow.setVisibility(showBlock ? View.VISIBLE : View.GONE);

        boolean hasActive = !activeSummary().isEmpty();
        if (activeScroll != null) {
            activeScroll.setVisibility(showBlock && hasActive ? View.VISIBLE : View.GONE);
        }

        if (filtersBody != null) {
            filtersBody.setVisibility(showBlock && filtersExpanded ? View.VISIBLE : View.GONE);
        }
        if (filterScroll != null) filterScroll.setVisibility(showBlock ? View.VISIBLE : View.GONE);
        if (genreScroll != null) {
            genreScroll.setVisibility(showGenres ? View.VISIBLE : View.GONE);
        }

        if (filtersToggleText != null) {
            int active = totalActiveCount();
            String label = isAltCatalog() ? "Фильтры" : "Фильтры и жанры";
            if (active > 0) label += " · " + active;
            if (!"default".equals(filters.sort)) label += " · сортировка";
            filtersToggleText.setText(label);
            filtersToggleText.setTextColor((active > 0 || !"default".equals(filters.sort)) ? Theme.COLOR_PRIMARY : Theme.COLOR_ON_BG);
        }
        if (filtersToggleIcon != null) {
            filtersToggleIcon.setImageResource(R.drawable.ic_chevron_down);
            filtersToggleIcon.setRotation(filtersExpanded ? 180f : 0f);
            filtersToggleIcon.setColorFilter(filtersExpanded ? Theme.COLOR_PRIMARY : Theme.COLOR_ON_SURFACE_VARIANT);
        }
    }

    private void rebuildAfSectionRow() {
        if (afSectionRow == null) return;
        afSectionRow.removeAllViews();
        addAfSectionChip("Аниме", "/anime/");
        addAfSectionChip("Хентай", "/hentai/");
        addAfSectionChip("3D Хентай", "/3d-hentai/");
    }

    private String afSectionLabel() {
        if ("/hentai/".equals(afSection)) return "Хентай";
        if ("/3d-hentai/".equals(afSection)) return "3D Хентай";
        return "Аниме";
    }

    private void addAfSectionChip(String label, final String section) {
        boolean sel = section.equals(afSection);
        TextView chip = Theme.chip(act, label, sel);
        chip.setContentDescription(chip.getText());
        chip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (section.equals(afSection)) return;
                afSection = section;
                rebuildAfSectionRow();
                reload();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Theme.dp(act, 8);
        afSectionRow.addView(chip, lp);
    }

    private void rebuildFilterBar() {
        if (filterRow == null) return;
        boolean ong = activeTab == TAB_ONGOINGS;
        boolean alt = isAltCatalog();
        filterRow.removeAllViews();
        int active = totalActiveCount();

        TextView filterChip = Theme.chip(act, "Фильтры" + (active > 0 ? " · " + active : ""), active > 0);
        filterChip.setPadding(Theme.dp(act, 12), Theme.dp(act, 7), Theme.dp(act, 12), Theme.dp(act, 7));
        filterChip.setContentDescription(filterChip.getText());
        filterChip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showFilterDialog(); }
        });
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp1.rightMargin = Theme.dp(act, 8);
        filterRow.addView(filterChip, lp1);

        TextView sortChip = Theme.chip(act, "⇅ " + CatalogFilters.sortLabel(filters.sort), !"default".equals(filters.sort));
        sortChip.setPadding(Theme.dp(act, 12), Theme.dp(act, 7), Theme.dp(act, 12), Theme.dp(act, 7));
        sortChip.setContentDescription(sortChip.getText());
        sortChip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSortDialog(); }
        });
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.rightMargin = Theme.dp(act, 8);
        filterRow.addView(sortChip, lp2);

        if (active > 0 || !"default".equals(filters.sort)) {
            TextView reset = Theme.chip(act, "Сбросить", false);
            reset.setPadding(Theme.dp(act, 12), Theme.dp(act, 7), Theme.dp(act, 12), Theme.dp(act, 7));
            reset.setTextColor(Theme.COLOR_ERROR);
            reset.setContentDescription(reset.getText());
            reset.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { resetAllFilters(); }
            });
            filterRow.addView(reset, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        // active summary row
        activeRow.removeAllViews();
        List<String> summary = activeSummary();
        for (String s : summary) {
            TextView c = Theme.badge(act, s, Theme.COLOR_SURFACE_2, Theme.COLOR_ON_SURFACE_VARIANT);
            c.setTextSize(11);
            c.setPadding(Theme.dp(act, 10), Theme.dp(act, 5), Theme.dp(act, 10), Theme.dp(act, 5));
            c.setContentDescription(c.getText());
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showFilterDialog(); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Theme.dp(act, 6);
            activeRow.addView(c, lp);
        }
        updateFiltersVisibility();
    }

    private int totalActiveCount() {
        int n = filters.activeCount();
        if (Source.ANIMEGO.equals(Store.searchSource()) && !selectedAltGenres.isEmpty()) n += 1;
        return n;
    }

    private void resetAllFilters() {
        filters = new CatalogFilters();
        selectedAltGenres.clear();
        saveFilters();
        rebuildFilterBar();
        rebuildGenreChips();
        rebuildAltGenreChips();
        if (activeTab != TAB_ONGOINGS) reload();
        Ui.toast(act, "Фильтры и сортировка сброшены");
    }

    private void applyEditedFilters(CatalogFilters tmp) { applyEditedFilters(tmp, false); }

    private void applyEditedFilters(CatalogFilters tmp, boolean forceReload) {
        if (tmp.yearFrom > 0 && tmp.yearTo > 0 && tmp.yearFrom > tmp.yearTo) {
            int t = tmp.yearFrom; tmp.yearFrom = tmp.yearTo; tmp.yearTo = t;
        }
        boolean alt = isAltCatalog();
        boolean serverChanged = !alt && !filters.serverCacheKey().equals(tmp.serverCacheKey());
        filters = tmp.copy();
        saveFilters();
        rebuildFilterBar();
        rebuildGenreChips();
        rebuildAltGenreChips();
        if (serverChanged || forceReload) reload();
        else reapplyClient();
        if (alt && items.isEmpty() && !loading) reload();
    }

    // ------------------------------------------------------------ dialogs

    private void showSortDialog() {
        int checked = 0;
        for (int i = 0; i < CatalogFilters.SORT_KEYS.length; i++) {
            if (CatalogFilters.SORT_KEYS[i].equals(filters.sort)) { checked = i; break; }
        }
        Theme.dialogBuilder(act)
                .setTitle("Сортировка загруженных результатов")
                .setSingleChoiceItems(CatalogFilters.SORT_LABELS, checked, (d, w) -> {
                    filters.sort = CatalogFilters.SORT_KEYS[w];
                    saveFilters();
                    d.dismiss();
                    rebuildFilterBar();
                    reapplyClient();
                    Ui.toast(act, "Сортировка: " + CatalogFilters.sortLabel(filters.sort));
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void styleChip(TextView chip, boolean sel, float sp) {
        chip.setTextColor(sel ? Theme.COLOR_ON_PRIMARY : Theme.COLOR_ON_SURFACE);
        chip.setTextSize(sp);
        chip.setTypeface(sel ? Typeface.create("sans-serif-medium", Typeface.NORMAL) : Typeface.DEFAULT);
        chip.setBackground(sel ? Theme.ripple(Theme.COLOR_PRIMARY, 22, act) : Theme.rippleStroke(Theme.COLOR_SURFACE, Theme.COLOR_DIVIDER, 1, 22, act));
    }

    private TextView dialogTitle(String text) {
        TextView t = Theme.text(act, text, 13, Theme.COLOR_PRIMARY, true);
        t.setPadding(0, Theme.dp(act, 12), 0, Theme.dp(act, 6));
        return t;
    }

    private TextView dialogNote(String text) {
        TextView t = Theme.text(act, text, 12, Theme.COLOR_ON_SURFACE_VARIANT, false);
        t.setLineSpacing(Theme.dp(act, 1), 1.1f);
        t.setPadding(0, 0, 0, Theme.dp(act, 4));
        return t;
    }

    private FlowLayout flow() {
        FlowLayout f = new FlowLayout(act);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Theme.dp(act, 4);
        f.setLayoutParams(lp);
        return f;
    }

    private TextView optionChip(String label, boolean selected) {
        TextView chip = Theme.chip(act, label, selected);
        chip.setTextSize(12);
        chip.setPadding(Theme.dp(act, 12), Theme.dp(act, 6), Theme.dp(act, 12), Theme.dp(act, 6));
        return chip;
    }

    private void addMultiChips(FlowLayout flow, final String[] keys, final String[] labels, final Set<String> target) {
        for (int i = 0; i < keys.length; i++) {
            final String key = keys[i];
            final TextView chip = optionChip(labels == null ? key : labels[i], target.contains(key));
            chip.setContentDescription(chip.getText());
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (target.contains(key)) target.remove(key); else target.add(key);
                    styleChip(chip, target.contains(key), 12);
                }
            });
            flow.addView(chip);
        }
    }

    private void addSingleIntChips(FlowLayout flow, final String[] labels, final int[] values, int current, final int[] target) {
        final TextView[] views = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            final TextView chip = optionChip(labels[i], values[i] == current);
            views[i] = chip;
            chip.setContentDescription(chip.getText());
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    target[0] = values[idx];
                    for (int j = 0; j < views.length; j++) styleChip(views[j], values[j] == target[0], 12);
                }
            });
            flow.addView(chip);
        }
    }

    private Spinner makeYearSpinner(List<String> values, String selected) {
        Spinner sp = new Spinner(act);
        ArrayAdapter<String> ad = new ArrayAdapter<String>(act, android.R.layout.simple_spinner_item, values) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView tv = (TextView) super.getView(position, convertView, parent);
                tv.setTextColor(Theme.COLOR_ON_BG);
                tv.setTextSize(14);
                tv.setPadding(Theme.dp(act, 8), Theme.dp(act, 8), Theme.dp(act, 8), Theme.dp(act, 8));
                return tv;
            }
            @Override public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView tv = (TextView) super.getDropDownView(position, convertView, parent);
                tv.setTextColor(Theme.COLOR_ON_BG);
                tv.setTextSize(14);
                tv.setBackgroundColor(Theme.COLOR_SURFACE_2);
                tv.setPadding(Theme.dp(act, 14), Theme.dp(act, 10), Theme.dp(act, 14), Theme.dp(act, 10));
                return tv;
            }
        };
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setContentDescription("Год выхода");
        sp.setAdapter(ad);
        sp.setBackground(Theme.rippleStroke(Theme.COLOR_SURFACE_2, Theme.COLOR_DIVIDER, 1, 12, act));
        int idx = values.indexOf(selected);
        sp.setSelection(idx >= 0 ? idx : 0, false);
        return sp;
    }

    private void showFilterDialog() {
        final boolean alt = isAltCatalog();
        final CatalogFilters tmp = filters.copy();
        final java.util.LinkedHashSet<String> tmpAltGenres = new java.util.LinkedHashSet<String>(selectedAltGenres);
        ScrollView scroll = new ScrollView(act);
        final LinearLayout box = Theme.linear(act, LinearLayout.VERTICAL);
        box.setPadding(Theme.dp(act, 18), Theme.dp(act, 2), Theme.dp(act, 18), Theme.dp(act, 10));
        scroll.addView(box, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // server-side filters (Animakima only)
        if (!alt) {
            box.addView(dialogTitle("Жанры"));
            FlowLayout gf = flow();
            LinkedHashSet<String> allGenres = new LinkedHashSet<String>();
            for (Models.Genre g : genres) allGenres.add(g.name);
            allGenres.addAll(tmp.genres);
            if (allGenres.isEmpty()) {
                box.addView(dialogNote("Список жанров ещё не загружен — откройте вкладку каталога с интернетом."));
            }
            addMultiChips(gf, allGenres.toArray(new String[0]), null, tmp.genres);
            box.addView(gf);
        } else if (Source.ANIMEGO.equals(Store.searchSource())) {
            box.addView(dialogTitle("Жанры"));
            if (altGenres.isEmpty()) {
                box.addView(dialogNote("Список жанров AnimeGO ещё не загружен — откройте каталог AnimeGO с интернетом."));
            } else {
                FlowLayout gf = flow();
                String[] akeys = new String[altGenres.size()];
                String[] alabels = new String[altGenres.size()];
                for (int i = 0; i < altGenres.size(); i++) { akeys[i] = altGenres.get(i).slug; alabels[i] = altGenres.get(i).name; }
                addMultiChips(gf, akeys, alabels, tmpAltGenres);
                box.addView(gf);
            }
        }

        box.addView(dialogTitle("Год выхода"));
        int curYear = Calendar.getInstance().get(Calendar.YEAR);
        final List<String> years = new ArrayList<String>();
        years.add("Любой");
        for (int y = curYear + 1; y >= 1980; y--) years.add(String.valueOf(y));
        final Spinner fromSp = makeYearSpinner(years, tmp.yearFrom > 0 ? String.valueOf(tmp.yearFrom) : "Любой");
        final Spinner toSp = makeYearSpinner(years, tmp.yearTo > 0 ? String.valueOf(tmp.yearTo) : "Любой");
        fromSp.setContentDescription("Год выхода: с");
        toSp.setContentDescription("Год выхода: по");
        LinearLayout yearRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        yearRow.setGravity(Gravity.CENTER_VERTICAL);
        yearRow.setPadding(0, 0, 0, Theme.dp(act, 2));
        TextView fromLab = Theme.text(act, "с", 13, Theme.COLOR_ON_SURFACE_VARIANT, false);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.rightMargin = Theme.dp(act, 8);
        yearRow.addView(fromLab, flp);
        yearRow.addView(fromSp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams ylp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ylp.leftMargin = Theme.dp(act, 10); ylp.rightMargin = Theme.dp(act, 8);
        yearRow.addView(Theme.text(act, "по", 13, Theme.COLOR_ON_SURFACE_VARIANT, false), ylp);
        yearRow.addView(toSp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(yearRow, Theme.match());
        final String[] yearVals = new String[]{"", ""};
        fromSp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) { yearVals[0] = years.get(position); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        toSp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) { yearVals[1] = years.get(position); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        yearVals[0] = years.get(fromSp.getSelectedItemPosition() >= 0 ? fromSp.getSelectedItemPosition() : 0);
        yearVals[1] = years.get(toSp.getSelectedItemPosition() >= 0 ? toSp.getSelectedItemPosition() : 0);

        if (!alt) {
            box.addView(dialogTitle("Возрастной рейтинг"));
            FlowLayout ageFlow = flow();
            addMultiChips(ageFlow, CatalogFilters.AGE_KEYS, null, tmp.ages);
            box.addView(ageFlow);
        }

        box.addView(dialogTitle("Тип"));
        FlowLayout typeFlow = flow();
        addMultiChips(typeFlow, CatalogFilters.TYPE_KEYS, CatalogFilters.TYPE_LABELS, tmp.types);
        box.addView(typeFlow);

        if (!alt) {
            FlowLayout highFlow = flow();
            final TextView highChip = optionChip("Только с высоким рейтингом сайта", tmp.highRating);
            highChip.setContentDescription(highChip.getText());
            highChip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    tmp.highRating = !tmp.highRating;
                    styleChip(highChip, tmp.highRating, 12);
                }
            });
            highFlow.addView(highChip);
            box.addView(highFlow);
        }

        // client-side filters
        box.addView(dialogTitle(alt ? "Фильтры по загруженным тайтлам" : "Дополнительно (по загруженным результатам)"));
        box.addView(dialogNote(alt
                ? "Для AnimeGO/AnimeFox фильтры применяются к уже загруженным страницам каталога. Нажмите «Показать ещё», чтобы расширить выбор."
                : "Сайт не поддерживает эти параметры в запросе, поэтому они применяются к уже загруженным страницам каталога."));

        box.addView(Theme.text(act, "Эпизодов не меньше", 12, Theme.COLOR_ON_BG, false));
        FlowLayout epFlow = flow();
        final int[] minEp = {tmp.minEpisodes};
        addSingleIntChips(epFlow, MIN_EP_LABELS, MIN_EP_VALUES, tmp.minEpisodes, minEp);
        box.addView(epFlow);

        box.addView(Theme.text(act, "Рейтинг сайта от", 12, Theme.COLOR_ON_BG, false));
        FlowLayout rateFlow = flow();
        final int[] minRate = {tmp.minRating};
        addSingleIntChips(rateFlow, MIN_RATING_LABELS, MIN_RATING_VALUES, tmp.minRating, minRate);
        box.addView(rateFlow);

        FlowLayout toggleFlow = flow();
        final TextView availChip = optionChip("Есть вышедшие серии", tmp.onlyAvailable);
        availChip.setContentDescription(availChip.getText());
        availChip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                tmp.onlyAvailable = !tmp.onlyAvailable;
                styleChip(availChip, tmp.onlyAvailable, 12);
            }
        });
        toggleFlow.addView(availChip);
        final TextView dlChip = optionChip("Только скачанные", tmp.onlyDownloaded);
        dlChip.setContentDescription(dlChip.getText());
        dlChip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                tmp.onlyDownloaded = !tmp.onlyDownloaded;
                styleChip(dlChip, tmp.onlyDownloaded, 12);
            }
        });
        toggleFlow.addView(dlChip);
        box.addView(toggleFlow);

        box.addView(Theme.text(act, "Статус в библиотеке", 12, Theme.COLOR_ON_BG, false));
        FlowLayout libFlow = flow();
        final TextView[] libViews = new TextView[CatalogFilters.LIB_KEYS.length];
        for (int i = 0; i < CatalogFilters.LIB_KEYS.length; i++) {
            final int idx = i;
            final TextView chip = optionChip(CatalogFilters.LIB_LABELS[i], CatalogFilters.LIB_KEYS[i].equals(tmp.libraryStatus));
            libViews[i] = chip;
            chip.setContentDescription(chip.getText());
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    tmp.libraryStatus = CatalogFilters.LIB_KEYS[idx];
                    for (int j = 0; j < libViews.length; j++) {
                        styleChip(libViews[j], CatalogFilters.LIB_KEYS[j].equals(tmp.libraryStatus), 12);
                    }
                }
            });
            libFlow.addView(chip);
        }
        box.addView(libFlow);

        box.addView(dialogTitle("Сортировка"));
        FlowLayout sortFlow = flow();
        final TextView[] sortViews = new TextView[CatalogFilters.SORT_KEYS.length];
        for (int i = 0; i < CatalogFilters.SORT_KEYS.length; i++) {
            final int idx = i;
            final TextView chip = optionChip(CatalogFilters.SORT_LABELS[i], CatalogFilters.SORT_KEYS[i].equals(tmp.sort));
            sortViews[i] = chip;
            chip.setContentDescription(chip.getText());
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    tmp.sort = CatalogFilters.SORT_KEYS[idx];
                    for (int j = 0; j < sortViews.length; j++) {
                        styleChip(sortViews[j], CatalogFilters.SORT_KEYS[j].equals(tmp.sort), 12);
                    }
                }
            });
            sortFlow.addView(chip);
        }
        box.addView(sortFlow);

        // keep spinner choices in sync at Apply time
        Theme.dialogBuilder(act)
                .setTitle("Фильтры каталога")
                .setView(scroll)
                .setPositiveButton("Применить", (d, w) -> {
                    tmp.minEpisodes = minEp[0];
                    tmp.minRating = minRate[0];
                    try {
                        tmp.yearFrom = yearVals[0] == null || yearVals[0].isEmpty() ? 0 : Integer.parseInt(yearVals[0]);
                    } catch (Exception e) { tmp.yearFrom = 0; }
                    try {
                        tmp.yearTo = yearVals[1] == null || yearVals[1].isEmpty() ? 0 : Integer.parseInt(yearVals[1]);
                    } catch (Exception e) { tmp.yearTo = 0; }
                    boolean altGenresChanged = alt && !new java.util.ArrayList<String>(selectedAltGenres).equals(new java.util.ArrayList<String>(tmpAltGenres));
                    selectedAltGenres.clear();
                    selectedAltGenres.addAll(tmpAltGenres);
                    applyEditedFilters(tmp, altGenresChanged);
                })
                .setNeutralButton("Сбросить", (d, w) -> resetAllFilters())
                .setNegativeButton("Отмена", null)
                .show();
    }

    // ------------------------------------------------------------- tabs

    private void selectTab(int idx) {
        if (idx == activeTab && started) return;
        activeTab = idx;
        for (int i = 0; i < tabChips.length; i++) {
            TextView chip = tabChips[i];
            boolean sel = i == activeTab;
            chip.setTextColor(sel ? Theme.COLOR_ON_PRIMARY : Theme.COLOR_ON_SURFACE);
            chip.setBackground(sel ? Theme.ripple(Theme.COLOR_PRIMARY, 22, act) : Theme.rippleStroke(Theme.COLOR_SURFACE, Theme.COLOR_DIVIDER, 1, 22, act));
        }
        boolean ong = activeTab == TAB_ONGOINGS;
        rebuildFilterBar();
        updateControlsVisibility();
        started = true;
        if (ong && !isAltCatalog()) loadOngoings(false);
        else reload();
    }

    private void reload() {
        int my = ++seq;
        String src = Store.searchSource();
        lastSource = src;
        updateControlsVisibility();
        if (Source.ANIMEGO.equals(src)) {
            loadAltGenresIfNeeded();
            if (!altGenres.isEmpty()) rebuildAltGenreChips();
        } else {
            if (!Source.ANIMEGO.equals(src)) selectedAltGenres.clear();
            if (!Source.ANIMEGO.equals(altGenresSource)) {
                altGenresRequested = false;
                altGenres = new ArrayList<Models.Genre>();
            }
            if (Source.ANIMAKIMA.equals(src)) rebuildGenreChips();
            else if (genreRow != null) { genreRow.removeAllViews(); if (genreScroll != null) genreScroll.setVisibility(View.GONE); }
        }
        if (!Source.ANIMAKIMA.equals(src)) {
            loadAltCatalog(src, my);
            return;
        }
        if (activeTab == TAB_ONGOINGS) {
            loadOngoings(forceNext);
            return;
        }
        items.clear();
        grid = null;
        footer = null;
        page = 0;
        hasNext = true;
        loading = false;
        content.removeAllViews();
        content.addView(Theme.loadingView(act, "Загружаем каталог…"));
        loadPage(1, my, false);
    }

    private void loadAltCatalog(final String src, final int my) {
        loadAltCatalogPage(1, my, false);
    }

    private void loadAltCatalogPage(final int p, final int my, final boolean append) {
        if (loading) return;
        if (append && (!altHasNext || my != seq)) return;
        final String src = Store.searchSource();
        loading = true;
        if (!append) {
            items.clear();
            grid = null;
            footer = null;
            altPage = 1;
            altHasNext = false;
            content.removeAllViews();
            String label = Source.ALL.equals(src) ? "все источники" : Source.label(src);
            if (Source.ANIMEFOX.equals(src) && !"/anime/".equals(afSection)) label = label + " · " + afSectionLabel();
            content.addView(Theme.loadingView(act, "Загружаем каталог: " + label + "…"));
        } else {
            updateAltFooter(null);
        }

        final java.util.ArrayList<String> errs = new java.util.ArrayList<String>();
        if (Source.ALL.equals(src)) {
            final java.util.concurrent.atomic.AtomicInteger left = new java.util.concurrent.atomic.AtomicInteger(2);
            final java.util.ArrayList<Models.Anime> fromGo = new java.util.ArrayList<Models.Anime>();
            final java.util.ArrayList<Models.Anime> fromFox = new java.util.ArrayList<Models.Anime>();
            Repo.Cb<java.util.List<Models.Anime>> cbGo = new Repo.Cb<java.util.List<Models.Anime>>() {
                @Override public void ok(java.util.List<Models.Anime> list, boolean stale) {
                    synchronized (fromGo) { if (list != null) fromGo.addAll(list); if (left.decrementAndGet()==0) doneAltAll(my, p, append, fromGo, fromFox, errs); }
                }
                @Override public void fail(String message) {
                    synchronized (fromGo) { if (message!=null) errs.add(message); if (left.decrementAndGet()==0) doneAltAll(my, p, append, fromGo, fromFox, errs); }
                }
            };
            Repo.Cb<java.util.List<Models.Anime>> cbFox = new Repo.Cb<java.util.List<Models.Anime>>() {
                @Override public void ok(java.util.List<Models.Anime> list, boolean stale) {
                    synchronized (fromFox) { if (list != null) fromFox.addAll(list); if (left.decrementAndGet()==0) doneAltAll(my, p, append, fromGo, fromFox, errs); }
                }
                @Override public void fail(String message) {
                    synchronized (fromFox) { if (message!=null) errs.add(message); if (left.decrementAndGet()==0) doneAltAll(my, p, append, fromGo, fromFox, errs); }
                }
            };
            AltRepo.catalog(Source.ANIMEGO, "/anime/", p, selectedAltGenres, cbGo);
            AltRepo.catalog(Source.ANIMEFOX, "/anime/", p, null, cbFox);
        } else {
            Repo.Cb<java.util.List<Models.Anime>> cb = new Repo.Cb<java.util.List<Models.Anime>>() {
                @Override public void ok(final java.util.List<Models.Anime> list, boolean stale) {
                    if (my != seq) return;
                    loading = false;
                    java.util.List<Models.Anime> fresh = list == null ? new java.util.ArrayList<Models.Anime>() : list;
                    int added = appendUnique(fresh);
                    altPage = p;
                    altHasNext = fresh.size() >= 20;
                    if (items.isEmpty()) {
                        content.removeAllViews();
                        if (fresh.isEmpty()) {
                            content.addView(Theme.emptyState(act, R.drawable.ic_catalog, "Пока пусто", "Для этого источника не удалось загрузить список. Попробуйте поиск."));
                        } else {
                            renderGridAlt();
                        }
                        return;
                    }
                    if (append && added == 0 && fresh.isEmpty()) altHasNext = false;
                    renderGridAlt();
                }
                @Override public void fail(final String message) {
                    if (my != seq) return;
                    loading = false;
                    if (append) {
                        updateAltFooterError(message);
                    } else {
                        content.removeAllViews();
                        content.addView(Theme.errorState(act, message, new View.OnClickListener() { @Override public void onClick(View v) { reload(); } }));
                    }
                }
            };
            if (Source.ANIMEFOX.equals(src)) AltRepo.catalog(src, afSection, p, null, cb);
            else AltRepo.catalog(src, "/anime/", p, selectedAltGenres, cb);
        }
    }

    private void doneAltAll(final int my, final int p, final boolean append,
                            final java.util.ArrayList<Models.Anime> fromGo,
                            final java.util.ArrayList<Models.Anime> fromFox,
                            final java.util.List<String> errs) {
        Repo.ui(new Runnable() {
            @Override public void run() {
                if (my != seq) return;
                loading = false;
                java.util.ArrayList<Models.Anime> merged = new java.util.ArrayList<Models.Anime>();
                // interleave go/fox
                int n = Math.max(fromGo.size(), fromFox.size());
                java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<String>();
                for (int i = 0; i < n; i++) {
                    if (i < fromGo.size()) { Models.Anime a = fromGo.get(i); if (a != null && a.url != null && seen.add(a.url)) merged.add(a); }
                    if (i < fromFox.size()) { Models.Anime a = fromFox.get(i); if (a != null && a.url != null && seen.add(a.url)) merged.add(a); }
                }
                int added = appendUnique(merged);
                altPage = p;
                int rawMax = Math.max(fromGo.size(), fromFox.size());
                altHasNext = rawMax >= 20 && (!append || added > 0 || !merged.isEmpty());
                if (items.isEmpty()) {
                    content.removeAllViews();
                    if (!errs.isEmpty()) {
                        content.addView(Theme.errorState(act, errs.get(0), new View.OnClickListener() { @Override public void onClick(View v) { reload(); } }));
                    } else {
                        content.addView(Theme.emptyState(act, R.drawable.ic_catalog, "Пока пусто", "Для этого источника не удалось загрузить список. Попробуйте поиск."));
                    }
                    return;
                }
                // partial error on append: keep loaded items, just show footer error
                renderGridAlt();
                if (append && added == 0 && !errs.isEmpty()) {
                    updateAltFooterError(errs.get(0));
                } else if (!errs.isEmpty() && append) {
                    // some loaded, some failed - still show items; footer will offer more
                    updateAltFooter("Часть источников не ответила: " + errs.get(0));
                }
            }
        });
    }

    private int appendUnique(java.util.List<Models.Anime> fresh) {
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<String>();
        for (Models.Anime a : items) { if (a != null && a.url != null) seen.add(a.url); }
        int added = 0;
        if (fresh == null) return 0;
        for (Models.Anime a : fresh) {
            if (a == null || a.url == null) continue;
            if (seen.add(a.url)) { items.add(a); added++; }
        }
        return added;
    }

    private void renderGridAlt() {
        updateControlsVisibility();
        content.removeAllViews();
        if (items.isEmpty()) {
            content.addView(Theme.emptyState(act, R.drawable.ic_catalog, "Пока пусто", "Для этого источника не удалось загрузить список. Попробуйте поиск."));
            return;
        }
        List<Models.Anime> shown = filters.apply(act, items);
        boolean refined = hasClientRefine() || !"default".equals(filters.sort);
        LinearLayout wrap = Theme.linear(act, LinearLayout.VERTICAL);
        wrap.setPadding(0, Theme.dp(act, 8), 0, Theme.dp(act, 20));
        if (refined) {
            String info = "Показано " + shown.size() + " из " + items.size() + " загруженных";
            if (altHasNext) info += " · загрузите ещё, чтобы расширить выбор";
            TextView t = Theme.text(act, info, 11, Theme.COLOR_ON_SURFACE_DISABLED, false);
            t.setPadding(Theme.dp(act, 16), Theme.dp(act, 2), Theme.dp(act, 16), Theme.dp(act, 8));
            wrap.addView(t, Theme.match());
        }
        if (shown.isEmpty()) {
            wrap.addView(Theme.emptyState(act, R.drawable.ic_catalog, "Ничего не найдено",
                    "Попробуйте изменить фильтры или сбросить их. Фильтры применяются к загруженным тайтлам."), Theme.match());
        } else {
            grid = Theme.linear(act, LinearLayout.VERTICAL);
            int columns = Theme.screenW(act) < Theme.dp(act, 340) ? 2 : 3;
            Cards.fillGrid(act, grid, shown, columns, 12, 8, new Cards.OnAnimeClick() {
                @Override public void onClick(Models.Anime a) { act.openTitle(a); }
            });
            wrap.addView(grid, Theme.match());
        }
        footer = Theme.linear(act, LinearLayout.VERTICAL);
        footer.setGravity(Gravity.CENTER);
        wrap.addView(footer, Theme.match());
        updateAltFooter(null);
        String srcLabel = Source.ALL.equals(Store.searchSource()) ? "все" : Source.label(Store.searchSource());
        if (Source.ANIMEFOX.equals(Store.searchSource()) && !"/anime/".equals(afSection)) srcLabel = srcLabel + " · " + afSectionLabel();
        TextView note = Theme.text(act, "Источник: " + srcLabel + ". Для точного поиска используйте вкладку «Поиск».", 12, Theme.COLOR_ON_SURFACE_DISABLED, false);
        note.setPadding(Theme.dp(act, 16), Theme.dp(act, 10), Theme.dp(act, 16), 0);
        wrap.addView(note, Theme.match());
        content.addView(wrap);
    }

    private void updateAltFooter(String note) {
        if (footer == null) return;
        footer.removeAllViews();
        if (note != null) {
            TextView t = Theme.text(act, note, 11, Theme.COLOR_ON_SURFACE_DISABLED, false);
            t.setPadding(0, Theme.dp(act, 4), 0, Theme.dp(act, 6));
            footer.addView(t);
        }
        if (loading) {
            LinearLayout row = Theme.linear(act, LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            row.setPadding(0, Theme.dp(act, 14), 0, Theme.dp(act, 14));
            ProgressBar pb = new ProgressBar(act);
            pb.setIndeterminateTintList(ColorStateList.valueOf(Theme.COLOR_PRIMARY));
            row.addView(pb, new LinearLayout.LayoutParams(Theme.dp(act, 22), Theme.dp(act, 22)));
            TextView t = Theme.text(act, "  Загружаем ещё…", 13, Theme.COLOR_ON_SURFACE_VARIANT, false);
            row.addView(t);
            footer.addView(row);
        } else if (altHasNext) {
            TextView more = Theme.button(act, "Показать ещё", false, new View.OnClickListener() {
                @Override public void onClick(View v) { loadAltCatalogPage(altPage + 1, seq, true); }
            });
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.leftMargin = Theme.dp(act, 16);
            mlp.rightMargin = Theme.dp(act, 16);
            mlp.topMargin = Theme.dp(act, 6);
            footer.addView(more, mlp);
        } else if (!items.isEmpty()) {
            TextView t = Theme.text(act, "Это всё", 12, Theme.COLOR_ON_SURFACE_DISABLED, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Theme.dp(act, 14), 0, Theme.dp(act, 6));
            footer.addView(t);
        }
    }

    private void updateAltFooterError(String message) {
        if (footer == null) return;
        footer.removeAllViews();
        TextView t = Theme.text(act, (message == null ? "Ошибка загрузки" : message) + ". Нажмите, чтобы повторить", 13, Theme.COLOR_ON_SURFACE_VARIANT, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Theme.dp(act, 16), Theme.dp(act, 14), Theme.dp(act, 16), Theme.dp(act, 14));
        t.setContentDescription("Повторить загрузку");
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { loadAltCatalogPage(altPage + 1, seq, true); }
        });
        footer.addView(t);
    }

    /** Re-render already loaded items after a client-side filter/sort change (no network request). */
    private void reapplyClient() {
        if (activeTab == TAB_ONGOINGS || items.isEmpty()) return;
        if (isAltCatalog()) {
            renderGridAlt();
            return;
        }
        if (grid == null) return;
        renderGrid(null);
        updateFooter(null);
    }

    private void loadPage(final int p, final int mySeq, final boolean append) {
        if (loading || (!append && mySeq != seq)) return;
        if (append && (!hasNext || mySeq != seq)) return;
        loading = true;
        if (append) updateFooter(null);
        final boolean force = forceNext;
        forceNext = false;
        final String path = TAB_PATHS[activeTab];
        final CatalogFilters snapshot = filters.copy();
        Repo.catalog(path, snapshot, p, force, new Repo.Cb<Models.PageResult<Models.Anime>>() {
            @Override public void ok(Models.PageResult<Models.Anime> r, boolean stale) {
                if (mySeq != seq) return;
                loading = false;
                page = p;
                hasNext = r.hasNext;
                if (!append) {
                    items.clear();
                    content.removeAllViews();
                    grid = Theme.linear(act, LinearLayout.VERTICAL);
                    content.addView(grid, Theme.match());
                    footer = Theme.linear(act, LinearLayout.VERTICAL);
                    footer.setGravity(Gravity.CENTER);
                    content.addView(footer, Theme.match());
                }
                if (r.items.isEmpty() && !append) {
                    hasNext = false;
                    content.removeAllViews();
                    content.addView(Theme.emptyState(act, R.drawable.ic_catalog, "Ничего не найдено",
                            filters.activeServerCount() > 0 ? "Попробуйте изменить фильтры или сбросить их" : "Попробуйте выбрать другой раздел"));
                    return;
                }
                items.addAll(r.items);
                renderGrid(stale ? "Нет сети — показаны сохранённые данные" : null);
                updateFooter(null);
            }

            @Override public void fail(String message) {
                if (mySeq != seq) return;
                loading = false;
                if (append && footer != null) {
                    updateFooterError(message);
                } else {
                    content.removeAllViews();
                    grid = null;
                    footer = null;
                    content.addView(Theme.errorState(act, message, new View.OnClickListener() {
                        @Override public void onClick(View v) { reload(); }
                    }));
                }
            }
        });
    }

    private void renderGrid(String note) {
        if (grid == null) return;
        grid.removeAllViews();
        List<Models.Anime> shown = filters.apply(act, items);
        boolean refined = hasClientRefine();
        if (note != null) {
            TextView t = Theme.text(act, note, 11, Theme.COLOR_ON_SURFACE_DISABLED, false);
            t.setPadding(Theme.dp(act, 16), Theme.dp(act, 4), Theme.dp(act, 16), Theme.dp(act, 6));
            grid.addView(t, Theme.match());
        }
        if (refined) {
            String info = "Показано " + shown.size() + " из " + items.size() + " загруженных"
                    + (hasNext ? " · загрузите ещё страницы, чтобы расширить выбор" : "");
            TextView t = Theme.text(act, info, 11, Theme.COLOR_ON_SURFACE_DISABLED, false);
            t.setPadding(Theme.dp(act, 16), Theme.dp(act, 2), Theme.dp(act, 16), Theme.dp(act, 8));
            grid.addView(t, Theme.match());
        }
        if (shown.isEmpty()) {
            if (!items.isEmpty()) {
                String msg = "Среди загруженных тайтлов ничего не подходит под выбранные фильтры."
                        + (hasNext ? " Нажмите «Показать ещё» ниже, чтобы загрузить следующую страницу." : " Измените фильтры или сбросьте их.");
                TextView t = Theme.text(act, msg, 13, Theme.COLOR_ON_SURFACE_VARIANT, false);
                t.setLineSpacing(Theme.dp(act, 2), 1.12f);
                t.setGravity(Gravity.CENTER);
                t.setPadding(Theme.dp(act, 24), Theme.dp(act, 28), Theme.dp(act, 24), Theme.dp(act, 20));
                grid.addView(t, Theme.match());
            }
            return;
        }
        int columns = Theme.screenW(act) < Theme.dp(act, 340) ? 2 : 3;
        Cards.fillGrid(act, grid, shown, columns, 12, 8, new Cards.OnAnimeClick() {
            @Override public void onClick(Models.Anime a) { act.openTitle(a); }
        });
    }

    private void updateFooter(String note) {
        if (footer == null) return;
        footer.removeAllViews();
        if (note != null) {
            TextView t = Theme.text(act, note, 11, Theme.COLOR_ON_SURFACE_DISABLED, false);
            t.setPadding(0, Theme.dp(act, 4), 0, Theme.dp(act, 6));
            footer.addView(t);
        }
        if (loading) {
            LinearLayout row = Theme.linear(act, LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            row.setPadding(0, Theme.dp(act, 14), 0, Theme.dp(act, 14));
            ProgressBar pb = new ProgressBar(act);
            pb.setIndeterminateTintList(ColorStateList.valueOf(Theme.COLOR_PRIMARY));
            row.addView(pb, new LinearLayout.LayoutParams(Theme.dp(act, 22), Theme.dp(act, 22)));
            TextView t = Theme.text(act, "  Загружаем ещё…", 13, Theme.COLOR_ON_SURFACE_VARIANT, false);
            row.addView(t);
            footer.addView(row);
        } else if (hasNext) {
            TextView more = Theme.button(act, "Показать ещё", false, new View.OnClickListener() {
                @Override public void onClick(View v) { loadPage(page + 1, seq, true); }
            });
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.leftMargin = Theme.dp(act, 16);
            mlp.rightMargin = Theme.dp(act, 16);
            mlp.topMargin = Theme.dp(act, 6);
            footer.addView(more, mlp);
            // auto-load if the user has already scrolled near the bottom (only in plain site order)
            footer.post(new Runnable() {
                @Override public void run() {
                    if (sv == null || footer == null || hasClientRefine()) return;
                    View child = sv.getChildAt(0);
                    if (child == null || loading || !hasNext) return;
                    if (sv.getScrollY() + sv.getHeight() + Theme.dp(act, 200) >= child.getBottom()) {
                        loadPage(page + 1, seq, true);
                    }
                }
            });
        } else if (!items.isEmpty()) {
            TextView t = Theme.text(act, "Это всё", 12, Theme.COLOR_ON_SURFACE_DISABLED, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Theme.dp(act, 14), 0, Theme.dp(act, 6));
            footer.addView(t);
        }
    }

    private void updateFooterError(String message) {
        footer.removeAllViews();
        TextView t = Theme.text(act, (message == null ? "Ошибка загрузки" : message) + ". Нажмите, чтобы повторить", 13, Theme.COLOR_ON_SURFACE_VARIANT, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Theme.dp(act, 16), Theme.dp(act, 14), Theme.dp(act, 16), Theme.dp(act, 14));
        t.setContentDescription("Повторить загрузку");
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { loadPage(page + 1, seq, true); }
        });
        footer.addView(t);
    }

    // --------------------------------------------------------- ongoings hub

    private void loadOngoings(boolean force) {
        final int my = ++seq;
        loading = true;
        content.removeAllViews();
        content.addView(Theme.loadingView(act, "Загружаем онгоинги…"));
        Repo.ongoings(force, new Repo.Cb<List<Models.Compilation>>() {
            @Override public void ok(List<Models.Compilation> value, boolean stale) {
                if (my != seq) return;
                loading = false;
                ongoingsLoaded = true;
                content.removeAllViews();
                if (value == null || value.isEmpty()) {
                    content.addView(Theme.emptyState(act, R.drawable.ic_tv, "Онгоингов пока нет", "Загляните позже"));
                    return;
                }
                TextView head = Theme.text(act, "Популярные онгоинги · " + value.size(), 14, Theme.COLOR_ON_SURFACE_VARIANT, false);
                head.setPadding(Theme.dp(act, 16), Theme.dp(act, 4), Theme.dp(act, 16), Theme.dp(act, 10));
                content.addView(head, Theme.match());
                LinearLayout list = Theme.linear(act, LinearLayout.VERTICAL);
                list.setPadding(Theme.dp(act, 12), 0, Theme.dp(act, 12), 0);
                for (final Models.Compilation c : value) {
                    LinearLayout card = Cards.articleCard(act, c, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            act.openTitle(c.url, c.title, c.poster, "Ongoing", "");
                        }
                    });
                    list.addView(card);
                }
                content.addView(list, Theme.match());
            }

            @Override public void fail(final String message) {
                if (my != seq) return;
                loading = false;
                content.removeAllViews();
                content.addView(Theme.errorState(act, message, new View.OnClickListener() {
                    @Override public void onClick(View v) { loadOngoings(true); }
                }));
            }
        });
    }

    @Override public void destroy() {
        handler.removeCallbacksAndMessages(null);
    }
}
