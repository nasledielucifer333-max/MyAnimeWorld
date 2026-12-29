package com.myanimeworld.app.matching;

import java.util.ArrayList;
import java.util.List;

/** Result of one deterministic episode-pair match (Stage II.1). */
public final class EpisodeMatchResult {
    public enum Decision { AUTO, PENDING, REJECTED, CONFIRMED, ALREADY_MAPPED }

    /** Original inputs are retained for audit and manual resolution. */
    public final EpisodeMatcher.EpisodeSide left;
    public final EpisodeMatcher.EpisodeSide right;
    public Confidence level = Confidence.INSUFFICIENT;
    public double score = 0;
    public Decision decision = Decision.REJECTED;
    public boolean alreadyMapped = false;
    public final List<String> evidence = new ArrayList<String>();
    public final List<String> hardGates = new ArrayList<String>();
    public final List<String> explanation = new ArrayList<String>();

    public EpisodeMatchResult(EpisodeMatcher.EpisodeSide left, EpisodeMatcher.EpisodeSide right) {
        this.left = left;
        this.right = right;
    }

    /** Automatic merge is allowed only for a new RELIABLE/AUTO result without gates. */
    public boolean autoMergeAllowed() {
        return level == Confidence.RELIABLE && decision == Decision.AUTO
                && !alreadyMapped && hardGates.isEmpty();
    }

    /** PROBABLE never merges automatically; it requires explicit user confirmation. */
    public boolean requiresUserConfirmation() {
        return level == Confidence.PROBABLE && decision == Decision.PENDING && hardGates.isEmpty();
    }

    /** Manual decision is reversible and never changes the original inputs. */
    public EpisodeMatchResult resolve(Decision action) {
        if (action == null) return this;
        if (!hardGates.isEmpty() && action != Decision.REJECTED) return this;
        if (level == Confidence.INSUFFICIENT && action != Decision.REJECTED) return this;
        if (action == Decision.AUTO && !autoMergeAllowed()) return this;
        this.decision = action;
        return this;
    }
}
