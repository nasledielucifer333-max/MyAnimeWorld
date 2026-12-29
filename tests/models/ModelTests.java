package com.myanimeworld.app.models;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Unit-тесты моделей и кодеков ЭТАПА I.1 (доработка по аудиту Секретаря).
 * Проверяют дизайн-поведение: conflict=true вместо молчаливого max/newest,
 * per-source прогресс (sourceEntryId+sid), seasonId/sectionKey, SeasonKind.
 * Plain-Java runner (без JUnit).
 * Запуск: java com.myanimeworld.app.models.ModelTests
 */
public final class ModelTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testIdsDeterministic();
        testIdFormats();
        testSourceEntryIdentityBySectionKey();
        testSeasonKind();
        testTitleCodecRoundTrip();
        testSchemaVersionRejected();
        testValidation();
        testMergeNoConflictCases();
        testMergeConflictWatchStatus();
        testMergeConflictRating();
        testMergePreservesOriginalsAndNoCanonicalPosition();
        testResolveConflict();
        testResolveConflictEdgeCases();
        testEpisodeUserStateSourceBinding();
        testUserStateCodecRoundTrip();
        testLegacyRead();
        testLegacyFavoritesAndDownload();

        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    // ---------------------------------------------------------------- IDs

    private static void testIdsDeterministic() {
        String a = ModelIds.legacyTitleId("animakima", "/pages/naruto/");
        String b = ModelIds.legacyTitleId("animakima", "/pages/naruto/");
        check("legacyTitleId deterministik", a.equals(b));
        String c = ModelIds.legacyTitleId("animakima", "/pages/naruto2/");
        check("legacyTitleId different url -> different id", !a.equals(c));
        String d = ModelIds.legacyTitleId("", "/pages/naruto/");
        check("empty source = animakima", d.equals(a));
        String e = ModelIds.legacyTitleId("animego", "https://animego.me/anime/naruto-1/");
        check("different source -> different id", !e.equals(a));
    }

    private static void testIdFormats() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/x/");
        check("title id format valid", ModelIds.isValidTitleId(tid));
        check("title id format invalid", !ModelIds.isValidTitleId("bad"));
        String sid = ModelIds.seasonId(tid, 2);
        check("season id valid", ModelIds.isValidSeasonId(sid, tid));
        String eid = ModelIds.episodeId(sid, 5);
        check("episode id valid", ModelIds.isValidEpisodeId(eid, sid));
        String eid2 = ModelIds.episodeIdBySid(sid, "12345");
        check("episode id by sid valid", ModelIds.isValidEpisodeId(eid2, sid));
        check("episode id by sid deterministic", eid2.equals(ModelIds.episodeIdBySid(sid, "12345")));
        String seid = ModelIds.sourceEntryId(tid, "animego");
        check("sourceEntry id valid", ModelIds.isValidSourceEntryId(seid, tid));
    }

    private static void testSourceEntryIdentityBySectionKey() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/x/");
        String whole = ModelIds.sourceEntryId(tid, "animakima", "");
        String s1 = ModelIds.sourceEntryId(tid, "animakima", "season-1");
        String s2 = ModelIds.sourceEntryId(tid, "animakima", "season-2");
        check("sectionKey различает записи одной страницы", !s1.equals(s2) && !whole.equals(s1));
        check("sourceEntry ids valid with sectionKey",
                ModelIds.isValidSourceEntryId(s1, tid) && ModelIds.isValidSourceEntryId(s2, tid));

        // addOrUpdateSourceEntry: разные sectionKey — разные записи, одинаковые — обновление
        AnimeTitle t = new AnimeTitle(tid, "X");
        AnimeSourceEntry e1 = new AnimeSourceEntry(s1, tid, ModelIds.seasonId(tid, "1"), "animakima", "season-1", "/pages/x/");
        AnimeSourceEntry e2 = new AnimeSourceEntry(s2, tid, ModelIds.seasonId(tid, "2"), "animakima", "season-2", "/pages/x/");
        t.addOrUpdateSourceEntry(e1);
        t.addOrUpdateSourceEntry(e2);
        check("разные sectionKey не сливаются", t.sourceEntries.size() == 2);
        AnimeSourceEntry e1b = new AnimeSourceEntry(s1, tid, ModelIds.seasonId(tid, "1"), "animakima", "season-1", "/pages/x/");
        e1b.episodeSids.add("777");
        t.addOrUpdateSourceEntry(e1b);
        check("тот же (source,sectionKey) обновляется", t.sourceEntries.size() == 2
                && t.findSourceEntry("animakima", "season-1").episodeSids.contains("777"));
    }

    private static void testSeasonKind() {
        check("kind values valid", SeasonKind.isValid(SeasonKind.SEASON)
                && SeasonKind.isValid(SeasonKind.FILM) && SeasonKind.isValid(SeasonKind.OVA)
                && SeasonKind.isValid(SeasonKind.SPECIAL) && SeasonKind.isValid(SeasonKind.UNKNOWN));
        check("kind invalid rejected", !SeasonKind.isValid("tv_show"));
        AnimeSeason s = new AnimeSeason("sid", "tid", SeasonKind.FILM, "film");
        check("season kind film", s.kind.equals(SeasonKind.FILM));
        AnimeSeason s2 = new AnimeSeason("sid2", "tid", "nonsense", "1");
        check("invalid kind -> UNKNOWN", s2.kind.equals(SeasonKind.UNKNOWN));
    }

    // ---------------------------------------------------------------- codecs

    private static AnimeTitle sampleTitle() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/naruto/");
        AnimeTitle t = new AnimeTitle(tid, "Naruto");
        t.year = 2002;
        t.altNames.add("Наруто");

        String seasonId = ModelIds.seasonId(tid, "1");
        AnimeSourceEntry se = new AnimeSourceEntry(
                ModelIds.sourceEntryId(tid, "animakima", ""), tid, seasonId, "animakima", "", "/pages/naruto/");
        se.sourceKey = "100";
        se.externalId = "100";
        se.episodeSids.add("501");
        se.episodeSids.add("502");
        t.sourceEntries.add(se);

        AnimeSeason s = new AnimeSeason(seasonId, tid, SeasonKind.SEASON, "1");
        s.number = 1;
        AnimeEpisode ep = new AnimeEpisode(ModelIds.episodeId(s.id, 1), s.id, 1);
        ep.label = "Серия 1";
        ep.sourceRefs.add(new AnimeEpisodeRef(se.id, "501", true));
        s.episodes.add(ep);
        t.seasons.add(s);

        t.userState.inLibrary = true;
        t.userState.favorite = true;
        t.userState.watchStatus = "watching";
        t.userState.rating = 8;
        t.userState.watchedEpisodeIds.add(ep.id);
        t.userState.updatedTs = 1000;
        t.userState.lastWatchTs = 900;
        return t;
    }

    private static void testTitleCodecRoundTrip() throws Exception {
        AnimeTitle t = sampleTitle();
        JSONObject json = TitleCodec.encode(t);
        check("title codec schema=1", json.optInt("schema", -1) == 1);
        AnimeTitle back = TitleCodec.decode(json);
        check("roundtrip id", back.id.equals(t.id));
        check("roundtrip title", back.canonicalTitle.equals("Naruto"));
        check("roundtrip year", back.year == 2002);
        check("roundtrip season kind", back.seasons.get(0).kind.equals(SeasonKind.SEASON));
        check("roundtrip seasons", back.seasons.size() == 1 && back.seasons.get(0).episodes.size() == 1);
        check("roundtrip episode ref", back.seasons.get(0).episodes.get(0).sourceRefs.get(0).sourceEpisodeSid.equals("501"));
        AnimeSourceEntry se = back.sourceEntries.get(0);
        check("roundtrip sourceEntry seasonId", se.seasonId.equals(ModelIds.seasonId(t.id, "1")));
        check("roundtrip sourceEntry sectionKey", se.sectionKey.isEmpty());
        check("roundtrip sourceEntry sourceKey", se.sourceKey.equals("100"));
        check("roundtrip userState rating", back.userState.rating == 8);
        check("roundtrip userState lastWatchTs", back.userState.lastWatchTs == 900);
        check("roundtrip validation clean", ModelValidator.validateTitle(back).isEmpty());
    }

    private static void testSchemaVersionRejected() throws Exception {
        JSONObject json = TitleCodec.encode(sampleTitle());
        json.put("schema", 999);
        boolean thrown = false;
        try { TitleCodec.decode(json); } catch (JSONException e) { thrown = true; }
        check("unknown schema rejected", thrown);

        JSONObject bad = UserStateCodec.encodeEpisodeUserState(new EpisodeUserState("ep1"));
        bad.put("schema", 0);
        thrown = false;
        try { UserStateCodec.decodeEpisodeUserState(bad); } catch (JSONException e) { thrown = true; }
        check("episode state unknown schema rejected", thrown);
    }

    private static void testValidation() throws Exception {
        AnimeTitle t = sampleTitle();
        t.userState.rating = 11;
        check("rating 11 invalid", !ModelValidator.validateTitle(t).isEmpty());

        t = sampleTitle();
        t.userState.lastPositionMs = -5;
        check("negative position invalid", !ModelValidator.validateTitle(t).isEmpty());

        t = sampleTitle();
        t.id = "bad";
        check("bad title id invalid", !ModelValidator.validateTitle(t).isEmpty());

        t = sampleTitle();
        t.userState.watchStatus = "nonsense";
        boolean thrown = false;
        try {
            UserStateCodec.decodeTitleUserState(
                    UserStateCodec.encodeTitleUserState(t.userState).getJSONObject("state"));
        } catch (JSONException e) { thrown = true; }
        check("invalid watchStatus rejected by codec", thrown);

        // conflict без кандидатов — невалиден (дизайн 1.5: оба значения должны сохраняться)
        t = sampleTitle();
        t.userState.conflict = true;
        t.userState.conflictFields.add("rating");
        check("conflict without candidates invalid", !ModelValidator.validateTitle(t).isEmpty());

        // дубль (source, sectionKey) — невалиден
        t = sampleTitle();
        AnimeSourceEntry dup = new AnimeSourceEntry(
                ModelIds.sourceEntryId(t.id, "animakima", "s2"), t.id, "", "animakima", "s2", "/pages/naruto/");
        t.sourceEntries.get(0).sectionKey = "s2";
        t.sourceEntries.add(dup);
        check("duplicate (source,sectionKey) invalid", !ModelValidator.validateTitle(t).isEmpty());

        check("valid watchStatus accepted", ModelValidator.isValidWatchStatus("watching")
                && ModelValidator.isValidWatchStatus("") && !ModelValidator.isValidWatchStatus("x"));
    }

    // ---------------------------------------------------------------- merge (дизайн 1.5)

    private static TitleUserState state(String tid, String status, int rating, long ts) {
        TitleUserState st = new TitleUserState(tid);
        st.watchStatus = status;
        st.rating = rating;
        st.updatedTs = ts;
        return st;
    }

    private static void testMergeNoConflictCases() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/m/");
        // одинаковые значения -> без конфликта
        TitleUserState.MergeResult r = TitleUserState.mergeDeterministic(
                state(tid, "watching", 8, 100), state(tid, "watching", 8, 200));
        check("same values -> no conflict", !r.conflict && r.merged.watchStatus.equals("watching") && r.merged.rating == 8);
        // одно пустое -> выбирается непустое БЕЗ конфликта
        r = TitleUserState.mergeDeterministic(
                state(tid, "", 0, 100), state(tid, "completed", 7, 50));
        check("one empty -> non-empty chosen, no conflict",
                !r.conflict && r.merged.watchStatus.equals("completed") && r.merged.rating == 7);
        // favorite OR, addedTs min, updatedTs max, lastWatchTs max
        TitleUserState a = state(tid, "watching", 5, 100);
        a.favorite = true; a.addedTs = 30; a.lastWatchTs = 90;
        TitleUserState b = state(tid, "watching", 5, 200);
        b.addedTs = 10; b.lastWatchTs = 150;
        r = TitleUserState.mergeDeterministic(a, b);
        check("merge favorite=OR", r.merged.favorite);
        check("merge addedTs=min(nonzero)", r.merged.addedTs == 10);
        check("merge updatedTs=max", r.merged.updatedTs == 200);
        check("merge lastWatchTs=max", r.merged.lastWatchTs == 150);
        // watched union
        a.watchedEpisodeIds.add("ep2"); b.watchedEpisodeIds.add("ep1");
        r = TitleUserState.mergeDeterministic(a, b);
        check("merge watched=union", r.merged.watchedEpisodeIds.size() == 2);
    }

    private static void testMergeConflictWatchStatus() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/c/");
        // оба непустые и РАЗЛИЧАЮТЬСЯ -> conflict=true, НЕ newest
        TitleUserState a = state(tid, "watching", 5, 300); // новее
        TitleUserState b = state(tid, "completed", 5, 100);
        TitleUserState.MergeResult r = TitleUserState.mergeDeterministic(a, b);
        check("conflicting watchStatus -> conflict=true", r.conflict && r.merged.conflict);
        check("conflict field listed", r.merged.conflictFields.contains("watchStatus"));
        check("НЕ выбран newest молча", r.merged.watchStatus.isEmpty());
        check("оба значения watchStatus сохранены",
                r.merged.watchStatusCandidates.contains("watching")
                        && r.merged.watchStatusCandidates.contains("completed"));
        check("rating без конфликта сохранён", r.merged.rating == 5);
        // детерминизм: порядок аргументов не меняет результат
        TitleUserState.MergeResult r2 = TitleUserState.mergeDeterministic(b, a);
        check("conflict deterministic regardless of arg order",
                r2.conflict && r2.merged.watchStatusCandidates.equals(r.merged.watchStatusCandidates));
    }

    private static void testMergeConflictRating() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/r/");
        TitleUserState a = state(tid, "watching", 9, 100);
        TitleUserState b = state(tid, "watching", 4, 200);
        TitleUserState.MergeResult r = TitleUserState.mergeDeterministic(a, b);
        check("conflicting rating -> conflict=true", r.conflict);
        check("conflict field rating listed", r.merged.conflictFields.contains("rating"));
        check("НЕ выбран max молча", r.merged.rating == 0);
        check("оба rating сохранены",
                r.merged.ratingCandidates.contains(9) && r.merged.ratingCandidates.contains(4));
        // один нулевой -> без конфликта
        r = TitleUserState.mergeDeterministic(state(tid, "watching", 0, 100), state(tid, "watching", 7, 200));
        check("one zero rating -> no conflict, non-zero kept", !r.conflict && r.merged.rating == 7);
    }

    private static void testMergePreservesOriginalsAndNoCanonicalPosition() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/o/");
        TitleUserState a = state(tid, "watching", 5, 100);
        a.lastPositionMs = 1000; a.lastDurationMs = 5000; a.lastEpisodeId = "epA";
        TitleUserState b = state(tid, "completed", 5, 200);
        b.lastPositionMs = 2000;
        TitleUserState.MergeResult r = TitleUserState.mergeDeterministic(a, b);
        check("originals preserved in result",
                r.originalA != null && r.originalB != null
                        && r.originalA.watchStatus.equals("watching")
                        && r.originalB.watchStatus.equals("completed"));
        check("canonical position NOT computed in merge",
                r.merged.lastPositionMs == 0 && r.merged.lastDurationMs == 0 && r.merged.lastEpisodeId.isEmpty());
        boolean thrown = false;
        try { TitleUserState.mergeDeterministic(a, new TitleUserState("t_other")); }
        catch (IllegalArgumentException e) { thrown = true; }
        check("merge different titleId rejected", thrown);
    }

    private static void testResolveConflict() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/res/");
        TitleUserState.MergeResult r = TitleUserState.mergeDeterministic(
                state(tid, "watching", 9, 100), state(tid, "completed", 4, 200));
        check("conflict before resolve", r.merged.conflict);
        boolean thrown = false;
        try { r.merged.resolveConflict("dropped", 9); } // "dropped" не среди кандидатов
        catch (IllegalArgumentException e) { thrown = true; }
        check("resolve with foreign value rejected", thrown);
        r.merged.resolveConflict("completed", 9);
        check("resolve clears conflict", !r.merged.conflict && r.merged.conflictFields.isEmpty());
        check("resolve sets chosen values",
                r.merged.watchStatus.equals("completed") && r.merged.rating == 9);
        check("candidates cleared after resolve",
                r.merged.watchStatusCandidates.isEmpty() && r.merged.ratingCandidates.isEmpty());
    }

    /** Edge case из аудита Секретаря: resolveConflict не должен устанавливать
     *  произвольные значения для полей, которых нет в conflictFields. */
    private static void testResolveConflictEdgeCases() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/edge/");

        // конфликт только по rating -> watchStatus не в conflictFields
        TitleUserState.MergeResult r = TitleUserState.mergeDeterministic(
                state(tid, "watching", 9, 100), state(tid, "watching", 4, 200));
        check("conflict only on rating", r.conflict && r.merged.conflictFields.contains("rating")
                && !r.merged.conflictFields.contains("watchStatus"));
        boolean thrown = false;
        try { r.merged.resolveConflict("completed", 0); } // произвольный watchStatus без конфликта
        catch (IllegalArgumentException e) { thrown = true; }
        check("arbitrary watchStatus without conflict rejected", thrown);
        check("watchStatus unchanged after rejected resolve", r.merged.watchStatus.equals("watching"));

        // конфликт только по watchStatus -> rating не в conflictFields
        r = TitleUserState.mergeDeterministic(
                state(tid, "watching", 5, 100), state(tid, "completed", 5, 200));
        thrown = false;
        try { r.merged.resolveConflict("", 9); } // произвольный rating без конфликта
        catch (IllegalArgumentException e) { thrown = true; }
        check("arbitrary rating without conflict rejected", thrown);
        check("rating unchanged after rejected resolve", r.merged.rating == 5);

        // состояние без конфликта вообще -> любое значение отклоняется
        TitleUserState clean = state(tid, "watching", 5, 100);
        thrown = false;
        try { clean.resolveConflict("completed", 9); }
        catch (IllegalArgumentException e) { thrown = true; }
        check("resolve on clean state rejected", thrown);
        check("clean state untouched", clean.watchStatus.equals("watching") && clean.rating == 5 && !clean.conflict);

        // частичное разрешение: конфликт по обоим полям, сначала только rating
        r = TitleUserState.mergeDeterministic(
                state(tid, "watching", 9, 100), state(tid, "completed", 4, 200));
        r.merged.resolveConflict("", 9); // выбран только rating
        check("partial resolve keeps conflict for watchStatus",
                r.merged.conflict && r.merged.conflictFields.contains("watchStatus")
                        && !r.merged.conflictFields.contains("rating"));
        check("partial resolve applied rating", r.merged.rating == 9);
        r.merged.resolveConflict("completed", 0); // теперь watchStatus
        check("full resolve clears conflict", !r.merged.conflict && r.merged.conflictFields.isEmpty());
        check("full resolve values", r.merged.watchStatus.equals("completed") && r.merged.rating == 9);
    }

    // ---------------------------------------------------------------- EpisodeUserState per-source

    private static void testEpisodeUserStateSourceBinding() {
        String ep = "ep1";
        EpisodeUserState a = new EpisodeUserState(ep, "se:animakima", "501");
        a.watched = false; a.positionMs = 1000; a.updatedTs = 100;
        EpisodeUserState b = new EpisodeUserState(ep, "se:animakima", "501");
        b.watched = true; b.positionMs = 2000; b.updatedTs = 50;
        EpisodeUserState m = EpisodeUserState.mergeDeterministic(a, b);
        check("same binding merge: watched=OR", m.watched);
        check("same binding merge: position from newer ts", m.positionMs == 1000);
        check("binding preserved", m.sourceEntryId.equals("se:animakima") && m.sid.equals("501"));

        // разные источники -> слияние запрещено (per-source прогресс не теряется)
        EpisodeUserState c = new EpisodeUserState(ep, "se:animego", "777");
        boolean thrown = false;
        try { EpisodeUserState.mergeDeterministic(a, c); }
        catch (IllegalArgumentException e) { thrown = true; }
        check("different source binding merge rejected", thrown);
        EpisodeUserState d = new EpisodeUserState(ep, "se:animakima", "502");
        thrown = false;
        try { EpisodeUserState.mergeDeterministic(a, d); }
        catch (IllegalArgumentException e) { thrown = true; }
        check("different sid merge rejected", thrown);
    }

    // ---------------------------------------------------------------- user state codecs

    private static void testUserStateCodecRoundTrip() throws Exception {
        TitleUserState st = new TitleUserState(ModelIds.legacyTitleId("animakima", "/pages/u/"));
        st.inLibrary = true; st.favorite = true; st.watchStatus = "on_hold"; st.rating = 7;
        st.watchedEpisodeIds.add("epB"); st.watchedEpisodeIds.add("epA");
        st.lastWatchTs = 33; st.updatedTs = 42;
        JSONObject json = UserStateCodec.encodeTitleUserState(st);
        check("user state codec schema=1", json.optInt("schema", -1) == 1);
        TitleUserState back = UserStateCodec.decodeTitleUserStateWrapped(json);
        check("user state roundtrip rating", back.rating == 7);
        check("user state roundtrip status", back.watchStatus.equals("on_hold"));
        check("user state roundtrip lastWatchTs", back.lastWatchTs == 33);
        check("user state watched sorted on encode",
                json.getJSONObject("state").getJSONArray("watchedEpisodeIds").optString(0).equals("epA"));

        // conflict state round-trip
        TitleUserState cs = new TitleUserState(st.titleId);
        cs.conflict = true;
        cs.conflictFields.add("rating");
        cs.ratingCandidates.add(4); cs.ratingCandidates.add(9);
        TitleUserState backCs = UserStateCodec.decodeTitleUserStateWrapped(UserStateCodec.encodeTitleUserState(cs));
        check("conflict state roundtrip", backCs.conflict && backCs.ratingCandidates.size() == 2);

        EpisodeUserState es = new EpisodeUserState("epX", "se:animakima", "501");
        es.watched = true; es.positionMs = 10; es.durationMs = 100; es.updatedTs = 5;
        EpisodeUserState back2 = UserStateCodec.decodeEpisodeUserState(UserStateCodec.encodeEpisodeUserState(es));
        check("episode state roundtrip per-source",
                back2.watched && back2.positionMs == 10
                        && back2.sourceEntryId.equals("se:animakima") && back2.sid.equals("501"));
    }

    // ---------------------------------------------------------------- legacy read (only-read)

    private static void testLegacyRead() throws Exception {
        JSONObject legacy = new JSONObject();
        legacy.put("url", "/pages/naruto/");
        legacy.put("title", "Naruto");
        legacy.put("aid", 100);
        legacy.put("season", "1");
        legacy.put("watchStatus", "watching");
        legacy.put("rating", 8);
        legacy.put("lastSid", "501");
        legacy.put("lastPosMs", 60000);
        legacy.put("lastDurMs", 1500000);
        legacy.put("addedTs", 10);
        legacy.put("updatedTs", 20);
        legacy.put("watchedSids", new JSONArray().put("501"));
        legacy.put("episodes", "26 из 26");

        LegacyReadCodec.ReadResult r = LegacyReadCodec.readLegacyTitle(legacy);
        check("legacy read titleId deterministic",
                r.title.id.equals(ModelIds.legacyTitleId("animakima", "/pages/naruto/")));
        check("legacy read sourceEntry url", r.sourceEntry.url.equals("/pages/naruto/"));
        check("legacy read sourceEntry seasonId",
                r.sourceEntry.seasonId.equals(ModelIds.seasonId(r.title.id, "1")));
        check("legacy read sectionKey empty (whole page)", r.sourceEntry.sectionKey.isEmpty());
        check("legacy read sourceKey from aid", r.sourceEntry.sourceKey.equals("100"));
        check("legacy read externalId from aid", r.sourceEntry.externalId.equals("100"));
        check("legacy read watchStatus", r.userState.watchStatus.equals("watching"));
        check("legacy read rating", r.userState.rating == 8);
        check("legacy read position (legacy projection)", r.userState.lastPositionMs == 60000);
        check("legacy read lastEpisodeId derived from sid",
                r.userState.lastEpisodeId.startsWith(r.title.id + ":s"));
        check("legacy unmapped preserves watchedSids", r.unmapped.toString().contains("watchedSids"));
        check("legacy unmapped preserves episodes", r.unmapped.toString().contains("episodes"));
        check("legacy read validation clean", ModelValidator.validateTitle(r.title).isEmpty());

        boolean thrown = false;
        try { LegacyReadCodec.readLegacyTitle(new JSONObject().put("title", "no url")); }
        catch (JSONException e) { thrown = true; }
        check("legacy read without url rejected", thrown);
    }

    private static void testLegacyFavoritesAndDownload() throws Exception {
        JSONObject fav = new JSONObject();
        fav.put("url", "/pages/a/");
        fav.put("title", "A");
        JSONArray arr = new JSONArray().put(fav);
        java.util.List<LegacyReadCodec.ReadResult> res = LegacyReadCodec.readLegacyFavorites(arr);
        check("legacy favorites read count", res.size() == 1);
        check("legacy favorites -> favorite=true", res.get(0).userState.favorite);

        JSONObject item = new JSONObject();
        item.put("titleKey", "/pages/a/");
        item.put("sid", "777");
        AnimeSourceEntry se = LegacyReadCodec.readLegacyDownload(item);
        check("legacy download sourceEntry sid", se.episodeSids.contains("777"));
        check("legacy download titleId from titleKey",
                se.titleId.equals(ModelIds.legacyTitleId("", "/pages/a/")));
    }

    // ---------------------------------------------------------------- helpers

    private static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("OK   " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }
}
