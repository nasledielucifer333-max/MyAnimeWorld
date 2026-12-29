package com.myanimeworld.app.matching;

import java.util.ArrayList;
import java.util.List;

/**
 * Расчёт score с объяснением (дизайн Stage I, раздел 2.4).
 * Веса: exact title +0.25, fuzzy title +0.10 (только если exact нет),
 * altNames +0.20, year +0.10, kind +0.05, season +0.15, poster +0.20,
 * episodeSignature +0.20, chronology +0.05. Cap = 1.0.
 * Названия alone дают максимум 0.45 — ниже порога PROBABLE (0.55):
 * название никогда не приводит к автоматическому слиянию.
 */
public final class MatchScore {
    public double value = 0;
    public final List<String> matched = new ArrayList<String>();   // сработавшие признаки
    public final List<String> missing = new ArrayList<String>();   // отсутствующие признаки
    public final List<String> notes = new ArrayList<String>();     // наблюдения без веса
    public boolean exactTitle = false;   // exact normalized title/alias evidence
    public boolean fuzzyTitle = false;   // fuzzy title (только если exact нет)
    public boolean strongEvidence = false; // exact posterKey или exact episodeSignature

    private MatchScore() {}

    public static MatchScore compute(MatchProfile a, MatchProfile b) {
        MatchScore s = new MatchScore();
        double score = 0;

        // --- title (exact primary/alias)
        if (aliasesIntersect(a, b)) {
            score += 0.25;
            s.exactTitle = true;
            s.matched.add("exact normalized title/alias +0.25");
        } else if (fuzzyTitle(a, b)) {
            score += 0.10;
            s.fuzzyTitle = true;
            s.matched.add("fuzzy title (Levenshtein) +0.10");
        } else {
            s.missing.add("title: no exact/fuzzy match");
        }

        // --- altNames exact intersection
        if (altNamesIntersect(a, b)) {
            score += 0.20;
            s.matched.add("exact altNames intersection +0.20");
        } else {
            s.missing.add("altNames: no exact intersection");
        }

        // --- year (unknown не даёт evidence и не является противоречием)
        if (a.year != null && b.year != null) {
            if (a.year.equals(b.year)) {
                score += 0.10;
                s.matched.add("same known year +0.10");
            } else {
                s.notes.add("years differ: " + a.year + " vs " + b.year);
            }
        } else {
            s.missing.add("year: unknown on one side (not a contradiction)");
        }

        // --- kind
        if (MatchProfile.knownKind(a) && MatchProfile.knownKind(b)) {
            if (a.kind.equals(b.kind)) {
                score += 0.05;
                s.matched.add("same known kind +0.05");
            } else {
                s.notes.add("kind differs: " + a.kind + " vs " + b.kind + " (hard gate)");
            }
        } else {
            s.missing.add("kind: unknown on one side");
        }

        // --- season
        if (MatchProfile.knownSeason(a) && MatchProfile.knownSeason(b)) {
            if (seasonEqual(a, b)) {
                score += 0.15;
                s.matched.add("same known season +0.15");
            } else {
                s.notes.add("season differs (hard gate)");
            }
        } else {
            s.missing.add("season: unknown on one side");
        }

        // --- poster (сильное независимое подтверждение)
        if (a.posterKey != null && !a.posterKey.isEmpty()
                && b.posterKey != null && !b.posterKey.isEmpty()) {
            if (a.posterKey.equals(b.posterKey)) {
                score += 0.20;
                s.strongEvidence = true;
                s.matched.add("exact posterKey +0.20 (strong evidence)");
            } else {
                s.notes.add("posters differ (not a contradiction by itself)");
            }
        } else {
            s.missing.add("poster: unknown on one side");
        }

        // --- episodeSignature (сильное независимое подтверждение)
        if (a.episodeSignature != null && !a.episodeSignature.isEmpty()
                && b.episodeSignature != null && !b.episodeSignature.isEmpty()) {
            if (a.episodeSignature.equals(b.episodeSignature)) {
                score += 0.20;
                s.strongEvidence = true;
                s.matched.add("exact episodeSignature +0.20 (strong evidence)");
            } else {
                s.notes.add("episode signatures differ (series grow — not a hard gate)");
            }
        } else {
            s.missing.add("episodeSignature: unknown on one side");
        }

        // --- chronology / seasonCards (слабый сигнал)
        if (!a.relatedSeasonKeys.isEmpty() && !b.relatedSeasonKeys.isEmpty()) {
            for (String k : a.relatedSeasonKeys) {
                if (b.relatedSeasonKeys.contains(k)) {
                    score += 0.05;
                    s.matched.add("chronology/seasonCards relation +0.05");
                    break;
                }
            }
        }

        // cap = 1.0; округление до 2 знаков — веса дизайна заданы с точностью 0.05,
        // чтобы пороговые сравнения (0.55/0.75) были детерминированными
        s.value = Math.min(1.0, Math.round(score * 100.0) / 100.0);
        return s;
    }

    private static boolean aliasesIntersect(MatchProfile a, MatchProfile b) {
        if (a.primaryAlias != null && a.primaryAlias.equals(b.primaryAlias)
                && !a.primaryAlias.isEmpty()) return true;
        for (String alias : a.normalizedAliases) {
            if (b.normalizedAliases.contains(alias)) return true;
        }
        return false;
    }

    private static boolean altNamesIntersect(MatchProfile a, MatchProfile b) {
        for (String x : a.altNames) {
            String nx = MatchProfile.normalize(x);
            if (nx.isEmpty()) continue;
            for (String y : b.altNames) {
                if (nx.equals(MatchProfile.normalize(y))) return true;
            }
        }
        return false;
    }

    private static boolean fuzzyTitle(MatchProfile a, MatchProfile b) {
        if (a.primaryAlias == null || b.primaryAlias == null
                || a.primaryAlias.isEmpty() || b.primaryAlias.isEmpty()) return false;
        return MatchProfile.levenshteinRatio(a.primaryAlias, b.primaryAlias) >= 0.8;
    }

    private static boolean seasonEqual(MatchProfile a, MatchProfile b) {
        if (a.seasonNumber != null && b.seasonNumber != null) {
            return a.seasonNumber.equals(b.seasonNumber);
        }
        return a.seasonKey != null && a.seasonKey.equals(b.seasonKey);
    }
}
