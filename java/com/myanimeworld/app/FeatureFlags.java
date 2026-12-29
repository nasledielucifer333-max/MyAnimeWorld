package com.myanimeworld.app;

import com.myanimeworld.app.storage.PrefStore;

/**
 * Runtime feature flags (ЭТАП I.8). Ключи хранятся в том же PrefStore,
 * поэтому включение/отключение не требует пересборки приложения.
 */
public final class FeatureFlags {
    public static final String NEW_MODEL = "new_model";
    /** Совместимость с уже COMMITTED структурами до появления explicit flag. */
    public static final boolean NEW_MODEL_DEFAULT = true;
    private static final String PREFIX = "feature_flag_";

    private FeatureFlags() {}

    private static String key(String flag) {
        return PREFIX + (flag == null ? "" : flag);
    }

    /** Unknown flags fail-closed by default. */
    public static boolean isEnabled(PrefStore store, String flag) {
        return isEnabled(store, flag, false);
    }

    public static boolean isEnabled(PrefStore store, String flag, boolean defaultValue) {
        if (store == null || flag == null || flag.isEmpty()) return defaultValue;
        try {
            return store.getBoolean(key(flag), defaultValue);
        } catch (Exception e) {
            return defaultValue;
        }
    }

    /** Synchronous durable toggle; false means the flag was not persisted. */
    public static boolean setEnabled(PrefStore store, String flag, boolean enabled) {
        if (store == null || flag == null || flag.isEmpty()) return false;
        try {
            return store.edit().putBoolean(key(flag), enabled).commit();
        } catch (Exception e) {
            return false;
        }
    }

    /** Returns the resulting value; on a failed write returns the previous value. */
    public static boolean toggle(PrefStore store, String flag, boolean defaultValue) {
        boolean next = !isEnabled(store, flag, defaultValue);
        if (setEnabled(store, flag, next)) return next;
        return isEnabled(store, flag, defaultValue);
    }
}
