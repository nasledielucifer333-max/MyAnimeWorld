package com.myanimeworld.app.matching;

import com.myanimeworld.app.models.SeasonKind;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Независимый сервис сопоставления тайтлов между источниками (ЭТАП I.5).
 * Приоритет — защита от ложного объединения (дизайн Stage I, разделы 2–3).
 *
 * Правила:
 *  - автоматическое объединение ТОЛЬКО для RELIABLE;
 *  - PROBABLE требует подтверждения пользователя;
 *  - INSUFFICIENT не приводит к объединению;
 *  - hard gates (kind/season/year/source/stale/exclude/conflict) — ДО score;
 *  - название само по себе никогда не достаточно (максимум 0.45 < 0.55);
 *  - fuzzy никогда не auto-merge (максимум PROBABLE);
 *  - неизвестные метаданные ≠ совпадение и ≠ доказанное противоречие;
 *  - sid источника никогда не используется как кросс-источниковый ключ;
 *  - нет транзитивного авто-слияния; ручное разрешение обратимо и сохраняет исходники.
 *
 * Сервис только выносит решения (decisions) — данные не изменяет,
 * сетевых запросов нет, алгоритм детерминированный (без ML).
 */
public final class MatchingService {
    private MatchingService() {}

    // ------------------------------------------------------------------ hard gates

    /** Hard gates выполняются ДО расчёта score (дизайн 2.3, 3.2). */
    static List<String> hardGates(MatchProfile a, MatchProfile b) {
        List<String> gates = new ArrayList<String>();
        // known kind различается: TV vs FILM, TV vs OVA, FILM vs OVA
        if (MatchProfile.knownKind(a) && MatchProfile.knownKind(b) && !a.kind.equals(b.kind)) {
            gates.add("kind conflict: " + a.kind + " vs " + b.kind);
        }
        // оба seasonKey/number известны и различаются
        if (MatchProfile.knownSeason(a) && MatchProfile.knownSeason(b)
                && !seasonEqual(a, b)) {
            gates.add("season conflict: " + a.seasonKey + "/" + a.seasonNumber
                    + " vs " + b.seasonKey + "/" + b.seasonNumber);
        }
        // оба года известны и различаются более чем на 1 год
        if (a.year != null && b.year != null && Math.abs(a.year - b.year) > 1) {
            gates.add("year conflict: " + a.year + " vs " + b.year);
        }
        // один и тот же source с разными stable sourceKey — разные страницы одного сайта
        if (a.source != null && a.source.equals(b.source)
                && a.sourceKey != null && !a.sourceKey.isEmpty()
                && b.sourceKey != null && !b.sourceKey.isEmpty()
                && !a.sourceKey.equals(b.sourceKey)) {
            gates.add("same source with different sourceKey: " + a.sourceKey + " vs " + b.sourceKey);
        }
        // явный user exclude / unresolved conflict
        if (a.userExcluded || b.userExcluded) gates.add("user exclude");
        if (a.hasUnresolvedConflict || b.hasUnresolvedConflict) gates.add("unresolved conflict");
        // stale / incomplete snapshot: automatic matching forbidden
        if (a.stale || b.stale) gates.add("stale snapshot");
        if (!a.complete || !b.complete) gates.add("incomplete snapshot");
        return gates;
    }

    private static boolean seasonEqual(MatchProfile a, MatchProfile b) {
        if (a.seasonNumber != null && b.seasonNumber != null) {
            return a.seasonNumber.equals(b.seasonNumber);
        }
        return a.seasonKey != null && a.seasonKey.equals(b.seasonKey);
    }

    // ------------------------------------------------------------------ decide

    /** Основное решение о паре профилей (детерминированно). */
    public static MatchDecision decide(MatchProfile a, MatchProfile b) {
        MatchDecision d = new MatchDecision(a, b);
        List<String> gates = hardGates(a, b);
        d.hardGates.addAll(gates);

        if (!gates.isEmpty()) {
            d.level = Confidence.INSUFFICIENT;
            d.decision = MatchDecision.Decision.REJECTED;
            d.score = 0;
            d.explanation.add("HARD GATES (merge forbidden): " + gates);
            d.explanation.add("Original records preserved; no merge performed.");
            return d;
        }

        MatchScore s = MatchScore.compute(a, b);
        d.score = s.value;
        d.evidence.addAll(s.matched);

        boolean reliable = s.value >= 0.75 && s.exactTitle && s.strongEvidence
                && metadataKnownForReliable(a) && metadataKnownForReliable(b);
        if (reliable) {
            d.level = Confidence.RELIABLE;
            d.decision = MatchDecision.Decision.AUTO;
        } else if (s.value >= 0.55) {
            d.level = Confidence.PROBABLE;
            d.decision = MatchDecision.Decision.PENDING;
        } else {
            d.level = Confidence.INSUFFICIENT;
            d.decision = MatchDecision.Decision.REJECTED;
        }

        // объяснение: какие признаки сработали, какие отсутствуют, что противоречит
        d.explanation.add("score=" + String.format(java.util.Locale.US, "%.2f", s.value)
                + " -> " + d.level);
        d.explanation.addAll(s.matched);
        d.explanation.addAll(s.missing);
        d.explanation.addAll(s.notes);
        if (s.fuzzyTitle) d.explanation.add("fuzzy title: never auto-merges (max PROBABLE)");
        if (!s.strongEvidence) d.explanation.add("no strong independent evidence (poster/episodeSignature)");
        if (!metadataKnownForReliable(a) || !metadataKnownForReliable(b)) {
            d.explanation.add("unknown year/kind/season prevents RELIABLE auto-merge");
        }
        return d;
    }

    /** Unknown year/kind/season не позволяет reliable auto-merge (дизайн 2.3). */
    private static boolean metadataKnownForReliable(MatchProfile p) {
        if (p.year == null) return false;
        if (!MatchProfile.knownKind(p)) return false;
        if (isSeasonKind(p) && !MatchProfile.knownSeason(p)) return false;
        return true;
    }

    private static boolean isSeasonKind(MatchProfile p) {
        return SeasonKind.SEASON.equals(p.kind);
    }

    // ------------------------------------------------------------------ candidates / index

    /** In-memory индекс для candidate generation (дизайн 2.2). */
    public static final class MatchIndex {
        private final Map<String, Set<String>> byAlias = new LinkedHashMap<String, Set<String>>();
        private final Map<String, Set<String>> byPoster = new LinkedHashMap<String, Set<String>>();
        private final Map<String, Set<String>> bySeasonMeta = new LinkedHashMap<String, Set<String>>();
        private final Map<String, MatchProfile> byId = new LinkedHashMap<String, MatchProfile>();

        public MatchIndex(List<MatchProfile> profiles) {
            for (MatchProfile p : profiles) {
                byId.put(p.sourceEntryId, p);
                for (String alias : p.normalizedAliases) {
                    add(byAlias, alias, p.sourceEntryId);
                }
                if (p.posterKey != null && !p.posterKey.isEmpty()) {
                    add(byPoster, p.posterKey, p.sourceEntryId);
                }
                String meta = seasonMetaKey(p);
                if (meta != null) add(bySeasonMeta, meta, p.sourceEntryId);
            }
        }

        private static void add(Map<String, Set<String>> map, String key, String id) {
            Set<String> set = map.get(key);
            if (set == null) { set = new LinkedHashSet<String>(); map.put(key, set); }
            set.add(id);
        }

        private static String seasonMetaKey(MatchProfile p) {
            if (!MatchProfile.knownKind(p) || p.year == null) return null;
            return p.kind + "|" + p.year + "|" + (p.seasonKey == null ? "" : p.seasonKey);
        }

        /** Кандидаты: exact alias, fuzzy alias (ratio>=0.8), exact posterKey, compatible seasonMeta. */
        public List<MatchProfile> findCandidates(MatchProfile target) {
            Set<String> ids = new LinkedHashSet<String>();
            for (String alias : target.normalizedAliases) {
                Set<String> set = byAlias.get(alias);
                if (set != null) ids.addAll(set);
            }
            // fuzzy alias candidates
            for (Map.Entry<String, Set<String>> e : byAlias.entrySet()) {
                if (MatchProfile.levenshteinRatio(target.primaryAlias, e.getKey()) >= 0.8) {
                    ids.addAll(e.getValue());
                }
            }
            if (target.posterKey != null && !target.posterKey.isEmpty()) {
                Set<String> set = byPoster.get(target.posterKey);
                if (set != null) ids.addAll(set);
            }
            String meta = seasonMetaKey(target);
            if (meta != null) {
                Set<String> set = bySeasonMeta.get(meta);
                if (set != null) ids.addAll(set);
            }
            ids.remove(target.sourceEntryId);
            List<MatchProfile> out = new ArrayList<MatchProfile>();
            for (String id : ids) {
                MatchProfile p = byId.get(id);
                if (p != null) out.add(p);
            }
            return out;
        }
    }

    /** Решения target против пула кандидатов (отсортированы стабильно: score desc, id asc). */
    public static List<MatchDecision> matchAgainst(MatchProfile target, List<MatchProfile> pool) {
        List<MatchDecision> out = new ArrayList<MatchDecision>();
        for (MatchProfile p : pool) {
            if (p.sourceEntryId.equals(target.sourceEntryId)) continue;
            out.add(decide(target, p));
        }
        Collections.sort(out, new Comparator<MatchDecision>() {
            @Override public int compare(MatchDecision x, MatchDecision y) {
                int c = Double.compare(y.score, x.score);
                if (c != 0) return c;
                return x.leftSourceEntryId.compareTo(y.leftSourceEntryId);
            }
        });
        return out;
    }

    /** Решения для всех пар (стабильный результат при повторной обработке). */
    public static List<MatchDecision> matchAllPairs(List<MatchProfile> profiles) {
        List<MatchDecision> out = new ArrayList<MatchDecision>();
        for (int i = 0; i < profiles.size(); i++) {
            for (int j = i + 1; j < profiles.size(); j++) {
                out.add(decide(profiles.get(i), profiles.get(j)));
            }
        }
        Collections.sort(out, new Comparator<MatchDecision>() {
            @Override public int compare(MatchDecision x, MatchDecision y) {
                return (x.leftSourceEntryId + "|" + x.rightSourceEntryId)
                        .compareTo(y.leftSourceEntryId + "|" + y.rightSourceEntryId);
            }
        });
        return out;
    }

    /** Пары, разрешённые к автоматическому объединению (только RELIABLE+AUTO).
     *  Транзитивного закрытия нет: компонент merge возможен только если все
     *  pairwise links reliable (дизайн 2.5) — проверяется отдельно. */
    public static List<MatchDecision> autoMergePairs(List<MatchDecision> decisions) {
        List<MatchDecision> out = new ArrayList<MatchDecision>();
        for (MatchDecision d : decisions) {
            if (d.autoMergeAllowed()) out.add(d);
        }
        return out;
    }

    /** Проверка компонента: все pairwise links должны быть RELIABLE (нет транзитивного слияния). */
    public static boolean isFullyReliableComponent(List<MatchProfile> component,
                                                   List<MatchDecision> decisions) {
        for (int i = 0; i < component.size(); i++) {
            for (int j = i + 1; j < component.size(); j++) {
                MatchDecision d = findDecision(decisions, component.get(i), component.get(j));
                if (d == null || d.level != Confidence.RELIABLE) return false;
            }
        }
        return true;
    }

    private static MatchDecision findDecision(List<MatchDecision> decisions,
                                              MatchProfile a, MatchProfile b) {
        for (MatchDecision d : decisions) {
            boolean fwd = d.leftSourceEntryId.equals(a.sourceEntryId)
                    && d.rightSourceEntryId.equals(b.sourceEntryId);
            boolean rev = d.leftSourceEntryId.equals(b.sourceEntryId)
                    && d.rightSourceEntryId.equals(a.sourceEntryId);
            if (fwd || rev) return d;
        }
        return null;
    }
}
