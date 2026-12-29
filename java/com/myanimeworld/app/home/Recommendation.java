package com.myanimeworld.app.home;

import com.myanimeworld.app.Models;

import java.util.ArrayList;
import java.util.List;

/** One explainable recommendation or explicitly marked neutral popular item. */
public final class Recommendation {
    public static final String GENRE_MATCH = "GENRE_MATCH";
    public static final String NEUTRAL_POPULAR = "NEUTRAL_POPULAR";

    public final Models.Anime anime;
    public final double score;
    public final String reason;
    public final String reasonCode;
    public final boolean neutral;
    public final List<String> matchedGenres;

    public Recommendation(Models.Anime anime, double score, String reason, String reasonCode,
                          boolean neutral, List<String> matchedGenres) {
        this.anime = anime;
        this.score = score;
        this.reason = reason == null ? "" : reason;
        this.reasonCode = reasonCode == null ? "" : reasonCode;
        this.neutral = neutral;
        this.matchedGenres = matchedGenres == null
                ? new ArrayList<String>() : new ArrayList<String>(matchedGenres);
    }

    public String title() {
        return anime == null || anime.title == null ? "" : anime.title;
    }

    public String url() {
        return anime == null || anime.url == null ? "" : anime.url;
    }
}
