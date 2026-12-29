package com.myanimeworld.app.models;

/**
 * Пользовательское состояние на уровне серии (ОБЩЕЕ состояние, уровень 1),
 * НО прогресс остаётся привязанным к источнику (дизайн 1.3/1.5):
 * sourceEntryId + sid — per-source прогресс не теряется при объединении тайтлов,
 * каноническая позиция не вычисляется.
 */
public class EpisodeUserState {
    public String episodeId = "";        // canonical EpisodeId (только после подтверждённой link)
    public String sourceEntryId = "";    // запись источника, к которой привязан прогресс
    public String sid = "";              // opaque legacy sid источника (never parse across sources)
    public boolean watched = false;
    public long positionMs = 0;
    public long durationMs = 0;
    public long updatedTs = 0;

    public EpisodeUserState() {}

    public EpisodeUserState(String episodeId) { this.episodeId = episodeId; }

    public EpisodeUserState(String episodeId, String sourceEntryId, String sid) {
        this.episodeId = episodeId;
        this.sourceEntryId = sourceEntryId == null ? "" : sourceEntryId;
        this.sid = sid == null ? "" : sid;
    }

    /** Можно ли сливать: только один и тот же source binding (episodeId+sourceEntryId+sid). */
    public boolean sameSourceBinding(EpisodeUserState o) {
        if (o == null) return false;
        return episodeId.equals(o.episodeId)
                && sourceEntryId.equals(o.sourceEntryId)
                && sid.equals(o.sid);
    }

    /**
     * Слияние states с ОДИНАКОВЫМ source binding (per-source прогресс одного
     * источника): watched = ИЛИ; pos/dur — от более свежей записи (при равенстве ts — максимум).
     * Для РАЗНЫХ источников слияние запрещено — прогресс остаётся per-source.
     */
    public static EpisodeUserState mergeDeterministic(EpisodeUserState a, EpisodeUserState b) {
        if (a == null) return b == null ? new EpisodeUserState() : copyOf(b);
        if (b == null) return copyOf(a);
        if (!a.sameSourceBinding(b)) {
            throw new IllegalArgumentException(
                    "cannot merge progress of different sources: "
                            + a.sourceEntryId + "/" + a.sid + " vs " + b.sourceEntryId + "/" + b.sid);
        }
        EpisodeUserState out = new EpisodeUserState(a.episodeId, a.sourceEntryId, a.sid);
        out.watched = a.watched || b.watched;
        if (a.updatedTs >= b.updatedTs) {
            out.positionMs = a.positionMs;
            out.durationMs = a.durationMs;
            if (a.updatedTs == b.updatedTs) {
                out.positionMs = Math.max(a.positionMs, b.positionMs);
                out.durationMs = Math.max(a.durationMs, b.durationMs);
            }
        } else {
            out.positionMs = b.positionMs;
            out.durationMs = b.durationMs;
        }
        out.updatedTs = Math.max(a.updatedTs, b.updatedTs);
        return out;
    }

    public static EpisodeUserState copyOf(EpisodeUserState o) {
        if (o == null) return new EpisodeUserState();
        EpisodeUserState c = new EpisodeUserState(o.episodeId, o.sourceEntryId, o.sid);
        c.watched = o.watched;
        c.positionMs = o.positionMs;
        c.durationMs = o.durationMs;
        c.updatedTs = o.updatedTs;
        return c;
    }
}
