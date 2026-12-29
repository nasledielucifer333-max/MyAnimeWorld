package com.myanimeworld.app;

import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * In-memory реализация android SharedPreferences для plain-JVM тестов фасада.
 * Компилируется против android.jar; в рантайме настоящий org.json берётся из json.jar
 * (он раньше android.jar в classpath), android-интерфейсы — из android.jar.
 * Поддерживает симуляцию сбоя commit().
 */
public final class MockSharedPreferences implements SharedPreferences {
    private final Map<String, Object> map = new HashMap<String, Object>();
    private int failNextCommits = 0;
    private String failKey;
    private int failKeyCommits = 0;

    public synchronized void setFailNextCommits(int n) { failNextCommits = n; }

    public synchronized void setFailNextCommitsForKey(String key, int n) {
        failKey = key;
        failKeyCommits = n;
    }

    public synchronized void putRaw(String key, Object value) { map.put(key, value); }

    public synchronized String rawString(String key) {
        Object v = map.get(key);
        return v instanceof String ? (String) v : null;
    }

    public synchronized boolean rawContains(String key) { return map.containsKey(key); }

    @Override public synchronized Map<String, ?> getAll() { return new HashMap<String, Object>(map); }

    @Override public synchronized String getString(String key, String defValue) {
        Object v = map.get(key);
        return v instanceof String ? (String) v : defValue;
    }

    @Override public synchronized Set<String> getStringSet(String key, Set<String> defValues) {
        Object v = map.get(key);
        if (v instanceof Set) {
            @SuppressWarnings("unchecked") Set<String> s = (Set<String>) v;
            return new HashSet<String>(s);
        }
        return defValues;
    }

    @Override public synchronized int getInt(String key, int defValue) {
        Object v = map.get(key);
        return v instanceof Number ? ((Number) v).intValue() : defValue;
    }

    @Override public synchronized long getLong(String key, long defValue) {
        Object v = map.get(key);
        return v instanceof Number ? ((Number) v).longValue() : defValue;
    }

    @Override public synchronized float getFloat(String key, float defValue) {
        Object v = map.get(key);
        return v instanceof Number ? ((Number) v).floatValue() : defValue;
    }

    @Override public synchronized boolean getBoolean(String key, boolean defValue) {
        Object v = map.get(key);
        return v instanceof Boolean ? (Boolean) v : defValue;
    }

    @Override public synchronized boolean contains(String key) { return map.containsKey(key); }

    @Override public Editor edit() { return new MockEditor(); }

    @Override public void registerOnSharedPreferenceChangeListener(
            OnSharedPreferenceChangeListener listener) {}

    @Override public void unregisterOnSharedPreferenceChangeListener(
            OnSharedPreferenceChangeListener listener) {}

    private final class MockEditor implements Editor {
        private final Map<String, Object> pending = new HashMap<String, Object>();
        private boolean clear = false;

        @Override public Editor putString(String key, String value) { pending.put(key, value); return this; }

        @Override public Editor putStringSet(String key, Set<String> values) {
            pending.put(key, values == null ? null : new HashSet<String>(values));
            return this;
        }

        @Override public Editor putInt(String key, int value) { pending.put(key, value); return this; }

        @Override public Editor putLong(String key, long value) { pending.put(key, value); return this; }

        @Override public Editor putFloat(String key, float value) { pending.put(key, value); return this; }

        @Override public Editor putBoolean(String key, boolean value) { pending.put(key, value); return this; }

        @Override public Editor remove(String key) { pending.put(key, null); return this; }

        @Override public Editor clear() { clear = true; return this; }

        @Override public boolean commit() {
            synchronized (MockSharedPreferences.this) {
                if (failKeyCommits > 0 && failKey != null && pending.containsKey(failKey)) {
                    failKeyCommits--;
                    return false;
                }
                if (failNextCommits > 0) {
                    failNextCommits--;
                    return false; // сбой: ничего не применяем
                }
                applyPending();
                return true;
            }
        }

        @Override public void apply() {
            synchronized (MockSharedPreferences.this) {
                applyPending();
            }
        }

        private void applyPending() {
            if (clear) map.clear();
            for (Map.Entry<String, Object> e : pending.entrySet()) {
                if (e.getValue() == null) map.remove(e.getKey());
                else map.put(e.getKey(), e.getValue());
            }
        }
    }
}
