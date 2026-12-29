package com.myanimeworld.app.storage;

import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.UserStateCodec;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Работа с НОВЫМИ ключами модели (ЭТАП I.2). Существующие ключи Store
 * не читаются и не изменяются здесь — только новые:
 *   titles_v1, progress_v1, legacy_map_v1, migration_state_v1.
 *
 * Активация новой структуры возможна ТОЛЬКО при состоянии migration_state_v1=COMMITTED:
 * reads titles/progress/legacy_map возвращают null, пока состояние не COMMITTED.
 * Данные и флаг COMMITTED записываются ОДНИМ атомарным Editor.commit()
 * (паттерн Store.importBackup: валидация в памяти -> один Editor -> commit),
 * поэтому частичной активации быть не может.
 */
public final class StorageManager {
    public static final String KEY_TITLES = "titles_v1";
    public static final String KEY_PROGRESS = "progress_v1";
    public static final String KEY_LEGACY_MAP = "legacy_map_v1";
    public static final String KEY_MIGRATION_STATE = "migration_state_v1";

    public static final String STATE_NONE = "NONE";
    public static final String STATE_PREPARING = "PREPARING";
    public static final String STATE_RUNNING = "RUNNING";
    public static final String STATE_COMMITTED = "COMMITTED";
    public static final String STATE_FAILED = "FAILED";

    private final PrefStore store;

    public StorageManager(PrefStore store) {
        this.store = store;
    }

    public PrefStore store() { return store; }

    // ---------------------------------------------------------- state machine

    public String getMigrationState() {
        String s = store.getString(KEY_MIGRATION_STATE, STATE_NONE);
        return s == null ? STATE_NONE : s;
    }

    public void setMigrationState(String state) {
        store.edit().putString(KEY_MIGRATION_STATE, state).commit();
    }

    public boolean isCommitted() {
        return STATE_COMMITTED.equals(getMigrationState());
    }

    /** Новая структура активна только после COMMITTED. */
    public boolean isActive() {
        return isCommitted();
    }

    // ---------------------------------------------------------- активируемые чтения

    /** null, если миграция не завершена (COMMITTED) или данных нет. */
    public JSONObject readTitles() { return readActive(KEY_TITLES); }

    public JSONObject readProgress() { return readActive(KEY_PROGRESS); }

    public JSONObject readLegacyMap() { return readActive(KEY_LEGACY_MAP); }

    private JSONObject readActive(String key) {
        if (!isActive()) return null;
        String raw = store.getString(key, null);
        if (raw == null || raw.isEmpty()) return null;
        try {
            return new JSONObject(raw);
        } catch (JSONException e) {
            return null; // повреждённые данные не активируются
        }
    }

    // ---------------------------------------------------------- атомарная фиксация

    /**
     * Атомарно записывает ВЕСЬ набор новых ключей И флаг COMMITTED
     * одним Editor.commit(). Либо всё, либо ничего — частичной записи нет.
     */
    public boolean commitMigration(JSONObject titles, JSONObject progress, JSONObject legacyMap) {
        return store.edit()
                .putString(KEY_TITLES, titles.toString())
                .putString(KEY_PROGRESS, progress.toString())
                .putString(KEY_LEGACY_MAP, legacyMap.toString())
                .putString(KEY_MIGRATION_STATE, STATE_COMMITTED)
                .commit();
    }

    /** Сырые значения новых ключей (для диагностики/тестов, без guard активации). */
    public String rawNewKey(String key) {
        return store.getString(key, null);
    }

    // ---------------------------------------------------------- episode states (I.6)

    /** Чтение episode states из progress_v1 (только при активной структуре). */
    public List<EpisodeUserState> readEpisodeStates() throws JSONException {
        JSONObject p = readProgress();
        List<EpisodeUserState> out = new ArrayList<EpisodeUserState>();
        if (p == null) return out;
        JSONArray arr = p.optJSONArray("episodeStates");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                out.add(UserStateCodec.decodeEpisodeUserState(arr.getJSONObject(i)));
            }
        }
        return out;
    }

    /**
     * Атомарная запись progress_v1 (только при активной структуре).
     * Записывается ОДИН ключ — titleStates внутри JSON должны быть консистентны,
     * поэтому вызывающий должен читать-mutate-записывать весь progress объект.
     */
    public boolean commitProgress(JSONObject progressJson) {
        if (!isActive() || progressJson == null) return false;
        return store.edit()
                .putString(KEY_PROGRESS, progressJson.toString())
                .commit();
    }
}
