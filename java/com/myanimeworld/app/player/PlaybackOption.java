package com.myanimeworld.app.player;

/**
 * Одна кэшированная возможность воспроизведения canonical episode на источнике.
 * available=false не означает отсутствие источника: reason объясняет точную причину.
 */
public final class PlaybackOption {
    public String source = "";
    public String sourceEntryId = "";
    public String sid = "";
    /** Confirmed persisted binding; unlike sid it survives snapshot sid changes. */
    public String confirmedSid = "";
    public String label = "";
    public String playerUrl = "";
    public String playerKey = "";
    public boolean available = false;
    public String reason = "";

    /** 0-based индекс эпизода в SourceTitleSnapshot.episodes; -1 если неизвестен. */
    public int sourceIndex = -1;
    /** true, если конкретный source episode найден в кэшированных данных. */
    public boolean episodeFound = false;

    public PlaybackOption() {}

    public PlaybackOption(String source, String sourceEntryId, String sid, String label,
                          String playerUrl, String playerKey, boolean available, String reason) {
        this.source = source == null ? "" : source;
        this.sourceEntryId = sourceEntryId == null ? "" : sourceEntryId;
        this.sid = sid == null ? "" : sid;
        this.label = label == null ? "" : label;
        this.playerUrl = playerUrl == null ? "" : playerUrl;
        this.playerKey = playerKey == null ? "" : playerKey;
        this.available = available;
        this.reason = reason == null ? "" : reason;
    }
}
