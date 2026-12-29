package com.myanimeworld.app.home;

import com.myanimeworld.app.Models;
import com.myanimeworld.app.player.PlaybackOption;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Immutable-by-convention DTO for the personal home sections (Stage IV.1). */
public final class HomeContent {
    public final List<Item> continueWatching = new ArrayList<Item>();
    public final List<Item> newEpisodes = new ArrayList<Item>();
    public final Map<String, Integer> librarySummary = new LinkedHashMap<String, Integer>();
    public final List<Item> recentWatched = new ArrayList<Item>();
    public int libraryTotal = 0;
    public final List<String> warnings = new ArrayList<String>();

    public HomeContent() {
        for (String status : Models.WatchStatus.values()) librarySummary.put(status, 0);
    }

    public int statusCount(String status) {
        Integer value = librarySummary.get(status == null ? Models.WatchStatus.NONE : status);
        return value == null ? 0 : value.intValue();
    }

    /** One title/episode row; position and duration remain source-specific. */
    public static final class Item {
        public String titleId = "";
        public String title = "";
        public String url = "";
        public String poster = "";
        public String source = "";
        public String sid = "";
        public String watchStatus = "";
        public String seasonId = "";
        public String episodeId = "";
        public String episodeLabel = "";
        public int episodeNumber = 0;
        public long positionMs = 0;
        public long durationMs = 0;
        public long timestampMs = 0;
        public boolean watched = false;
        public boolean progressKnown = false;
        public boolean conflict = false;
        public final List<String> conflictFields = new ArrayList<String>();
        /** Resolver output, including unavailable options and their reasons. */
        public final List<PlaybackOption> playbackOptions = new ArrayList<PlaybackOption>();

        public int availablePlaybackCount() {
            int count = 0;
            for (PlaybackOption option : playbackOptions) {
                if (option != null && option.available) count++;
            }
            return count;
        }
    }
}
