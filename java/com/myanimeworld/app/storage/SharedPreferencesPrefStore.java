package com.myanimeworld.app.storage;

import android.content.SharedPreferences;

/**
 * Android-адаптер PrefStore над SharedPreferences (файл maw_prefs).
 * Используется в приложении; в plain-JVM тестах не компилируется
 * (нужен android.jar) — тесты используют in-memory реализацию.
 */
public final class SharedPreferencesPrefStore implements PrefStore, PrefStore.StorageIdentity {
    private final SharedPreferences prefs;

    public SharedPreferencesPrefStore(SharedPreferences prefs) {
        this.prefs = prefs;
    }

    @Override public Object storageIdentity() {
        return prefs;
    }

    @Override public String getString(String key, String def) {
        return prefs.getString(key, def);
    }

    @Override public long getLong(String key, long def) {
        return prefs.getLong(key, def);
    }

    @Override public boolean getBoolean(String key, boolean def) {
        return prefs.getBoolean(key, def);
    }

    @Override public boolean contains(String key) {
        return prefs.contains(key);
    }

    @Override public Editor edit() {
        final SharedPreferences.Editor ed = prefs.edit();
        return new Editor() {
            @Override public Editor putString(String key, String value) {
                ed.putString(key, value);
                return this;
            }

            @Override public Editor putLong(String key, long value) {
                ed.putLong(key, value);
                return this;
            }

            @Override public Editor putBoolean(String key, boolean value) {
                ed.putBoolean(key, value);
                return this;
            }

            @Override public Editor remove(String key) {
                ed.remove(key);
                return this;
            }

            @Override public void apply() {
                ed.apply();
            }

            @Override public boolean commit() {
                return ed.commit();
            }
        };
    }
}
