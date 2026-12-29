package com.myanimeworld.app.models;

/**
 * Ссылка серии из конкретного источника на общую серию.
 * Хранит legacy sid источника БЕЗ изменений (форматы sid несовместимы между
 * источниками: animakima — числовой, animego — числовой, animefox — "afep:...").
 */
public class AnimeEpisodeRef {
    public String sourceEntryId = "";
    public String sourceEpisodeSid = "";   // legacy sid источника, verbatim
    public String label = "";              // метка серии на источнике
    /** false для placeholder refs и любых новых refs до явного confirmMapping. */
    public boolean confirmed = false;
    /** 0-based source episode index; -1 = unknown/not confirmed. */
    public int sourceIndex = -1;

    public AnimeEpisodeRef() {}

    /** New refs are unconfirmed until confirmMapping or an explicit boolean constructor. */
    public AnimeEpisodeRef(String sourceEntryId, String sourceEpisodeSid) {
        this(sourceEntryId, sourceEpisodeSid, false);
    }

    public AnimeEpisodeRef(String sourceEntryId, String sourceEpisodeSid, boolean confirmed) {
        this.sourceEntryId = sourceEntryId;
        this.sourceEpisodeSid = sourceEpisodeSid == null ? "" : sourceEpisodeSid;
        this.confirmed = confirmed;
    }
}
