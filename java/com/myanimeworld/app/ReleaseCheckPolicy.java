package com.myanimeworld.app;

import com.myanimeworld.app.adapter.AdapterException;
import com.myanimeworld.app.adapter.SourceAdapter;
import com.myanimeworld.app.adapter.SourceCapabilities;
import com.myanimeworld.app.adapter.SourceRegistry;
import com.myanimeworld.app.adapter.SourceTitleSnapshot;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java policy для ReleaseChecker (ЭТАП I.7).
 * Источник выбирается по capabilities адаптера, а не по URL префиксу.
 * Неподдерживаемый источник возвращает null и явно пропускается.
 */
public final class ReleaseCheckPolicy {
    private ReleaseCheckPolicy() {}

    /** Данные, необходимые ReleaseChecker для сравнения базового снимка. */
    public static final class Snapshot {
        public int available = 0;
        public String latestSid = "";
        public String latestLabel = "";
    }

    /** source из legacy entry; пустое значение интерпретируется через URL (animakima по умолчанию). */
    public static String sourceId(Models.LibraryEntry entry) {
        if (entry == null) return "";
        if (entry.source != null && !entry.source.trim().isEmpty()) return entry.source.trim();
        return Source.idForUrl(entry.url);
    }

    public static SourceAdapter adapter(SourceRegistry registry, Models.LibraryEntry entry) {
        if (registry == null || entry == null) return null;
        return registry.get(sourceId(entry));
    }

    /** true только если адаптер явно declares releaseCheck. */
    public static boolean supports(SourceRegistry registry, Models.LibraryEntry entry) {
        SourceAdapter adapter = adapter(registry, entry);
        if (adapter == null) return false;
        SourceCapabilities capabilities = adapter.capabilities();
        return capabilities != null && capabilities.releaseCheck;
    }

    /** Фильтр preserves order; неподдерживаемые источники не попадают в проверку. */
    public static List<Models.LibraryEntry> filterSupported(SourceRegistry registry,
                                                             List<Models.LibraryEntry> entries) {
        List<Models.LibraryEntry> out = new ArrayList<Models.LibraryEntry>();
        if (entries == null) return out;
        for (Models.LibraryEntry entry : entries) {
            if (supports(registry, entry)) out.add(entry);
        }
        return out;
    }

    /**
     * Загружает snapshot через адаптер. null — capability отсутствует/адаптер не зарегистрирован.
     * Пустой список snapshots трактуется как страница без опубликованных серий.
     */
    public static Snapshot load(SourceRegistry registry, Models.LibraryEntry entry) throws Exception {
        SourceAdapter adapter = adapter(registry, entry);
        if (adapter == null) return null;
        SourceCapabilities capabilities = adapter.capabilities();
        if (capabilities == null || !capabilities.releaseCheck) return null;

        List<SourceTitleSnapshot> snapshots = adapter.loadTitle(entry.url);
        Snapshot out = new Snapshot();
        if (snapshots == null || snapshots.isEmpty()) return out;

        SourceTitleSnapshot selected = null;
        for (SourceTitleSnapshot snapshot : snapshots) {
            if (snapshot == null) continue;
            if (entry.url != null && (entry.url.equals(snapshot.originalUrl)
                    || entry.url.equals(snapshot.canonicalUrl))) {
                selected = snapshot;
                break;
            }
        }
        if (selected == null && snapshots.size() == 1) selected = snapshots.get(0);
        if (selected == null) {
            throw new AdapterException("release check: no snapshot for " + entry.url);
        }
        if (selected.episodes != null) out.available = selected.episodes.size();
        if (out.available > 0) {
            SourceTitleSnapshot.EpisodeInfo latest = selected.episodes.get(out.available - 1);
            if (latest != null) {
                out.latestSid = latest.sid == null ? "" : latest.sid;
                out.latestLabel = latest.label == null ? "" : latest.label;
            }
        }
        return out;
    }
}
