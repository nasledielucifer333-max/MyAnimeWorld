package com.myanimeworld.app.matching;

import java.util.ArrayList;
import java.util.List;

/**
 * Запись решения о сопоставлении (дизайн Stage I, раздел 2.6).
 * Исходные профили сохраняются в решении — при конфликте исходные записи
 * и все сведения не теряются. Ручное разрешение обратимо (CONFIRMED/REJECTED/SPLIT).
 */
public final class MatchDecision {
    public enum Decision { PENDING, AUTO, CONFIRMED, REJECTED, SPLIT }

    public final String leftSourceEntryId;
    public final String rightSourceEntryId;
    /** Исходные профили (сохраняются для audit/undo). */
    public final MatchProfile left;
    public final MatchProfile right;
    public Confidence level;
    public double score;
    public final List<String> evidence = new ArrayList<String>();
    public final List<String> hardGates = new ArrayList<String>();
    public final List<String> explanation = new ArrayList<String>();
    public Decision decision = Decision.PENDING;

    public MatchDecision(MatchProfile left, MatchProfile right) {
        this.left = left;
        this.right = right;
        this.leftSourceEntryId = left.sourceEntryId;
        this.rightSourceEntryId = right.sourceEntryId;
    }

    /** Автоматическое объединение разрешено только для RELIABLE. */
    public boolean autoMergeAllowed() {
        return level == Confidence.RELIABLE && decision == Decision.AUTO;
    }

    /** Требует подтверждения пользователя. */
    public boolean requiresUserConfirmation() {
        return level == Confidence.PROBABLE && decision == Decision.PENDING;
    }

    /** Ручное разрешение: подтверждение/отклонение/split. Исходные профили сохраняются. */
    public MatchDecision resolve(Decision action) {
        this.decision = action;
        return this;
    }
}
