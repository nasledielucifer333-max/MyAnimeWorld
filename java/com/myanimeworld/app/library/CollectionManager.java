package com.myanimeworld.app.library;

import com.myanimeworld.app.Models;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.ModelIds;
import com.myanimeworld.app.storage.PrefStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Transactional CRUD and membership operations for user-defined collections. */
public final class CollectionManager {
    private final CollectionStore store;
    private List<LibraryCollection> collections;

    public CollectionManager(PrefStore store) throws Exception {
        this(new CollectionStore(store));
    }

    public CollectionManager(CollectionStore store) throws Exception {
        if (store == null) throw new IllegalArgumentException("collection store is required");
        this.store = store;
        this.collections = store.load();
    }

    public synchronized List<LibraryCollection> list() {
        reload();
        return copies(collections);
    }

    public synchronized LibraryCollection get(String id) {
        reload();
        int index = indexOf(collections, id);
        return index < 0 ? null : LibraryCollection.copyOf(collections.get(index));
    }

    public synchronized LibraryCollection findByName(String name) {
        reload();
        String normalized = nameKey(name);
        for (LibraryCollection collection : collections) {
            if (nameKey(collection.name).equals(normalized)) return LibraryCollection.copyOf(collection);
        }
        return null;
    }

    public synchronized LibraryCollection create(String name) {
        return create(name, System.currentTimeMillis());
    }

    /** Creates with an explicit timestamp for deterministic tests and imports. */
    public synchronized LibraryCollection create(String name, long createdTs) {
        reload();
        String normalized = normalizeName(name);
        long created = createdTs >= 0 ? createdTs : System.currentTimeMillis();
        for (LibraryCollection collection : collections) {
            if (nameKey(collection.name).equals(nameKey(normalized))) {
                throw new IllegalArgumentException("collection name already exists");
            }
        }
        String id = "collection_" + ModelIds.sha256Hex(normalized + "\n" + created).substring(0, 24);
        if (indexOf(collections, id) >= 0) throw new IllegalArgumentException("collection id already exists");
        List<LibraryCollection> candidate = copies(collections);
        LibraryCollection createdCollection = new LibraryCollection(id, normalized, created);
        candidate.add(createdCollection);
        commit(candidate);
        return LibraryCollection.copyOf(createdCollection);
    }

    public synchronized LibraryCollection rename(String id, String name) {
        return rename(id, name, System.currentTimeMillis());
    }

    public synchronized LibraryCollection rename(String id, String name, long updatedTs) {
        reload();
        String normalized = normalizeName(name);
        List<LibraryCollection> candidate = copies(collections);
        int index = indexOf(candidate, id);
        if (index < 0) throw new IllegalArgumentException("collection not found: " + id);
        for (int i = 0; i < candidate.size(); i++) {
            if (i != index && nameKey(candidate.get(i).name).equals(nameKey(normalized))) {
                throw new IllegalArgumentException("collection name already exists");
            }
        }
        LibraryCollection target = candidate.get(index);
        target.rename(normalized);
        target.updatedTs = nextTimestamp(target.updatedTs, updatedTs);
        commit(candidate);
        return LibraryCollection.copyOf(target);
    }

    public synchronized LibraryCollection delete(String id) {
        reload();
        List<LibraryCollection> candidate = copies(collections);
        int index = indexOf(candidate, id);
        if (index < 0) throw new IllegalArgumentException("collection not found: " + id);
        LibraryCollection removed = LibraryCollection.copyOf(candidate.remove(index));
        commit(candidate);
        return removed;
    }

    public synchronized LibraryCollection addTitle(String collectionId, Models.Anime anime) {
        return addTitle(collectionId, anime, System.currentTimeMillis());
    }

    public synchronized LibraryCollection addTitle(String collectionId, Models.Anime anime, long updatedTs) {
        return addTitleKey(collectionId, titleKey(anime), updatedTs);
    }

    public synchronized LibraryCollection addCanonicalTitle(String collectionId, AnimeTitle title) {
        return addCanonicalTitle(collectionId, title, System.currentTimeMillis());
    }

    public synchronized LibraryCollection addCanonicalTitle(String collectionId, AnimeTitle title,
                                                              long updatedTs) {
        return addTitleKey(collectionId, titleKey(title), updatedTs);
    }

    public synchronized LibraryCollection addTitleKey(String collectionId, String titleKey) {
        return addTitleKey(collectionId, titleKey, System.currentTimeMillis());
    }

    public synchronized LibraryCollection addTitleKey(String collectionId, String titleKey,
                                                        long updatedTs) {
        return addTitleKeys(collectionId, java.util.Collections.singletonList(titleKey), updatedTs);
    }

    public synchronized LibraryCollection addTitleKeys(String collectionId, List<String> titleKeys) {
        return addTitleKeys(collectionId, titleKeys, System.currentTimeMillis());
    }

    /** Adds several keys with one atomic commit; invalid input leaves all state unchanged. */
    public synchronized LibraryCollection addTitleKeys(String collectionId, List<String> titleKeys,
                                                         long updatedTs) {
        reload();
        List<LibraryCollection> candidate = copies(collections);
        int index = indexOf(candidate, collectionId);
        if (index < 0) throw new IllegalArgumentException("collection not found: " + collectionId);
        LibraryCollection target = candidate.get(index);
        if (titleKeys == null || titleKeys.isEmpty()) return LibraryCollection.copyOf(target);
        boolean changed = false;
        for (String titleKey : titleKeys) {
            String key = validTitleKey(titleKey);
            if (!target.containsTitle(key)) {
                target.addTitle(key);
                changed = true;
            }
        }
        if (!changed) return LibraryCollection.copyOf(target);
        target.updatedTs = nextTimestamp(target.updatedTs, updatedTs);
        commit(candidate);
        return LibraryCollection.copyOf(target);
    }

    public synchronized LibraryCollection removeTitle(String collectionId, String titleKey) {
        return removeTitle(collectionId, titleKey, System.currentTimeMillis());
    }

    public synchronized LibraryCollection removeTitle(String collectionId, String titleKey,
                                                        long updatedTs) {
        reload();
        String key = validTitleKey(titleKey);
        List<LibraryCollection> candidate = copies(collections);
        int index = indexOf(candidate, collectionId);
        if (index < 0) throw new IllegalArgumentException("collection not found: " + collectionId);
        LibraryCollection target = candidate.get(index);
        if (!target.removeTitle(key)) return LibraryCollection.copyOf(target);
        target.updatedTs = nextTimestamp(target.updatedTs, updatedTs);
        commit(candidate);
        return LibraryCollection.copyOf(target);
    }

    public synchronized LibraryCollection removeTitle(String collectionId, Models.Anime anime) {
        return removeTitle(collectionId, anime, System.currentTimeMillis());
    }

    public synchronized LibraryCollection removeTitle(String collectionId, Models.Anime anime,
                                                        long updatedTs) {
        return removeTitle(collectionId, titleKey(anime), updatedTs);
    }

    public static String titleKey(Models.Anime anime) {
        if (anime == null || value(anime.url).isEmpty()) {
            throw new IllegalArgumentException("anime URL is required");
        }
        String source = value(anime.source);
        if (source.isEmpty()) source = "animakima";
        return "legacy:" + source + "|" + value(anime.url);
    }

    public static String titleKey(AnimeTitle title) {
        if (title == null || value(title.id).isEmpty()) {
            throw new IllegalArgumentException("canonical title id is required");
        }
        return "canonical:" + value(title.id);
    }

    private void reload() {
        try {
            collections = store.load();
        } catch (Exception e) {
            throw new IllegalStateException("Could not load collections", e);
        }
    }

    private void commit(List<LibraryCollection> candidate) {
        if (!store.save(candidate)) throw new IllegalStateException("Could not save collections");
        collections = candidate;
    }

    private static List<LibraryCollection> copies(List<LibraryCollection> input) {
        List<LibraryCollection> out = new ArrayList<LibraryCollection>();
        if (input != null) for (LibraryCollection collection : input) {
            if (collection != null) out.add(LibraryCollection.copyOf(collection));
        }
        return out;
    }

    private static int indexOf(List<LibraryCollection> input, String id) {
        for (int i = 0; i < input.size(); i++) {
            if (value(input.get(i).id).equals(value(id))) return i;
        }
        return -1;
    }

    private static String validTitleKey(String key) {
        String value = value(key);
        boolean canonical = value.startsWith("canonical:") && value.length() > "canonical:".length();
        int separator = value.indexOf('|');
        boolean legacy = value.startsWith("legacy:") && separator > "legacy:".length()
                && separator < value.length() - 1;
        if (!canonical && !legacy) throw new IllegalArgumentException("invalid title key");
        return value;
    }

    private static String nameKey(String name) {
        return normalizeName(name).toLowerCase(Locale.ROOT);
    }

    private static String normalizeName(String name) {
        String normalized = value(name).trim();
        if (normalized.isEmpty()) throw new IllegalArgumentException("collection name is required");
        return normalized;
    }

    private static long nextTimestamp(long current, long requested) {
        long value = requested >= 0 ? requested : System.currentTimeMillis();
        return Math.max(current, value);
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
