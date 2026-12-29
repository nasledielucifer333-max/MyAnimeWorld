package com.myanimeworld.app.library;

import com.myanimeworld.app.Models;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.ModelIds;
import com.myanimeworld.app.models.TitleCodec;
import com.myanimeworld.app.storage.PrefStore;
import com.myanimeworld.app.storage.StorageManager;
import com.myanimeworld.app.sync.ProgressSynchronizer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Persistent integration of user collections with library, favorites and backup.
 *
 * Collections remain user-owned membership lists. Favorite/status/progress changes
 * do not silently rewrite them; explicit favorite mirror operations are available,
 * and library deletion/pruning removes references atomically. All collection
 * mutations use one CollectionStore commit and update memory only after success.
 */
public final class CollectionIntegrator {
    public static final String BACKUP_COLLECTIONS_KEY = "collections";
    public static final int COLLECTIONS_SCHEMA_VERSION = 1;
    private static final int MAX_BACKUP_BYTES = 2 * 1024 * 1024;

    private final PrefStore prefStore;
    private final CollectionStore collectionStore;
    private List<LibraryCollection> collections;

    public CollectionIntegrator(PrefStore store) throws Exception {
        if (store == null) throw new IllegalArgumentException("store is required");
        prefStore = store;
        collectionStore = new CollectionStore(store);
        collections = collectionStore.load();
    }

    /** Result of a collection pruning or reconciliation operation. */
    public static final class Result {
        public boolean changed = false;
        public int collectionsChanged = 0;
        public final List<String> removedTitleKeys = new ArrayList<String>();
        public final List<String> collectionIds = new ArrayList<String>();
        public final List<String> warnings = new ArrayList<String>();
    }

    /** Result of restoring only the collections part of a backup. */
    public static final class RestoreResult {
        public boolean changed = false;
        public boolean collectionsPresent = false;
        public int collectionsRestored = 0;
        public final List<String> removedTitleKeys = new ArrayList<String>();
        public final List<String> warnings = new ArrayList<String>();
    }

    public synchronized List<LibraryCollection> list() {
        reload();
        return copies(collections);
    }

    public synchronized LibraryCollection get(String id) {
        reload();
        for (LibraryCollection collection : collections) {
            if (value(collection.id).equals(value(id))) return LibraryCollection.copyOf(collection);
        }
        return null;
    }

    /** Removes both legacy and deterministic canonical aliases of a library entry. */
    public synchronized Result removeLibraryTitle(Models.LibraryEntry entry) {
        return removeKeys(keysFor(entry));
    }

    /** Also removes aliases of matching canonical titles when a snapshot is available. */
    public synchronized Result removeLibraryTitle(Models.LibraryEntry entry,
                                                   List<AnimeTitle> canonicalTitles) {
        Set<String> keys = keysFor(entry);
        if (canonicalTitles != null) {
            for (AnimeTitle title : canonicalTitles) {
                if (matches(title, entry)) addTitleReferences(keys, title);
            }
        }
        return removeKeys(keys);
    }

    public synchronized Result removeLibraryTitle(String source, String url) {
        Models.LibraryEntry entry = new Models.LibraryEntry();
        entry.source = value(source);
        entry.url = value(url);
        return removeLibraryTitle(entry);
    }

    /** Removes every legacy key with this URL and canonical keys of matching titles. */
    public synchronized Result removeLibraryTitleByUrl(String url) throws Exception {
        if (value(url).isEmpty()) return new Result();
        Set<String> keys = new LinkedHashSet<String>();
        Models.LibraryEntry requested = new Models.LibraryEntry();
        requested.url = url;
        keys.addAll(keysFor(requested));
        StorageManager storage = new StorageManager(prefStore);
        JSONObject titlesJson = storage.readTitles();
        if (titlesJson != null) {
            JSONArray titles = titlesJson.optJSONArray("titles");
            if (titles != null) for (int i = 0; i < titles.length(); i++) {
                AnimeTitle title = TitleCodec.decode(titles.getJSONObject(i));
                if (matches(title, requested)) addTitleReferences(keys, title);
            }
        }
        return removeKeys(keys, url);
    }

    /** Removes a canonical title and every legacy source key belonging to it. */
    public synchronized Result removeLibraryTitle(AnimeTitle title) {
        Set<String> keys = new LinkedHashSet<String>();
        if (title != null && !value(title.id).isEmpty()) addTitleReferences(keys, title);
        return removeKeys(keys);
    }

    /**
     * Adds favorites to a collection without removing existing user membership.
     * Invalid/empty favorite rows are ignored, as they are by Store.favorites().
     */
    public synchronized LibraryCollection addFavorites(String collectionId,
                                                        List<Models.Anime> favorites) {
        return changeMembership(collectionId, favoriteTitleKeys(favorites), false);
    }

    /**
     * Makes a collection an explicit mirror of the supplied favorites. This is the
     * only operation that removes non-favorite membership; ordinary favorite
     * toggles never implicitly delete user collection entries.
     */
    public synchronized LibraryCollection syncFavorites(String collectionId,
                                                         List<Models.Anime> favorites) {
        return changeMembership(collectionId, favoriteTitleKeys(favorites), true);
    }

    public static List<String> favoriteTitleKeys(List<Models.Anime> favorites) {
        Set<String> out = new LinkedHashSet<String>();
        if (favorites != null) for (Models.Anime anime : favorites) {
            if (anime == null || value(anime.url).isEmpty()) continue;
            out.add(CollectionManager.titleKey(anime));
        }
        return new ArrayList<String>(out);
    }

    /** Returns a new list containing only entries with the requested watch status. */
    public static List<Models.LibraryEntry> filterByWatchStatus(
            List<Models.LibraryEntry> input, String status) {
        List<Models.LibraryEntry> out = new ArrayList<Models.LibraryEntry>();
        String requested = value(status);
        if (input != null) for (Models.LibraryEntry entry : input) {
            if (entry != null && value(entry.watchStatus).equals(requested)) out.add(entry);
        }
        return out;
    }

    /** Projects collection keys by status; the empty key means no watch status. */
    public static Map<String, List<String>> titleKeysByWatchStatus(
            List<Models.LibraryEntry> input) {
        Map<String, List<String>> out = new LinkedHashMap<String, List<String>>();
        if (input != null) for (Models.LibraryEntry entry : input) {
            if (entry == null || value(entry.url).isEmpty()) continue;
            String status = value(entry.watchStatus);
            List<String> keys = out.get(status);
            if (keys == null) {
                keys = new ArrayList<String>();
                out.put(status, keys);
            }
            String key = CollectionManager.titleKey(entry);
            if (!keys.contains(key)) keys.add(key);
        }
        return out;
    }

    /** Runs the existing Stage II startup synchronization against persisted titles. */
    public ProgressSynchronizer.Result synchronizeProgress() {
        return ProgressSynchronizer.start(prefStore);
    }

    public static ProgressSynchronizer.Result synchronizeProgress(PrefStore store) {
        return ProgressSynchronizer.start(store);
    }

    /**
     * Prunes references absent from the supplied library/favorites/canonical snapshot.
     * A null canonicalTitles list means canonical data is unknown, so canonical keys
     * are preserved rather than guessed away. Null library and favorites together
     * with null canonicalTitles is an unknown snapshot and is a no-op.
     */
    public synchronized Result reconcile(List<Models.LibraryEntry> library,
                                         List<Models.Anime> favorites,
                                         List<AnimeTitle> canonicalTitles) {
        if (library == null && favorites == null && canonicalTitles == null) {
            Result unknown = new Result();
            unknown.warnings.add("library snapshot is unknown; collections left unchanged");
            return unknown;
        }
        Set<String> valid = new HashSet<String>();
        if (library != null) for (Models.LibraryEntry entry : library) addEntryReferences(valid, entry);
        if (favorites != null) for (Models.Anime anime : favorites) addEntryReferences(valid, anime);
        boolean preserveCanonical = canonicalTitles == null;
        if (canonicalTitles != null) for (AnimeTitle title : canonicalTitles) {
            addTitleReferences(valid, title);
        }
        reload();
        PruneResult pruned = pruneCollections(collections, valid, preserveCanonical);
        if (pruned.result.changed) commit(pruned.collections);
        return pruned.result;
    }

    /** Pure orphan check for callers that already have an explicit valid-key set. */
    public static List<String> findOrphanedTitleKeys(List<LibraryCollection> input,
                                                      Set<String> validKeys) {
        Set<String> out = new LinkedHashSet<String>();
        if (input != null) for (LibraryCollection collection : input) {
            if (collection == null) continue;
            for (String key : collection.titleKeys) {
                if (validKeys == null || !validKeys.contains(key)) out.add(value(key));
            }
        }
        return new ArrayList<String>(out);
    }

    /** Adds the current collections to a v1 or v2 backup and reseals its checksum. */
    public synchronized JSONObject exportBackup(JSONObject baseBackup) throws Exception {
        return addCollectionsToBackup(baseBackup, list());
    }

    /**
     * Restores only collections from an already validated/imported base backup.
     * Missing collections field means an old backup: current collections are kept.
     * If complete reference data is present, orphaned keys are pruned before one commit.
     * Partial backups preserve unknown references instead of guessing at deletions.
     */
    public synchronized RestoreResult restoreBackup(JSONObject backup) throws Exception {
        reload();
        JSONObject root = parseBackupRoot(backup);
        RestoreResult out = new RestoreResult();
        if (!root.has(BACKUP_COLLECTIONS_KEY)) {
            out.warnings.add("backup has no collections field; current collections preserved");
            return out;
        }
        out.collectionsPresent = true;
        List<LibraryCollection> restored = decodeCollections(root);
        ReferenceData references = readReferenceData(root);
        List<LibraryCollection> candidate = restored;
        if (references != null && references.complete) {
            PruneResult pruned = pruneCollections(restored, references.validKeys,
                    references.preserveCanonical);
            candidate = pruned.collections;
            out.removedTitleKeys.addAll(pruned.result.removedTitleKeys);
            out.warnings.addAll(pruned.result.warnings);
        } else if (references != null) {
            out.warnings.add("partial backup reference data; unknown collection references preserved");
        } else {
            out.warnings.add("backup has no reference data; collections preserved without pruning");
        }
        out.collectionsRestored = candidate.size();
        if (!sameCollections(collections, candidate)) {
            commit(candidate);
            out.changed = true;
        }
        return out;
    }

    public static RestoreResult restoreCollections(PrefStore store, JSONObject backup) throws Exception {
        return new CollectionIntegrator(store).restoreBackup(backup);
    }

    /** Adds an optional, versioned collections object and always writes a fresh checksum. */
    public static JSONObject addCollectionsToBackup(JSONObject baseBackup,
                                                     List<LibraryCollection> collections)
            throws Exception {
        JSONObject root = parseBackupRoot(baseBackup);
        root.remove("checksum");
        root.put(BACKUP_COLLECTIONS_KEY, encodeCollections(collections));
        root.put("checksum", sha256Hex(canonicalJson(root)));
        if (root.toString(2).getBytes("UTF-8").length > MAX_BACKUP_BYTES) {
            throw new Exception("Backup exceeds the 2 MB limit");
        }
        return root;
    }

    /** Reads collections from either backup version; absent field means empty list. */
    public static List<LibraryCollection> readCollectionsFromBackup(JSONObject backup)
            throws Exception {
        return decodeCollections(parseBackupRoot(backup));
    }

    private synchronized Result removeKeys(Set<String> keys) {
        return removeKeys(keys, null);
    }

    private synchronized Result removeKeys(Set<String> keys, String url) {
        Result result = new Result();
        if (keys == null || keys.isEmpty()) return result;
        reload();
        List<LibraryCollection> candidate = copies(collections);
        Set<String> removed = new LinkedHashSet<String>();
        Set<String> changedIds = new LinkedHashSet<String>();
        for (LibraryCollection collection : candidate) {
            List<String> kept = new ArrayList<String>();
            boolean changed = false;
            for (String key : collection.titleKeys) {
                if (keys.contains(key) || isLegacyUrl(key, url)) {
                    removed.add(key);
                    changed = true;
                } else {
                    kept.add(key);
                }
            }
            if (changed) {
                collection.titleKeys.clear();
                collection.titleKeys.addAll(kept);
                collection.updatedTs = nextTimestamp(collection);
                changedIds.add(collection.id);
            }
        }
        if (!removed.isEmpty()) {
            commit(candidate);
            result.changed = true;
            result.collectionsChanged = changedIds.size();
            result.removedTitleKeys.addAll(removed);
            result.collectionIds.addAll(changedIds);
        }
        return result;
    }

    private synchronized LibraryCollection changeMembership(String collectionId,
                                                             List<String> desired,
                                                             boolean mirror) {
        reload();
        List<LibraryCollection> candidate = copies(collections);
        LibraryCollection target = null;
        for (LibraryCollection collection : candidate) {
            if (value(collection.id).equals(value(collectionId))) {
                target = collection;
                break;
            }
        }
        if (target == null) throw new IllegalArgumentException("collection not found: " + collectionId);
        Set<String> uniqueDesired = new LinkedHashSet<String>(desired);
        List<String> next = new ArrayList<String>();
        if (mirror) {
            next.addAll(uniqueDesired);
        } else {
            next.addAll(target.titleKeys);
            for (String key : uniqueDesired) if (!next.contains(key)) next.add(key);
        }
        if (next.equals(target.titleKeys)) return LibraryCollection.copyOf(target);
        target.titleKeys.clear();
        target.titleKeys.addAll(next);
        target.updatedTs = nextTimestamp(target);
        commit(candidate);
        return LibraryCollection.copyOf(target);
    }

    private void reload() {
        try {
            collections = collectionStore.load();
        } catch (Exception e) {
            throw new IllegalStateException("Could not load collections", e);
        }
    }

    private void commit(List<LibraryCollection> candidate) {
        if (!collectionStore.save(candidate)) throw new IllegalStateException("Could not save collections");
        collections = candidate;
    }

    private static PruneResult pruneCollections(List<LibraryCollection> input,
                                                 Set<String> validKeys,
                                                 boolean preserveCanonical) {
        List<LibraryCollection> candidate = copies(input);
        Result result = new Result();
        Set<String> removed = new LinkedHashSet<String>();
        Set<String> changedIds = new LinkedHashSet<String>();
        for (LibraryCollection collection : candidate) {
            List<String> kept = new ArrayList<String>();
            boolean changed = false;
            for (String key : collection.titleKeys) {
                boolean keep = validKeys != null && validKeys.contains(key);
                if (preserveCanonical && value(key).startsWith("canonical:")) keep = true;
                if (keep) kept.add(key);
                else {
                    removed.add(value(key));
                    changed = true;
                }
            }
            if (changed) {
                collection.titleKeys.clear();
                collection.titleKeys.addAll(kept);
                collection.updatedTs = nextTimestamp(collection);
                changedIds.add(collection.id);
                result.warnings.add("pruned orphaned title keys from collection " + collection.id);
            }
        }
        if (!removed.isEmpty()) {
            result.changed = true;
            result.collectionsChanged = changedIds.size();
            result.removedTitleKeys.addAll(removed);
            result.collectionIds.addAll(changedIds);
        }
        return new PruneResult(candidate, result);
    }

    private static final class PruneResult {
        final List<LibraryCollection> collections;
        final Result result;
        PruneResult(List<LibraryCollection> collections, Result result) {
            this.collections = collections;
            this.result = result;
        }
    }

    private static final class ReferenceData {
        final Set<String> validKeys = new HashSet<String>();
        boolean preserveCanonical = false;
        boolean known = false;
        boolean complete = false;
    }

    private static ReferenceData readReferenceData(JSONObject root) throws Exception {
        ReferenceData out = new ReferenceData();
        boolean favoritesPresent = root.has("favorites");
        boolean libraryPresent = root.has("library");
        boolean canonicalPresent = root.optJSONObject("titles") != null;
        if (root.has("favorites") && root.optJSONArray("favorites") == null) {
            throw new Exception("invalid favorites array in backup");
        }
        if (root.has("library") && root.optJSONArray("library") == null) {
            throw new Exception("invalid library array in backup");
        }
        if (root.has("titles") && root.optJSONObject("titles") == null) {
            throw new Exception("invalid titles object in backup");
        }
        JSONArray favorites = root.optJSONArray("favorites");
        if (favorites != null) {
            out.known = true;
            for (int i = 0; i < favorites.length(); i++) {
                JSONObject object = favorites.optJSONObject(i);
                if (object == null) throw new Exception("invalid favorite in backup");
                Models.Anime anime = new Models.Anime();
                anime.fromJson(object);
                addEntryReferences(out.validKeys, anime);
            }
        }
        JSONArray library = root.optJSONArray("library");
        if (library != null) {
            out.known = true;
            for (int i = 0; i < library.length(); i++) {
                JSONObject object = library.optJSONObject(i);
                if (object == null) throw new Exception("invalid library entry in backup");
                Models.LibraryEntry entry = new Models.LibraryEntry();
                entry.fromJson(object);
                addEntryReferences(out.validKeys, entry);
            }
        }
        JSONObject titles = root.optJSONObject("titles");
        if (titles != null) {
            out.known = true;
            out.preserveCanonical = false;
            JSONArray array = titles.optJSONArray("titles");
            if (array == null) throw new Exception("missing titles array in backup v2");
            for (int i = 0; i < array.length(); i++) {
                AnimeTitle title = TitleCodec.decode(array.getJSONObject(i));
                addTitleReferences(out.validKeys, title);
            }
        }
        out.complete = favoritesPresent && libraryPresent
                && (root.optInt("version", -1) != 2 || canonicalPresent);
        return out.known ? out : null;
    }

    private static Set<String> keysFor(Models.Anime anime) {
        Set<String> out = new LinkedHashSet<String>();
        addEntryReferences(out, anime);
        return out;
    }

    private static void addEntryReferences(Set<String> out, Models.Anime anime) {
        if (anime == null || value(anime.url).isEmpty()) return;
        out.add(CollectionManager.titleKey(anime));
        String source = value(anime.source);
        if (source.isEmpty()) source = "animakima";
        out.add("canonical:" + ModelIds.legacyTitleId(source, anime.url));
    }

    private static void addTitleReferences(Set<String> out, AnimeTitle title) {
        if (title == null || value(title.id).isEmpty()) return;
        out.add(CollectionManager.titleKey(title));
        if (title.sourceEntries != null) for (AnimeSourceEntry source : title.sourceEntries) {
            if (source == null || value(source.url).isEmpty()) continue;
            String sourceId = value(source.source);
            if (sourceId.isEmpty()) sourceId = "animakima";
            out.add("legacy:" + sourceId + "|" + source.url);
        }
    }

    private static boolean isLegacyUrl(String key, String url) {
        if (url == null || !value(key).startsWith("legacy:")) return false;
        String raw = key.substring("legacy:".length());
        int separator = raw.indexOf('|');
        return separator >= 0 && url.equals(raw.substring(separator + 1));
    }

    private static boolean matches(AnimeTitle title, Models.Anime anime) {
        if (title == null || anime == null || value(anime.url).isEmpty()) return false;
        String source = value(anime.source);
        if (source.isEmpty()) source = "animakima";
        if (value(title.id).equals(ModelIds.legacyTitleId(source, anime.url))) return true;
        if (title.sourceEntries != null) for (AnimeSourceEntry entry : title.sourceEntries) {
            if (entry == null || !anime.url.equals(entry.url)) continue;
            if (value(anime.source).isEmpty() || value(anime.source).equals(entry.source)) return true;
        }
        return false;
    }

    private static long nextTimestamp(LibraryCollection collection) {
        return Math.max(collection.updatedTs,
                Math.max(collection.createdTs, System.currentTimeMillis()));
    }

    private static List<LibraryCollection> copies(List<LibraryCollection> input) {
        List<LibraryCollection> out = new ArrayList<LibraryCollection>();
        if (input != null) for (LibraryCollection collection : input) {
            if (collection != null) out.add(LibraryCollection.copyOf(collection));
        }
        return out;
    }

    private static boolean sameCollections(List<LibraryCollection> a, List<LibraryCollection> b) {
        if (a == b) return true;
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            LibraryCollection x = a.get(i);
            LibraryCollection y = b.get(i);
            if (!value(x.id).equals(value(y.id)) || !value(x.name).equals(value(y.name))
                    || x.createdTs != y.createdTs || x.updatedTs != y.updatedTs
                    || !x.titleKeys.equals(y.titleKeys)) return false;
        }
        return true;
    }

    private static JSONObject encodeCollections(List<LibraryCollection> collections) throws Exception {
        JSONObject root = new JSONObject();
        root.put("schema", COLLECTIONS_SCHEMA_VERSION);
        JSONArray array = new JSONArray();
        Set<String> ids = new HashSet<String>();
        if (collections != null) for (LibraryCollection collection : collections) {
            if (collection == null) throw new Exception("null collection");
            List<String> errors = collection.validate();
            if (!errors.isEmpty()) throw new Exception("invalid collection: " + errors);
            if (!ids.add(collection.id)) throw new Exception("duplicate collection id: " + collection.id);
            array.put(collection.toJson());
        }
        root.put("collections", array);
        return root;
    }

    private static List<LibraryCollection> decodeCollections(JSONObject root) throws Exception {
        List<LibraryCollection> out = new ArrayList<LibraryCollection>();
        if (!root.has(BACKUP_COLLECTIONS_KEY)) return out;
        Object raw = root.opt(BACKUP_COLLECTIONS_KEY);
        JSONArray array;
        if (raw instanceof JSONObject) {
            JSONObject collections = (JSONObject) raw;
            if (collections.optInt("schema", -1) != COLLECTIONS_SCHEMA_VERSION) {
                throw new Exception("unsupported collections schema");
            }
            array = collections.optJSONArray("collections");
            if (array == null) throw new Exception("missing collections array");
        } else if (raw instanceof JSONArray) {
            // Early development backups used a bare array; accept them as schema 1.
            array = (JSONArray) raw;
        } else {
            throw new Exception("invalid collections field in backup");
        }
        Set<String> ids = new HashSet<String>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject object = array.optJSONObject(i);
            if (object == null) throw new Exception("invalid collection at " + i);
            LibraryCollection collection = LibraryCollection.fromJson(object);
            if (!ids.add(collection.id)) throw new Exception("duplicate collection id: " + collection.id);
            out.add(collection);
        }
        return out;
    }

    private static JSONObject parseBackupRoot(JSONObject backup) throws Exception {
        if (backup == null) throw new Exception("backup is required");
        if (!"myanimeworld.backup".equals(backup.optString("format", ""))) {
            throw new Exception("unknown backup format");
        }
        int version = backup.optInt("version", -1);
        if (version != 1 && version != 2) throw new Exception("unsupported backup version: " + version);
        if (backup.has("checksum")) verifyChecksum(backup);
        return new JSONObject(backup.toString());
    }

    private static void verifyChecksum(JSONObject root) throws Exception {
        String expected = root.optString("checksum", "").trim().toLowerCase(Locale.US);
        if (!expected.matches("[0-9a-f]{64}")) throw new Exception("invalid backup checksum");
        JSONObject copy = new JSONObject(root.toString());
        copy.remove("checksum");
        String actual = sha256Hex(canonicalJson(copy));
        if (!expected.equals(actual)) throw new Exception("backup checksum mismatch");
    }

    // Store's canonical JSON/checksum algorithm, kept local to avoid changing Store API.
    private static String canonicalJson(Object value) throws Exception {
        StringBuilder out = new StringBuilder();
        writeCanonical(value, out);
        return out.toString();
    }

    private static void writeCanonical(Object value, StringBuilder out) throws Exception {
        if (value == null || value == JSONObject.NULL) {
            out.append("null");
        } else if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            String[] keys = sortedKeys(object);
            out.append('{');
            for (int i = 0; i < keys.length; i++) {
                if (i > 0) out.append(',');
                writeCanonicalString(keys[i], out);
                out.append(':');
                writeCanonical(object.opt(keys[i]), out);
            }
            out.append('}');
        } else if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            out.append('[');
            for (int i = 0; i < array.length(); i++) {
                if (i > 0) out.append(',');
                writeCanonical(array.opt(i), out);
            }
            out.append(']');
        } else if (value instanceof String) {
            writeCanonicalString((String) value, out);
        } else if (value instanceof Boolean) {
            out.append(((Boolean) value).booleanValue() ? "true" : "false");
        } else if (value instanceof Number) {
            if (value instanceof Double || value instanceof Float) {
                double number = ((Number) value).doubleValue();
                if (Double.isNaN(number) || Double.isInfinite(number)) {
                    throw new Exception("invalid JSON number");
                }
                if (number == Math.rint(number) && Math.abs(number) <= 9007199254740991d) {
                    out.append(String.valueOf((long) number));
                } else {
                    out.append(String.valueOf(number));
                }
            } else {
                out.append(String.valueOf(((Number) value).longValue()));
            }
        } else {
            writeCanonicalString(String.valueOf(value), out);
        }
    }

    private static String[] sortedKeys(JSONObject object) {
        JSONArray names = object.names();
        int count = names == null ? 0 : names.length();
        String[] keys = new String[count];
        for (int i = 0; i < count; i++) keys[i] = names.optString(i, "");
        Arrays.sort(keys);
        return keys;
    }

    private static void writeCanonicalString(String value, StringBuilder out) {
        if (value == null) {
            out.append("null");
            return;
        }
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20) out.append(String.format(Locale.US, "\\u%04x", (int) c));
                    else out.append(c);
            }
        }
        out.append('"');
    }

    private static String sha256Hex(String value) throws Exception {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes("UTF-8"));
            StringBuilder out = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) out.append(String.format(Locale.US, "%02x", b & 0xff));
            return out.toString();
        } catch (Exception e) {
            throw new Exception("could not calculate backup checksum", e);
        }
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
