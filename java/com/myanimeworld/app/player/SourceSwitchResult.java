package com.myanimeworld.app.player;

import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.TitleUserState;

import java.util.ArrayList;
import java.util.List;

/** Result of a deterministic source switch (Stage III.2). */
public final class SourceSwitchResult {
    public boolean success = false;
    public String error = "";
    public String titleId = "";
    public String canonicalEpisodeId = "";
    public String fromSourceEntryId = "";
    public String toSourceEntryId = "";
    public String toSid = "";
    /** Confirmed persisted binding used for canonical/progress lookup. */
    public String toBindingSid = "";
    public String toLabel = "";
    public String playerUrl = "";
    public String playerKey = "";

    public final List<PlaybackOption> options = new ArrayList<PlaybackOption>();
    public PlaybackOption selectedOption;
    public EpisodeUserState fromState;
    public EpisodeUserState toState;
    public final List<EpisodeUserState> sourceStates = new ArrayList<EpisodeUserState>();

    /** True only when the target source already had a valid position of its own. */
    public boolean positionRestored = false;
    public long positionMs = 0;
    public long durationMs = 0;
    public String positionWarning = "";

    public boolean watched = false;
    public boolean watchedConflict = false;

    /** Canonical history projection keys; duplicates are never added. */
    public final List<String> historyEpisodeIds = new ArrayList<String>();
    public final List<String> warnings = new ArrayList<String>();
    public TitleUserState titleUserState;
}
