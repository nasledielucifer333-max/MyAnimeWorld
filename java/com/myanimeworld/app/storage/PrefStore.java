package com.myanimeworld.app.storage;

/**
 * Абстракция над хранилищем ключей (SharedPreferences в приложении, in-memory
 * в unit-тестах). Минимальный набор операций, достаточный для StorageManager
 * и MigrationManager. Атомарность записи обеспечивается единым Editor.commit().
 */
public interface PrefStore {
    /** Optional identity of the underlying storage for wrappers and decorators. */
    interface StorageIdentity {
        Object storageIdentity();
    }

    String getString(String key, String def);

    long getLong(String key, long def);

    boolean getBoolean(String key, boolean def);

    boolean contains(String key);

    Editor edit();

    interface Editor {
        Editor putString(String key, String value);

        Editor putLong(String key, long value);

        Editor putBoolean(String key, boolean value);

        Editor remove(String key);

        /** Асинхронная запись (как SharedPreferences.apply). */
        void apply();

        /** Синхронная атомарная запись; false = не удалось записать. */
        boolean commit();
    }
}
