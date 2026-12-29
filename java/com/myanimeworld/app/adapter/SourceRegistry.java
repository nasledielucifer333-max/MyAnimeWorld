package com.myanimeworld.app.adapter;

import com.myanimeworld.app.Source;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Реестр адаптеров по source ID. Адаптеры независимы: ошибка одного
 * источника не затрагивает остальные (каждый вызов — отдельный объект).
 * Регистр не решает об объединении тайтлов (I.5).
 */
public final class SourceRegistry {
    private final Map<String, SourceAdapter> adapters = new LinkedHashMap<String, SourceAdapter>();

    public void register(SourceAdapter adapter) {
        if (adapter == null) return;
        adapters.put(adapter.sourceId(), adapter);
    }

    /** null, если адаптер для sourceId не зарегистрирован. */
    public SourceAdapter get(String sourceId) {
        return adapters.get(sourceId);
    }

    public List<SourceAdapter> all() {
        return new ArrayList<SourceAdapter>(adapters.values());
    }

    /** Реестр с тремя адаптерами (Animakima, AnimeGO, AnimeFox) на общем шлюзе. */
    public static SourceRegistry createDefault(SourceGateway gateway) {
        SourceRegistry r = new SourceRegistry();
        r.register(new AnimakimaAdapter(gateway));
        r.register(new AnimeGoAdapter(gateway));
        r.register(new AnimeFoxAdapter(gateway));
        return r;
    }

    public static List<String> knownSourceIds() {
        List<String> ids = new ArrayList<String>();
        ids.add(Source.ANIMAKIMA);
        ids.add(Source.ANIMEGO);
        ids.add(Source.ANIMEFOX);
        return ids;
    }
}
