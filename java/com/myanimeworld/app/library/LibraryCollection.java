package com.myanimeworld.app.library;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** User-defined collection of canonical or legacy title keys. */
public final class LibraryCollection {
    public static final int SCHEMA_VERSION = 1;

    public String id = "";
    public String name = "";
    public final List<String> titleKeys = new ArrayList<String>();
    public long createdTs = 0;
    public long updatedTs = 0;

    public LibraryCollection() {}

    public LibraryCollection(String id, String name, long createdTs) {
        this.id = value(id);
        this.name = value(name).trim();
        this.createdTs = createdTs;
        this.updatedTs = createdTs;
    }

    public boolean containsTitle(String titleKey) {
        return titleKey != null && titleKeys.contains(titleKey);
    }

    public void addTitle(String titleKey) {
        String key = value(titleKey);
        if (key.isEmpty()) throw new IllegalArgumentException("title key is required");
        if (!titleKeys.contains(key)) titleKeys.add(key);
    }

    public boolean removeTitle(String titleKey) {
        return titleKeys.remove(titleKey);
    }

    public void rename(String newName) {
        String normalized = value(newName).trim();
        if (normalized.isEmpty()) throw new IllegalArgumentException("collection name is required");
        name = normalized;
    }

    public List<String> validate() {
        List<String> errors = new ArrayList<String>();
        if (value(id).isEmpty()) errors.add("empty collection id");
        if (value(name).trim().isEmpty()) errors.add("empty collection name");
        if (!value(name).equals(value(name).trim())) errors.add("collection name is not trimmed");
        if (createdTs < 0 || updatedTs < 0) errors.add("negative timestamp");
        if (updatedTs < createdTs) errors.add("updatedTs before createdTs");
        for (int i = 0; i < titleKeys.size(); i++) {
            String key = titleKeys.get(i);
            String candidate = value(key);
            if (candidate.isEmpty()) errors.add("empty title key at " + i);
            if (!candidate.isEmpty()) {
                boolean canonical = candidate.startsWith("canonical:")
                        && candidate.length() > "canonical:".length();
                int separator = candidate.indexOf('|');
                boolean legacy = candidate.startsWith("legacy:")
                        && separator > "legacy:".length() && separator < candidate.length() - 1;
                if (!canonical && !legacy) errors.add("malformed title key at " + i);
            }
            if (titleKeys.indexOf(key) != i) errors.add("duplicate title key at " + i);
        }
        return errors;
    }

    public JSONObject toJson() throws JSONException {
        List<String> errors = validate();
        if (!errors.isEmpty()) throw new JSONException("invalid collection: " + errors);
        JSONObject out = new JSONObject();
        out.put("id", id);
        out.put("name", name);
        out.put("createdTs", createdTs);
        out.put("updatedTs", updatedTs);
        JSONArray titles = new JSONArray();
        for (String key : titleKeys) titles.put(key);
        out.put("titleKeys", titles);
        return out;
    }

    public static LibraryCollection fromJson(JSONObject root) throws JSONException {
        if (root == null) throw new JSONException("null collection");
        LibraryCollection out = new LibraryCollection(
                root.optString("id", ""), root.optString("name", ""), root.optLong("createdTs", 0));
        out.updatedTs = root.optLong("updatedTs", out.createdTs);
        JSONArray titles = root.optJSONArray("titleKeys");
        if (titles == null) throw new JSONException("missing titleKeys");
        for (int i = 0; i < titles.length(); i++) out.titleKeys.add(titles.optString(i, ""));
        List<String> errors = out.validate();
        if (!errors.isEmpty()) throw new JSONException("invalid collection: " + errors);
        return out;
    }

    public static LibraryCollection copyOf(LibraryCollection other) {
        if (other == null) return new LibraryCollection();
        LibraryCollection out = new LibraryCollection(other.id, other.name, other.createdTs);
        out.updatedTs = other.updatedTs;
        out.titleKeys.addAll(other.titleKeys);
        return out;
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
