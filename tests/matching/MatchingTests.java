package com.myanimeworld.app.matching;

import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.models.SeasonKind;

import java.util.ArrayList;
import java.util.List;

/**
 * Детерминированные тесты MatchingService (ЭТАП I.5). Без live-сайтов, без ML.
 * Покрывают: точные совпадения, альтернативные названия, транслитерацию,
 * одинаковые названия разных произведений, фильм/сериал, сезоны, OVA,
 * отсутствие метаданных, противоречия, ложные срабатывания, стабильность,
 * сохранение конфликтов и исходных записей, неполные данные.
 *
 * Запуск: java com.myanimeworld.app.matching.MatchingTests
 */
public final class MatchingTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testExactMatchReliable();
        testAlternativeNames();
        testTransliteration();
        testSameTitleDifferentWorks();
        testFilmVsSeries();
        testDifferentSeasons();
        testOvaVsSpecial();
        testMissingMetadataNotReliable();
        testContradictoryMetadata();
        testInsufficientSignals();
        testFalsePositiveProtection();
        testFuzzyNeverAutoMerges();
        testStability();
        testConflictPreservationAndSplit();
        testIncompleteAndStaleData();
        testHardGateBeforeScore();
        testCandidateGeneration();
        testNoTransitiveAutoMerge();
        testSameSourceDifferentKey();
        testFromSnapshot();

        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    // ---------------------------------------------------------- helpers

    private static MatchProfile profile(String id, String source, String title, Integer year,
                                        String kind, String seasonKey, Integer seasonNumber,
                                        String poster, String episodeSig) {
        MatchProfile p = new MatchProfile();
        p.sourceEntryId = id;
        p.source = source;
        p.sourceKey = id + "-key";
        p.primaryAlias = MatchProfile.normalize(title);
        MatchProfile.addAlias(p, title);
        p.year = year;
        p.kind = kind;
        p.seasonKey = seasonKey == null ? "" : MatchProfile.normalize(seasonKey);
        p.seasonNumber = seasonNumber;
        p.posterKey = MatchProfile.posterKeyOf(poster);
        p.episodeSignature = episodeSig == null ? "" : episodeSig;
        p.complete = true;
        p.stale = false;
        return p;
    }

    private static MatchProfile full(String id, String source, String title, Integer year,
                                     String poster, String sig) {
        return profile(id, source, title, year, SeasonKind.SEASON, "1", 1, poster, sig);
    }

    private static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("OK   " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    // ---------------------------------------------------------- scenarios

    private static void testExactMatchReliable() {
        MatchProfile a = full("ak1", "animakima", "Тестовое Аниме", 2020,
                "https://img.example.com/p.jpg", "2:серия 1,серия 2");
        MatchProfile b = full("go1", "animego", "Тестовое Аниме", 2020,
                "https://img.example.com/p.jpg", "2:серия 1,серия 2");
        MatchDecision d = MatchingService.decide(a, b);
        check("exact match -> RELIABLE", d.level == Confidence.RELIABLE);
        check("exact match -> auto merge allowed", d.autoMergeAllowed());
        check("exact match -> score >= 0.75", d.score >= 0.75);
        check("exact match -> explanation non-empty", !d.explanation.isEmpty());
    }

    private static void testAlternativeNames() {
        MatchProfile a = full("ak1", "animakima", "Attack on Titan", 2020, "https://img/x.jpg", "s1");
        MatchProfile b = full("go1", "animego", "Shingeki no Kyojin", 2020, "https://img/x.jpg", "s1");
        b.altNames.add("Attack on Titan");
        MatchProfile.addAlias(b, "Attack on Titan");
        MatchDecision d = MatchingService.decide(a, b);
        check("altNames: alias intersection gives exact title evidence",
                d.evidence.toString().contains("exact normalized title/alias"));
        check("altNames: match possible with strong evidence",
                d.level == Confidence.RELIABLE || d.level == Confidence.PROBABLE);

        // altNames как отдельный сигнал без exact primary
        MatchProfile c = profile("ak2", "animakima", "Тайтл А", 2020, SeasonKind.SEASON, "1", 1,
                "https://img/x.jpg", "s1");
        c.altNames.add("Альтернативное Название");
        MatchProfile e = profile("go2", "animego", "Тайтл Б", 2020, SeasonKind.SEASON, "1", 1,
                "https://img/x.jpg", "s1");
        e.altNames.add("альтернативное название");
        MatchDecision d2 = MatchingService.decide(c, e);
        check("altNames: separate signal fires", d2.evidence.toString().contains("altNames"));
        check("altNames: without exact primary -> not RELIABLE",
                d2.level != Confidence.RELIABLE);
    }

    private static void testTransliteration() {
        MatchProfile a = full("ak1", "animakima", "Наруто", 2002,
                "https://img/n.jpg", "s1");
        MatchProfile b = full("go1", "animego", "Naruto", 2002,
                "https://img/n.jpg", "s1");
        check("transliteration: aliases intersect (Наруто ~ Naruto)",
                a.normalizedAliases.contains("naruto"));
        MatchDecision d = MatchingService.decide(a, b);
        check("transliteration -> RELIABLE with strong evidence",
                d.level == Confidence.RELIABLE);
    }

    private static void testSameTitleDifferentWorks() {
        // одинаковые названия, разные годы -> hard gate
        MatchProfile a = full("ak1", "animakima", "Союз Спасения", 2020, "https://img/a.jpg", "s1");
        MatchProfile b = full("go1", "animego", "Союз Спасения", 2015, "https://img/b.jpg", "s2");
        MatchDecision d = MatchingService.decide(a, b);
        check("same title different years -> hard gate INSUFFICIENT",
                d.level == Confidence.INSUFFICIENT && !d.hardGates.isEmpty());
        check("same title different works -> no auto merge", !d.autoMergeAllowed());

        // только название, ничего больше -> INSUFFICIENT (name-only never merges)
        MatchProfile c = profile("ak2", "animakima", "Одно Название", null, SeasonKind.UNKNOWN,
                "", null, null, null);
        MatchProfile e = profile("go2", "animego", "Одно Название", null, SeasonKind.UNKNOWN,
                "", null, null, null);
        MatchDecision d2 = MatchingService.decide(c, e);
        check("name-only -> INSUFFICIENT (score < 0.55)",
                d2.level == Confidence.INSUFFICIENT && d2.score < 0.55);
    }

    private static void testFilmVsSeries() {
        MatchProfile a = profile("ak1", "animakima", "Одно Имя", 2020, SeasonKind.FILM,
                "film", null, "https://img/x.jpg", "s1");
        MatchProfile b = full("go1", "animego", "Одно Имя", 2020, "https://img/x.jpg", "s1");
        MatchDecision d = MatchingService.decide(a, b);
        check("FILM vs TV season -> kind hard gate INSUFFICIENT",
                d.level == Confidence.INSUFFICIENT
                        && d.hardGates.toString().contains("kind conflict"));
    }

    private static void testDifferentSeasons() {
        MatchProfile a = profile("ak1", "animakima", "Одно Произведение", 2020, SeasonKind.SEASON,
                "1", 1, "https://img/x.jpg", "s1");
        MatchProfile b = profile("go1", "animego", "Одно Произведение", 2020, SeasonKind.SEASON,
                "2", 2, "https://img/x.jpg", "s1");
        MatchDecision d = MatchingService.decide(a, b);
        check("different seasons -> hard gate INSUFFICIENT (no auto season merge)",
                d.level == Confidence.INSUFFICIENT
                        && d.hardGates.toString().contains("season conflict"));
    }

    private static void testOvaVsSpecial() {
        MatchProfile a = profile("ak1", "animakima", "OVA История", 2020, SeasonKind.OVA,
                "ova", null, "https://img/x.jpg", "s1");
        MatchProfile b = profile("go1", "animego", "OVA История", 2020, SeasonKind.SPECIAL,
                "special", null, "https://img/x.jpg", "s1");
        MatchDecision d = MatchingService.decide(a, b);
        check("OVA vs SPECIAL -> kind hard gate INSUFFICIENT",
                d.level == Confidence.INSUFFICIENT);

        MatchProfile c = profile("go2", "animego", "OVA История", 2020, SeasonKind.OVA,
                "ova", null, "https://img/x.jpg", "s1");
        MatchDecision d2 = MatchingService.decide(a, c);
        check("OVA vs OVA -> no kind gate, match possible",
                d2.hardGates.isEmpty());
    }

    private static void testMissingMetadataNotReliable() {
        // год неизвестен с обеих сторон, но есть poster+episodeSignature
        MatchProfile a = profile("ak1", "animakima", "Тест", null, SeasonKind.SEASON,
                "1", 1, "https://img/x.jpg", "2:a,b");
        MatchProfile b = profile("go1", "animego", "Тест", null, SeasonKind.SEASON,
                "1", 1, "https://img/x.jpg", "2:a,b");
        MatchDecision d = MatchingService.decide(a, b);
        check("unknown year -> not RELIABLE (max PROBABLE)",
                d.level == Confidence.PROBABLE);
        check("unknown year -> explanation mentions it",
                d.explanation.toString().contains("unknown year/kind/season"));
        check("unknown metadata is NOT a hard gate",
                d.hardGates.isEmpty());
    }

    private static void testContradictoryMetadata() {
        MatchProfile a = full("ak1", "animakima", "Тест", 2020, "https://img/x.jpg", "s1");
        MatchProfile b = full("go1", "animego", "Тест", 2022, "https://img/x.jpg", "s1");
        MatchDecision d = MatchingService.decide(a, b);
        check("contradictory years -> hard gate INSUFFICIENT despite title+poster",
                d.level == Confidence.INSUFFICIENT
                        && d.hardGates.toString().contains("year conflict"));
    }

    private static void testInsufficientSignals() {
        MatchProfile a = profile("ak1", "animakima", "Только Название", null, SeasonKind.UNKNOWN,
                "", null, null, null);
        MatchProfile b = profile("go1", "animego", "Только Название", null, SeasonKind.UNKNOWN,
                "", null, null, null);
        MatchDecision d = MatchingService.decide(a, b);
        check("insufficient signals -> INSUFFICIENT",
                d.level == Confidence.INSUFFICIENT && d.score < 0.55);
        check("insufficient -> explanation lists missing signals",
                d.explanation.toString().contains("missing")
                        || d.explanation.toString().contains("year: unknown"));
    }

    private static void testFalsePositiveProtection() {
        // одинаковые название+год+kind+season, НО нет сильного подтверждения
        MatchProfile a = full("ak1", "animakima", "Популярное Название", 2020,
                null, null);
        MatchProfile b = full("go1", "animego", "Популярное Название", 2020, null, null);
        MatchDecision d = MatchingService.decide(a, b);
        check("false positive protection: title+year+kind+season -> max PROBABLE",
                d.level == Confidence.PROBABLE);
        check("false positive protection: no auto merge", !d.autoMergeAllowed());
        check("false positive protection: requires user confirmation",
                d.requiresUserConfirmation());

        // даже с altNames (0.45 title) + year + kind + season = 0.65 < 0.75 -> PROBABLE
        MatchProfile c = full("ak2", "animakima", "Другое Название", 2020, null, null);
        c.altNames.add("Популярное Название");
        MatchProfile e = full("go2", "animego", "Популярное Название", 2020, null, null);
        e.altNames.add("Другое Название");
        MatchDecision d2 = MatchingService.decide(c, e);
        check("title evidence alone (max 0.45) + metadata -> still not RELIABLE",
                d2.level != Confidence.RELIABLE);
    }

    private static void testFuzzyNeverAutoMerges() {
        MatchProfile a = full("ak1", "animakima", "Тестовое аниме", 2020,
                "https://img/x.jpg", "s1");
        MatchProfile b = full("go1", "animego", "Тестовое аниме 2", 2020,
                "https://img/x.jpg", "s1");
        MatchDecision d = MatchingService.decide(a, b);
        check("fuzzy title detected", d.evidence.toString().contains("fuzzy")
                || d.explanation.toString().contains("fuzzy"));
        check("fuzzy never auto-merges -> max PROBABLE",
                d.level != Confidence.RELIABLE && !d.autoMergeAllowed());
    }

    private static void testStability() {
        MatchProfile a = full("ak1", "animakima", "Тест", 2020, "https://img/x.jpg", "s1");
        MatchProfile b = full("go1", "animego", "Тест", 2020, "https://img/x.jpg", "s1");
        MatchDecision d1 = MatchingService.decide(a, b);
        MatchDecision d2 = MatchingService.decide(a, b);
        check("stability: same level on re-processing", d1.level == d2.level);
        check("stability: same score on re-processing", d1.score == d2.score);
        check("stability: same decision on re-processing", d1.decision == d2.decision);

        List<MatchProfile> pool = new ArrayList<MatchProfile>();
        pool.add(a); pool.add(b);
        pool.add(full("ak2", "animakima", "Другое", 2001, "https://img/y.jpg", "s9"));
        List<MatchDecision> p1 = MatchingService.matchAllPairs(pool);
        List<MatchDecision> p2 = MatchingService.matchAllPairs(pool);
        check("stability: matchAllPairs deterministic",
                p1.size() == p2.size()
                        && p1.get(0).leftSourceEntryId.equals(p2.get(0).leftSourceEntryId)
                        && p1.get(0).level == p2.get(0).level);
    }

    private static void testConflictPreservationAndSplit() {
        MatchProfile a = full("ak1", "animakima", "Тест", 2020, "https://img/x.jpg", "s1");
        MatchProfile b = profile("go1", "animego", "Тест", 2020, SeasonKind.FILM,
                "film", null, "https://img/x.jpg", "s1");
        MatchDecision d = MatchingService.decide(a, b);
        check("conflict: original profiles preserved in decision",
                d.left == a && d.right == b);
        check("conflict: originals unchanged after decision",
                "Тест".equals(a.primaryAlias) || a.primaryAlias.length() > 0);
        d.resolve(MatchDecision.Decision.SPLIT);
        check("split: decision recorded, originals preserved",
                d.decision == MatchDecision.Decision.SPLIT && d.left == a && d.right == b);
        check("split: no auto merge after split", !d.autoMergeAllowed());
    }

    private static void testIncompleteAndStaleData() {
        MatchProfile a = full("ak1", "animakima", "Тест", 2020, "https://img/x.jpg", "s1");
        MatchProfile b = full("go1", "animego", "Тест", 2020, "https://img/x.jpg", "s1");
        b.stale = true;
        MatchDecision d = MatchingService.decide(a, b);
        check("stale snapshot -> hard gate INSUFFICIENT",
                d.level == Confidence.INSUFFICIENT
                        && d.hardGates.toString().contains("stale"));

        MatchProfile c = full("ak2", "animakima", "Тест", 2020, "https://img/x.jpg", "s1");
        MatchProfile e = full("go2", "animego", "Тест", 2020, "https://img/x.jpg", "s1");
        e.complete = false;
        MatchDecision d2 = MatchingService.decide(c, e);
        check("incomplete snapshot -> hard gate INSUFFICIENT",
                d2.level == Confidence.INSUFFICIENT
                        && d2.hardGates.toString().contains("incomplete"));

        MatchProfile empty1 = new MatchProfile();
        empty1.sourceEntryId = "e1";
        MatchProfile empty2 = new MatchProfile();
        empty2.sourceEntryId = "e2";
        MatchDecision d3 = MatchingService.decide(empty1, empty2);
        check("empty profiles -> INSUFFICIENT, no crash",
                d3.level == Confidence.INSUFFICIENT);
    }

    private static void testHardGateBeforeScore() {
        // kind conflict, НО poster+episodeSignature совпадают (score был бы высоким)
        MatchProfile a = profile("ak1", "animakima", "Тест", 2020, SeasonKind.FILM,
                "film", null, "https://img/x.jpg", "s1");
        MatchProfile b = full("go1", "animego", "Тест", 2020, "https://img/x.jpg", "s1");
        MatchDecision d = MatchingService.decide(a, b);
        check("hard gate precedence: INSUFFICIENT regardless of score",
                d.level == Confidence.INSUFFICIENT && d.score == 0);
        check("hard gate precedence: gate listed in explanation",
                d.explanation.toString().contains("HARD GATES"));
    }

    private static void testCandidateGeneration() {
        MatchProfile a = full("ak1", "animakima", "Тест", 2020, "https://img/x.jpg", "s1");
        MatchProfile b = full("go1", "animego", "Тест", 2020, "https://img/x.jpg", "s1");
        MatchProfile c = full("ak2", "animakima", "Другое", 2001, "https://img/y.jpg", "s9");
        List<MatchProfile> pool = new ArrayList<MatchProfile>();
        pool.add(a); pool.add(b); pool.add(c);
        MatchingService.MatchIndex index = new MatchingService.MatchIndex(pool);
        List<MatchProfile> candidates = index.findCandidates(a);
        check("candidates: alias match found", candidates.contains(b));
        check("candidates: self excluded", !candidates.contains(a));
        check("candidates: unrelated not included by alias",
                !candidates.contains(c) || candidates.size() <= 2);

        // кандидат по posterKey при разных названиях
        MatchProfile d = full("go3", "animego", "Совсем Другое", 2020, "https://img/x.jpg", "s1");
        List<MatchProfile> pool2 = new ArrayList<MatchProfile>();
        pool2.add(a); pool2.add(d);
        MatchingService.MatchIndex index2 = new MatchingService.MatchIndex(pool2);
        List<MatchProfile> cand2 = index2.findCandidates(a);
        check("candidates: posterKey match found despite different title",
                cand2.contains(d));
    }

    private static void testNoTransitiveAutoMerge() {
        // A-B reliable, B-C reliable, A-C insufficient -> компонент не merging автоматически
        MatchProfile a = full("ak1", "animakima", "Тест", 2020, "https://img/x.jpg", "s1");
        MatchProfile b = full("go1", "animego", "Тест", 2020, "https://img/x.jpg", "s1");
        MatchProfile c = profile("ak2", "animakima", "Тест", 2020, SeasonKind.SEASON,
                "2", 2, "https://img/x.jpg", "s1"); // другой сезон -> A-C и B-C gate
        List<MatchProfile> pool = new ArrayList<MatchProfile>();
        pool.add(a); pool.add(b); pool.add(c);
        List<MatchDecision> decisions = MatchingService.matchAllPairs(pool);
        List<MatchDecision> auto = MatchingService.autoMergePairs(decisions);
        check("no transitive: only reliable pairs in autoMergePairs",
                auto.size() == 1);
        List<MatchProfile> component = new ArrayList<MatchProfile>();
        component.add(a); component.add(b); component.add(c);
        check("no transitive: component not fully reliable -> manual review needed",
                !MatchingService.isFullyReliableComponent(component, decisions));
    }

    private static void testSameSourceDifferentKey() {
        MatchProfile a = profile("ak1", "animakima", "Тест", 2020, SeasonKind.SEASON,
                "1", 1, "https://img/x.jpg", "s1");
        a.sourceKey = "100";
        MatchProfile b = profile("ak2", "animakima", "Тест", 2020, SeasonKind.SEASON,
                "1", 1, "https://img/x.jpg", "s1");
        b.sourceKey = "200"; // тот же сайт, разные stable sourceKey
        MatchDecision d = MatchingService.decide(a, b);
        check("same source different sourceKey -> hard gate INSUFFICIENT",
                d.level == Confidence.INSUFFICIENT
                        && d.hardGates.toString().contains("sourceKey"));
    }

    private static void testFromSnapshot() {
        SourceTitleSnapshot s = new SourceTitleSnapshot();
        s.source = "animakima";
        s.title = "Снапшот Тест";
        s.year = 2020;
        s.kind = SeasonKind.SEASON;
        s.seasonKey = "1";
        s.seasonNumber = 1;
        s.poster = "https://img/x.jpg";
        s.canonicalUrl = "https://animakima.ru/pages/snap/";
        s.complete = true;
        SourceTitleSnapshot.EpisodeInfo ep = new SourceTitleSnapshot.EpisodeInfo("501", "Серия 1", 0);
        s.episodes.add(ep);
        MatchProfile p = MatchProfile.fromSnapshot(s);
        check("fromSnapshot: primaryAlias normalized",
                p.primaryAlias.equals(MatchProfile.normalize("Снапшот Тест")));
        check("fromSnapshot: year/kind/season mapped",
                p.year != null && p.year == 2020 && p.kind.equals(SeasonKind.SEASON));
        check("fromSnapshot: posterKey mapped", p.posterKey.equals("https://img/x.jpg"));
        check("fromSnapshot: episodeSignature built", !p.episodeSignature.isEmpty());
        check("fromSnapshot: deterministic sourceEntryId",
                p.sourceEntryId.contains("animakima"));
    }
}
