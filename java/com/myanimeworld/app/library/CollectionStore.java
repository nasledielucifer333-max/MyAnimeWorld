package com.myanimeworld.app.library;

import com.myanimeworld.app.storage.PrefStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Versioned, atomic persistence for user-defined collections. */
public final class CollectionStore {
    public static final String STORAGE_KEY = "custom_collections_v1";
    public static final int SCHEMA_VERSION = 1;

    private final PrefStore store;

    public CollectionStore(PrefStore store) {
        if (store == null) throw new IllegalArgumentException("store is required");
        this.store = store;
    }

    /** Missing key means an empty collection set; malformed data is reported, never erased. */
    public List<LibraryCollection> load() throws Exception {
        String raw = store.getString(STORAGE_KEY, "");
        List<LibraryCollection> out = new ArrayList<LibraryCollection>();
        if (raw == null || raw.trim().isEmpty()) return out;
        JSONObject root = new JSONObject(raw);
        if (root.optInt("schema", -1) != SCHEMA_VERSION) {
            throw new Exception("unsupported collections schema");
        }
        JSONArray array = root.optJSONArray("collections");
        if (array == null) throw new Exception("missing collections array");
        for (int i = 0; i < array.length(); i++) {
            out.add(LibraryCollection.fromJson(array.getJSONObject(i)));
        }
        validateUniqueIds(out);
        return out;
    }

    /** Writes the complete candidate in one synchronous atomic commit. */
    public boolean save(List<LibraryCollection> collections) {
        if (collections == null) throw new IllegalArgumentException("collections are required");
        try {
            validateUniqueIds(collections);
            JSONArray array = new JSONArray();
            for (LibraryCollection collection : collections) {
                if (collection == null) throw new Exception("null collection");
                array.put(collection.toJson());
            }
            JSONObject root = new JSONObject();
            root.put("schema", SCHEMA_VERSION);
            root.put("collections", array);
            return store.edit().putString(STORAGE_KEY, root.toString()).commit();
        } catch (Exception e) {
            throw new IllegalArgumentException("could not encode collections", e);
        }
    }

    private static void validateUniqueIds(List<LibraryCollection> collections) throws Exception {
        for (int i = 0; i < collections.size(); i++) {
            LibraryCollection collection = collections.get(i);
            if (collection == null) throw new Exception("null collection at " + i);
            List<String> errors = collection.validate();
            if (!errors.isEmpty()) throw new Exception("invalid collection at " + i + ": " + errors);
            for (int j = 0; j < i; j++) {
                if (collection.id.equals(collections.get(j).id)) {
                    throw new Exception("duplicate collection id: " + collection.id);
                }
            }
        }
    }
}
