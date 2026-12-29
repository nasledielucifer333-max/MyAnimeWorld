package com.myanimeworld.app.episode;

import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.UserStateCodec;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/**
 * Интеграция episode states с StorageManager (ЭТАП I.6):
 * read-modify-write progress_v1 через активируемый StorageManager.
 * Запись атомарна (один commit ключа progress_v1).
 */
public final class EpisodeProgressStore {
    private final StorageManager sm;

    public EpisodeProgressStore(StorageManager sm) {
        this.sm = sm;
    }

    /** Читает все episode states (пусто, если структура не активна). */
    public List<EpisodeUserState> loadEpisodes() throws Exception {
        return sm.readEpisodeStates();
    }

    /** Атомарно записывает episode states, сохраняя titleStates консистентными. */
    public void saveEpisodes(List<EpisodeUserState> episodes) throws Exception {
        JSONObject p = sm.readProgress();
        if (p == null) throw new Exception("new structure not active (not COMMITTED)");
        JSONArray arr = new JSONArray();
        if (episodes != null) {
            for (EpisodeUserState es : episodes) {
                arr.put(UserStateCodec.encodeEpisodeUserState(es));
            }
        }
        p.put("episodeStates", arr);
        if (!sm.commitProgress(p)) throw new Exception("progress commit failed");
    }
}
