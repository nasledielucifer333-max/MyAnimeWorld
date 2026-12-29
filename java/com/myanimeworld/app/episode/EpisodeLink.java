package com.myanimeworld.app.episode;

/**
 * Ссылка канонической серии на source-specific серию (ЭТАП I.6).
 * confirmed=true означает подтверждённое каноническое отображение
 * (только такие mappings объединяют watched refs при слиянии тайтлов).
 */
public final class EpisodeLink {
    public String canonicalEpisodeId = "";
    public String sourceEntryId = "";
    public String sid = "";
    public String label = "";
    public boolean confirmed = false;

    public EpisodeLink() {}

    public EpisodeLink(String canonicalEpisodeId, String sourceEntryId, String sid,
                       String label, boolean confirmed) {
        this.canonicalEpisodeId = canonicalEpisodeId;
        this.sourceEntryId = sourceEntryId;
        this.sid = sid;
        this.label = label == null ? "" : label;
        this.confirmed = confirmed;
    }

    public String bindingKey() {
        return sourceEntryId + "|" + sid;
    }
}
