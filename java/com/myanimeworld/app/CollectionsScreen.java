package com.myanimeworld.app;

import android.app.AlertDialog;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.myanimeworld.app.library.CollectionManager;
import com.myanimeworld.app.library.LibraryCollection;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;

import com.myanimeworld.app.ui.Theme;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Pushed screen for managing user-defined collections. */
public class CollectionsScreen extends BaseScreen {
    private LinearLayout content;
    private LinearLayout topBarHost;
    private SharedPreferencesPrefStore store;
    private CollectionManager manager;
    private String loadError = "";
    /** id of the collection whose title cards are currently open; empty = list of collections. */
    private String openedId = "";

    public CollectionsScreen(MainActivity act) { super(act); }

    @Override protected View build() {
        LinearLayout root = Theme.linear(act, LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.COLOR_BG);
        topBarHost = Theme.linear(act, LinearLayout.VERTICAL);
        root.addView(topBarHost, Theme.match());
        renderTopBar();
        ScrollView sv = new ScrollView(act);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        content = Theme.linear(act, LinearLayout.VERTICAL);
        content.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.setPadding(0, Theme.dp(act, Theme.SPACING_SM), 0, Theme.dp(act, Theme.SPACING_XL));
        sv.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    @Override public void onShow() {
        ensureManager();
        render();
    }

    @Override public boolean onBack() {
        if (!openedId.isEmpty()) {
            closeCollection();
            return true;
        }
        return false;
    }

    private void renderTopBar() {
        if (topBarHost == null) return;
        topBarHost.removeAllViews();
        String title = "Коллекции";
        if (!openedId.isEmpty() && manager != null) {
            LibraryCollection opened = manager.get(openedId);
            if (opened != null && !value(opened.name).isEmpty()) title = opened.name;
        }
        topBarHost.addView(Theme.topBar(act, title, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!openedId.isEmpty()) closeCollection();
                else act.onBackPressed();
            }
        }, null));
    }

    private void closeCollection() {
        openedId = "";
        render();
    }

    private void ensureManager() {
        if (manager != null) return;
        try {
            store = new SharedPreferencesPrefStore(act.getSharedPreferences(
                    "maw_prefs", android.content.Context.MODE_PRIVATE));
            manager = new CollectionManager(store);
            loadError = "";
        } catch (Exception e) {
            manager = null;
            loadError = e.getMessage() == null ? "storage unavailable" : e.getMessage();
        }
    }

    private void render() {
        if (content == null) return;
        ensureManager();
        renderTopBar();
        content.removeAllViews();
        if (manager == null) {
            content.addView(Theme.errorState(act, "Не удалось открыть коллекции: " + loadError,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { manager = null; render(); }
                    }), Theme.match());
            return;
        }
        if (!openedId.isEmpty()) {
            LibraryCollection opened = manager.get(openedId);
            if (opened != null) {
                renderCollection(opened);
                return;
            }
            openedId = "";
            renderTopBar();
        }
        List<LibraryCollection> collections = manager.list();

        LinearLayout header = Theme.linear(act, LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, Theme.SPACING_SM),
                Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, Theme.SPACING_MD));
        content.addView(header, Theme.match());
        LinearLayout headerText = Theme.linear(act, LinearLayout.VERTICAL);
        header.addView(headerText, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView count = Theme.title(act, collections.size() + " " + pluralCollections(collections.size()),
                Theme.TEXT_TITLE_MEDIUM);
        headerText.addView(count, Theme.match());
        TextView hint = Theme.muted(act, "Подборки тайтлов из вашей библиотеки", Theme.TEXT_BODY_SMALL);
        LinearLayout.LayoutParams hintLp = Theme.match();
        hintLp.topMargin = Theme.dp(act, 2);
        headerText.addView(hint, hintLp);
        TextView create = Theme.pillButton(act, "＋ Создать", true, false, new View.OnClickListener() {
            @Override public void onClick(View v) { showCreateDialog(); }
        });
        create.setContentDescription("Создать коллекцию");
        create.setPadding(Theme.dp(act, 16), Theme.dp(act, 10), Theme.dp(act, 16), Theme.dp(act, 10));
        LinearLayout.LayoutParams createLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        createLp.leftMargin = Theme.dp(act, Theme.SPACING_MD);
        header.addView(create, createLp);

        if (collections.isEmpty()) {
            content.addView(Theme.emptyState(act, R.drawable.ic_heart, "Коллекций пока нет",
                    "Нажмите «Создать», чтобы собрать тайтлы из библиотеки в отдельную подборку."),
                    Theme.match());
            return;
        }
        for (LibraryCollection collection : collections) addCollectionCard(collection);
    }

    private static String pluralCollections(int n) {
        int mod10 = n % 10;
        int mod100 = n % 100;
        if (mod10 == 1 && mod100 != 11) return "коллекция";
        if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) return "коллекции";
        return "коллекций";
    }

    private static String pluralTitles(int n) {
        int mod10 = n % 10;
        int mod100 = n % 100;
        if (mod10 == 1 && mod100 != 11) return "тайтл";
        if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) return "тайтла";
        return "тайтлов";
    }

    private static String pluralSeasons(int n) {
        int mod10 = n % 10;
        int mod100 = n % 100;
        if (mod10 == 1 && mod100 != 11) return "сезон";
        if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) return "сезона";
        return "сезонов";
    }

    /** Title list of an opened collection: compact cards with mini posters. */
    private void renderCollection(final LibraryCollection collection) {
        StoreFacade.HomeSnapshot snapshot = snapshot();

        LinearLayout header = Theme.linear(act, LinearLayout.VERTICAL);
        header.setPadding(Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, Theme.SPACING_SM),
                Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, Theme.SPACING_SM));
        content.addView(header, Theme.match());

        StringBuilder sub = new StringBuilder()
                .append(collection.titleKeys.size()).append(" ")
                .append(pluralTitles(collection.titleKeys.size()));
        String updated = formatUpdated(collection.updatedTs);
        if (!updated.isEmpty()) sub.append(" · обновлено ").append(updated);
        TextView summary = Theme.text(act, sub.toString(), Theme.TEXT_BODY_SMALL,
                Theme.COLOR_ON_SURFACE_VARIANT, false);
        header.addView(summary, Theme.match());

        FlowLayout actions = new FlowLayout(act);
        actions.setGaps(Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_SM));
        LinearLayout.LayoutParams alp = Theme.match();
        alp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        header.addView(actions, alp);
        actions.addView(Theme.pillButton(act, "Добавить тайтлы", false, false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { showAddDialog(collection); }
                }));
        actions.addView(Theme.pillButton(act, "Переименовать", false, false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { showRenameDialog(collection); }
                }));
        actions.addView(Theme.pillButton(act, "Удалить", false, true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { confirmDelete(collection); }
                }));

        if (collection.titleKeys.isEmpty()) {
            content.addView(Theme.emptyState(act, R.drawable.ic_heart,
                    "В коллекции пока нет тайтлов",
                    "Нажмите «Добавить тайтлы», чтобы выбрать произведения из библиотеки."),
                    Theme.match());
            return;
        }

        for (String key : collection.titleKeys) {
            final TitleRow row = titleRow(key, snapshot);
            final Models.Anime anime = row.anime;
            String poster = anime == null ? "" : value(anime.poster);
            LinearLayout card = Cards.collectionTitleRow(act, poster, row.label, row.meta,
                    row.sourceLabel,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { openTitleRow(row); }
                    },
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { confirmRemove(collection, row); }
                    });
            LinearLayout.LayoutParams lp = Theme.match();
            lp.leftMargin = Theme.dp(act, Theme.SPACING_LG);
            lp.rightMargin = Theme.dp(act, Theme.SPACING_LG);
            lp.bottomMargin = Theme.dp(act, 8);
            content.addView(card, lp);
        }
    }

    private void openTitleRow(TitleRow row) {
        if (row != null && row.anime != null && !value(row.anime.url).isEmpty()) {
            act.openTitle(row.anime);
            return;
        }
        Ui.toast(act, "Не удалось открыть тайтл — проверьте библиотеку");
    }

    private void confirmRemove(final LibraryCollection collection, final TitleRow row) {
        if (row == null) return;
        Ui.confirm(act, "Убрать из коллекции?",
                "«" + row.label + "» будет убрана из «" + collection.name
                        + "». Тайтл останется в библиотеке.",
                "Убрать", new Runnable() {
                    @Override public void run() {
                        try {
                            manager.removeTitle(collection.id, row.key);
                            render();
                        } catch (Exception e) {
                            Ui.toast(act, e.getMessage() == null
                                    ? "Не удалось убрать тайтл" : e.getMessage());
                        }
                    }
                });
    }

    private static String formatUpdated(long ts) {
        if (ts <= 0) return "";
        try {
            return new SimpleDateFormat("d MMM yyyy", new Locale("ru")).format(new Date(ts));
        } catch (Exception e) {
            return "";
        }
    }

    private void addCollectionCard(final LibraryCollection collection) {
        LinearLayout card = Theme.linear(act, LinearLayout.VERTICAL);
        card.setBackground(Theme.rippleStroke(Theme.COLOR_SURFACE, Theme.COLOR_DIVIDER,
                1, Theme.RADIUS_LG, act));
        card.setPadding(Theme.dp(act, 14), Theme.dp(act, 14), Theme.dp(act, 14), Theme.dp(act, 12));
        LinearLayout.LayoutParams cardLp = Theme.match();
        cardLp.leftMargin = Theme.dp(act, Theme.SPACING_LG);
        cardLp.rightMargin = Theme.dp(act, Theme.SPACING_LG);
        cardLp.bottomMargin = Theme.dp(act, Theme.SPACING_MD);
        content.addView(card, cardLp);

        LinearLayout top = Theme.linear(act, LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setContentDescription(collection.name + ", открыть");
        top.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showTitles(collection); }
        });
        card.addView(top, Theme.match());

        FrameLayout iconBox = new FrameLayout(act);
        iconBox.setBackground(Theme.rounded(Theme.COLOR_PRIMARY_SOFT, Theme.RADIUS_MD, act));
        ImageView icon = Theme.icon(act, R.drawable.ic_heart, Theme.COLOR_PRIMARY, 22);
        iconBox.addView(icon, new FrameLayout.LayoutParams(Theme.dp(act, 22), Theme.dp(act, 22),
                Gravity.CENTER));
        top.addView(iconBox, new LinearLayout.LayoutParams(Theme.dp(act, 44), Theme.dp(act, 44)));

        LinearLayout titles = Theme.linear(act, LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Theme.dp(act, Theme.SPACING_MD);
        tlp.rightMargin = Theme.dp(act, Theme.SPACING_SM);
        top.addView(titles, tlp);

        TextView name = Theme.text(act, collection.name, 17, Theme.COLOR_ON_BG, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(name, Theme.match());

        StringBuilder metaText = new StringBuilder()
                .append(collection.titleKeys.size()).append(" ").append(pluralTitles(collection.titleKeys.size()));
        String updated = formatUpdated(collection.updatedTs);
        if (!updated.isEmpty()) metaText.append(" · ").append(updated);
        TextView meta = Theme.text(act, metaText.toString(), Theme.TEXT_BODY_SMALL,
                Theme.COLOR_ON_SURFACE_VARIANT, false);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams mlp = Theme.match();
        mlp.topMargin = Theme.dp(act, 3);
        titles.addView(meta, mlp);

        ImageView chevron = Theme.icon(act, R.drawable.ic_chevron_right,
                Theme.COLOR_ON_SURFACE_DISABLED, 20);
        top.addView(chevron, new LinearLayout.LayoutParams(Theme.dp(act, 20), Theme.dp(act, 20)));

        FlowLayout actions = new FlowLayout(act);
        actions.setGaps(Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_SM));
        LinearLayout.LayoutParams alp = Theme.match();
        alp.topMargin = Theme.dp(act, Theme.SPACING_MD);
        card.addView(actions, alp);
        actions.addView(Theme.pillButton(act, "Открыть", true, false, new View.OnClickListener() {
            @Override public void onClick(View v) { showTitles(collection); }
        }));
        actions.addView(Theme.pillButton(act, "Добавить тайтлы", false, false, new View.OnClickListener() {
            @Override public void onClick(View v) { showAddDialog(collection); }
        }));
        actions.addView(Theme.pillButton(act, "Переименовать", false, false, new View.OnClickListener() {
            @Override public void onClick(View v) { showRenameDialog(collection); }
        }));
        actions.addView(Theme.pillButton(act, "Удалить", false, true, new View.OnClickListener() {
            @Override public void onClick(View v) { confirmDelete(collection); }
        }));
    }

    private View dialogField(String label, EditText input) {
        LinearLayout box = Theme.dialogContent(act);
        box.addView(Theme.text(act, label, Theme.TEXT_BODY, Theme.COLOR_ON_SURFACE_VARIANT, false),
                Theme.match());
        LinearLayout.LayoutParams lp = Theme.match();
        lp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        box.addView(input, lp);
        return box;
    }

    private void showCreateDialog() {
        final EditText input = Theme.editText(act, "Например, «Лучшее за год»");
        Theme.dialogBuilder(act)
                .setTitle("Новая коллекция")
                .setView(dialogField("Название коллекции", input))
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Создать", (d, w) -> {
                    try {
                        manager.create(input.getText().toString());
                        render();
                    } catch (Exception e) {
                        Ui.toast(act, e.getMessage() == null ? "Не удалось создать" : e.getMessage());
                    }
                })
                .show();
    }

    private void showRenameDialog(final LibraryCollection collection) {
        final EditText input = Theme.editText(act, "Название коллекции");
        input.setText(collection.name);
        input.setSelection(input.getText().length());
        Theme.dialogBuilder(act)
                .setTitle("Переименовать")
                .setView(dialogField("Новое название", input))
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Сохранить", (d, w) -> {
                    try {
                        manager.rename(collection.id, input.getText().toString());
                        render();
                    } catch (Exception e) {
                        Ui.toast(act, e.getMessage() == null ? "Не удалось переименовать" : e.getMessage());
                    }
                })
                .show();
    }

    private void confirmDelete(final LibraryCollection collection) {
        Ui.confirm(act, "Удалить коллекцию?", "«" + collection.name + "» будет удалена. Библиотека не изменится.",
                "Удалить", new Runnable() {
                    @Override public void run() {
                        try {
                            manager.delete(collection.id);
                            if (collection.id.equals(openedId)) openedId = "";
                            render();
                        } catch (Exception e) {
                            Ui.toast(act, e.getMessage() == null ? "Не удалось удалить" : e.getMessage());
                        }
                    }
                });
    }

    private void showAddDialog(final LibraryCollection collection) {
        final List<Models.LibraryEntry> library = Store.library();
        if (library.isEmpty()) {
            Ui.toast(act, "Библиотека пуста");
            return;
        }
        final List<String> keys = new ArrayList<String>();
        final String[] labels = new String[library.size()];
        final boolean[] checked = new boolean[library.size()];
        for (int i = 0; i < library.size(); i++) {
            Models.LibraryEntry entry = library.get(i);
            String legacyKey = CollectionManager.titleKey(entry);
            String canonicalKey = canonicalKey(entry);
            keys.add(canonicalKey == null ? legacyKey : canonicalKey);
            labels[i] = value(entry.title).isEmpty() ? value(entry.url) : value(entry.title);
            checked[i] = collection.containsTitle(legacyKey)
                    || (canonicalKey != null && collection.containsTitle(canonicalKey));
        }
        Theme.dialogBuilder(act)
                .setTitle("Добавить тайтлы в «" + collection.name + "»")
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Добавить", (d, w) -> {
                    List<String> selected = new ArrayList<String>();
                    for (int i = 0; i < library.size(); i++) {
                        if (!checked[i]) continue;
                        Models.LibraryEntry entry = library.get(i);
                        String legacyKey = CollectionManager.titleKey(entry);
                        String canonicalKey = canonicalKey(entry);
                        if (collection.containsTitle(legacyKey)
                                || (canonicalKey != null && collection.containsTitle(canonicalKey))) continue;
                        selected.add(keys.get(i));
                    }
                    try {
                        manager.addTitleKeys(collection.id, selected);
                        render();
                    } catch (Exception e) {
                        Ui.toast(act, e.getMessage() == null ? "Не удалось добавить" : e.getMessage());
                    }
                })
                .show();
    }

    /** Opens a collection title list as an in-screen page of cards (not a plain text dialog). */
    private void showTitles(final LibraryCollection collection) {
        openedId = collection.id;
        render();
    }

    private TitleRow titleRow(String key) {
        return titleRow(key, snapshot());
    }

    private TitleRow titleRow(String key, StoreFacade.HomeSnapshot snapshot) {
        TitleRow row = new TitleRow();
        row.key = key;
        if (key.startsWith("legacy:")) {
            String raw = key.substring("legacy:".length());
            int separator = raw.indexOf('|');
            String source = separator < 0 ? "" : raw.substring(0, separator);
            String url = separator < 0 ? raw : raw.substring(separator + 1);
            Models.LibraryEntry entry = findLibraryEntry(source, url);
            row.label = entry == null || value(entry.title).isEmpty() ? url : value(entry.title);
            row.anime = entry;
            if (entry != null) {
                row.meta = entryMeta(entry);
                row.sourceLabel = Source.label(value(entry.source).isEmpty()
                        ? Source.ANIMAKIMA : entry.source);
            }
            return row;
        }
        if (key.startsWith("canonical:")) {
            String id = key.substring("canonical:".length());
            if (snapshot != null) for (AnimeTitle title : snapshot.titles) {
                if (!id.equals(title.id)) continue;
                Models.LibraryEntry entry = libraryEntryFor(title);
                row.label = value(title.canonicalTitle);
                if (row.label.isEmpty() && entry != null) row.label = value(entry.title);
                if (row.label.isEmpty()) row.label = "Без названия";
                row.anime = animeOf(title);
                if (entry != null) {
                    if (value(row.anime.poster).isEmpty()) row.anime.poster = value(entry.poster);
                    if (value(row.anime.url).isEmpty()) row.anime.url = value(entry.url);
                }
                row.meta = titleMeta(title, entry);
                String source = value(row.anime.source);
                if (source.isEmpty() && entry != null) source = value(entry.source);
                row.sourceLabel = Source.label(source.isEmpty() ? Source.ANIMAKIMA : source);
                return row;
            }
        }
        row.label = key;
        return row;
    }

    private Models.LibraryEntry libraryEntryFor(AnimeTitle title) {
        if (title == null) return null;
        List<Models.LibraryEntry> library = Store.library();
        for (AnimeSourceEntry source : title.sourceEntries) {
            if (source == null || value(source.url).isEmpty()) continue;
            for (Models.LibraryEntry entry : library) {
                if (!value(source.url).equals(value(entry.url))) continue;
                if (!value(entry.source).isEmpty()
                        && !value(entry.source).equals(value(source.source))) continue;
                return entry;
            }
        }
        return null;
    }

    private static String entryMeta(Models.LibraryEntry entry) {
        List<String> parts = new ArrayList<String>();
        addSeason(parts, entry.season);
        addEpisodes(parts, entry.episodes);
        if (entry.year > 0) parts.add(String.valueOf(entry.year));
        if (!value(entry.watchStatus).isEmpty()) {
            parts.add(Models.WatchStatus.label(entry.watchStatus));
        }
        return joinParts(parts);
    }

    private static String titleMeta(AnimeTitle title, Models.LibraryEntry entry) {
        List<String> parts = new ArrayList<String>();
        if (entry != null) addSeason(parts, entry.season);
        if (parts.isEmpty() && title != null && title.seasons != null && !title.seasons.isEmpty()) {
            int count = title.seasons.size();
            parts.add(count + " " + pluralSeasons(count));
        }
        if (entry != null) addEpisodes(parts, entry.episodes);
        if (entry != null && entry.year > 0) parts.add(String.valueOf(entry.year));
        else if (title != null && title.year > 0) parts.add(String.valueOf(title.year));
        String status = entry == null ? "" : value(entry.watchStatus);
        if (status.isEmpty() && title != null && title.userState != null) {
            status = value(title.userState.watchStatus);
        }
        if (!status.isEmpty()) parts.add(Models.WatchStatus.label(status));
        return joinParts(parts);
    }

    private static void addSeason(List<String> parts, String raw) {
        String s = value(raw).trim();
        if (s.isEmpty()) return;
        parts.add(hasLetters(s) ? s : "Сезон " + s);
    }

    private static void addEpisodes(List<String> parts, String raw) {
        String s = value(raw).trim();
        if (s.isEmpty()) return;
        parts.add(hasLetters(s) ? s : s + " эп.");
    }

    private static boolean hasLetters(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetter(s.charAt(i))) return true;
        }
        return false;
    }

    private static String joinParts(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part == null || part.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" · ");
            sb.append(part);
        }
        return sb.toString();
    }

    private Models.LibraryEntry findLibraryEntry(String source, String url) {
        for (Models.LibraryEntry entry : Store.library()) {
            if (!url.equals(value(entry.url))) continue;
            if (!value(source).isEmpty() && !value(source).equals(value(entry.source))) continue;
            return entry;
        }
        return null;
    }

    private String canonicalKey(Models.LibraryEntry entry) {
        StoreFacade.HomeSnapshot snapshot = snapshot();
        if (snapshot == null) return null;
        AnimeTitle title = snapshot.findTitle(entry);
        return title == null ? null : CollectionManager.titleKey(title);
    }

    private StoreFacade.HomeSnapshot snapshot() {
        if (store == null) return null;
        try {
            return StoreFacade.homeFrom(store);
        } catch (Exception e) {
            return null;
        }
    }

    private static Models.Anime animeOf(AnimeTitle title) {
        Models.Anime anime = new Models.Anime();
        anime.title = value(title.canonicalTitle);
        anime.poster = value(title.poster);
        anime.year = title.year;
        for (AnimeSourceEntry source : title.sourceEntries) {
            if (source == null || value(source.url).isEmpty()) continue;
            anime.url = value(source.url);
            anime.source = value(source.source);
            break;
        }
        return anime;
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    private static final class TitleRow {
        String key = "";
        String label = "";
        String meta = "";
        String sourceLabel = "";
        Models.Anime anime;
    }
}
