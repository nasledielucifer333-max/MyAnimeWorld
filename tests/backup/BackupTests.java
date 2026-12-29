package com.myanimeworld.app;

import com.myanimeworld.app.storage.MigrationManager;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/** Backup v1/v2 roundtrip, validation and UI-facing facade smoke tests (I.7). */
public final class BackupTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testV2ExportAndV1Compatibility();
        testV2RoundTripFallbackAndCommitted();
        testV2ValidationAndAtomicFailure();
        testUiFacadeSmokeBothModes();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static void useMock(MockSharedPreferences mock) throws Exception {
        Field f = Store.class.getDeclaredField("prefs");
        f.setAccessible(true);
        f.set(null, mock);
    }

    private static MockSharedPreferences newMock() throws Exception {
        MockSharedPreferences mock = new MockSharedPreferences();
        useMock(mock);
        mock.putRaw("library_migrated_v1", Boolean.TRUE);
        return mock;
    }

    private static Models.Anime anime(String url, String title) {
        Models.Anime a = new Models.Anime();
        a.url = url;
        a.title = title;
        a.poster = "/poster.jpg";
        a.aid = 100;
        a.year = 2020;
        return a;
    }

    private static JSONObject libEntry(String url, String title) throws Exception {
        JSONObject o = new JSONObject();
        o.put("url", url);
        o.put("title", title);
        o.put("aid", 100);
        o.put("season", "1");
        o.put("watchStatus", "watching");
        o.put("rating", 8);
        o.put("lastSid", "501");
        o.put("lastPosMs", 60000);
        o.put("lastDurMs", 1500000);
        o.put("watchedSids", new JSONArray().put("501"));
        o.put("addedTs", 10);
        o.put("updatedTs", 100);
        return o;
    }

    private static MockSharedPreferences committedMock() throws Exception {
        MockSharedPreferences mock = newMock();
        JSONArray lib = new JSONArray().put(libEntry("/pages/a/", "A"));
        mock.putRaw("library_v1", lib.toString());
        JSONArray fav = new JSONArray().put(new JSONObject()
                .put("url", "/pages/a/").put("title", "A").put("aid", 100));
        mock.putRaw("favorites", fav.toString());
        MigrationManager.MigrationResult r =
                MigrationManager.migrate(new SharedPreferencesPrefStore(mock));
        if (!r.success) throw new IllegalStateException("setup migration failed: " + r.error);
        return mock;
    }

    private static JSONObject validV2() throws Exception {
        MockSharedPreferences mock = committedMock();
        Models.Anime a = anime("/pages/a/", "A");
        Store.recordWatch(a, "501", "Серия 1", 0);
        Store.recordPosition("/pages/a/", 123000, 1500000);
        Store.markEpisodeWatched(a, "501", 0, true);
        return Store.exportBackup();
    }

    private static void testV2ExportAndV1Compatibility() throws Exception {
        MockSharedPreferences mock = committedMock();
        useMock(mock);
        Models.Anime a = anime("/pages/a/", "A");
        Store.recordWatch(a, "501", "Серия 1", 0);
        Store.recordPosition("/pages/a/", 123000, 1500000);
        String oldLibrary = mock.rawString("library_v1");
        String oldFavorites = mock.rawString("favorites");

        JSONObject v2 = Store.exportBackup();
        check("v2: version", v2.optInt("version", -1) == 2);
        check("v2: canonical titles object", v2.optJSONObject("titles") != null
                && v2.getJSONObject("titles").getJSONArray("titles").length() == 1);
        check("v2: canonical progress object", v2.optJSONObject("progress") != null
                && v2.getJSONObject("progress").has("titleStates")
                && v2.getJSONObject("progress").has("episodeStates"));
        check("v2: legacy arrays for recovery", v2.has("favorites") && v2.has("history")
                && v2.has("library"));
        check("v2: per-source episode state exported", v2.getJSONObject("progress")
                .getJSONArray("episodeStates").length() == 1);
        JSONObject copy = new JSONObject(v2.toString());
        String checksum = copy.optString("checksum", "");
        copy.remove("checksum");
        check("v2: checksum valid", Store.sha256Hex(Store.canonicalJson(copy)).equals(checksum));
        check("v2: export does not write legacy keys", oldLibrary.equals(mock.rawString("library_v1"))
                && oldFavorites.equals(mock.rawString("favorites")));

        JSONObject v1 = Store.exportBackupV1();
        check("v1: explicit compatible export", v1.optInt("version", -1) == 1
                && !v1.has("titles") && !v1.has("progress"));
        MockSharedPreferences fallback = newMock();
        JSONObject fallbackV1 = Store.exportBackup();
        check("fallback: default export remains v1", fallbackV1.optInt("version", -1) == 1);
    }

    private static void testV2RoundTripFallbackAndCommitted() throws Exception {
        JSONObject v2 = validV2();

        MockSharedPreferences fallback = newMock();
        fallback.putRaw("library_v1", "legacy-library-sentinel");
        fallback.putRaw("favorites", "legacy-favorites-sentinel");
        useMock(fallback);
        String msg = Store.importBackup(v2.toString());
        check("v2 import fallback: accepted", msg.contains("v2"));
        check("v2 import fallback: canonical active", StoreFacade.active(fallback));
        check("v2 import fallback: favorites restored", Store.favorites().size() == 1);
        check("v2 import fallback: library restored", Store.library().size() == 1);
        check("v2 import fallback: history restored", Store.history().size() == 1);
        check("v2 import fallback: old keys not deleted", "legacy-library-sentinel".equals(
                fallback.rawString("library_v1")) && "legacy-favorites-sentinel".equals(
                fallback.rawString("favorites")));
        StorageManager sm = new StorageManager(new SharedPreferencesPrefStore(fallback));
        JSONArray episodes = sm.readProgress().getJSONArray("episodeStates");
        check("v2 import fallback: per-source position preserved", episodes.length() == 1
                && episodes.getJSONObject(0).getJSONObject("state").optLong("positionMs", -1) == 123000);

        MockSharedPreferences committed = committedMock();
        useMock(committed);
        String before = committed.rawString("library_v1");
        Store.importBackup(v2.toString());
        check("v2 import committed: state remains COMMITTED", StoreFacade.active(committed));
        check("v2 import committed: canonical data replaced", Store.favorites().size() == 1
                && Store.history().size() == 1);
        check("v2 import committed: legacy key untouched", before.equals(committed.rawString("library_v1")));
    }

    private static void testV2ValidationAndAtomicFailure() throws Exception {
        JSONObject v2 = validV2();

        MockSharedPreferences badChecksumTarget = newMock();
        useMock(badChecksumTarget);
        JSONObject badChecksum = new JSONObject(v2.toString());
        badChecksum.getJSONObject("titles").getJSONArray("titles").getJSONObject(0)
                .getJSONObject("title").put("canonicalTitle", "Changed");
        boolean rejected = false;
        try {
            Store.importBackup(badChecksum.toString());
        } catch (Exception expected) {
            rejected = true;
        }
        check("v2: bad checksum rejected", rejected);
        check("v2: bad checksum leaves no active partial state", !StoreFacade.active(badChecksumTarget)
                && badChecksumTarget.rawString(StorageManager.KEY_TITLES) == null);

        MockSharedPreferences badGraphTarget = newMock();
        useMock(badGraphTarget);
        JSONObject badGraph = new JSONObject(v2.toString());
        badGraph.getJSONObject("progress").getJSONArray("episodeStates").getJSONObject(0)
                .getJSONObject("state").put("sourceEntryId", "missing");
        badGraph.remove("checksum");
        badGraph.put("checksum", Store.sha256Hex(Store.canonicalJson(badGraph)));
        rejected = false;
        try {
            Store.importBackup(badGraph.toString());
        } catch (Exception expected) {
            rejected = true;
        }
        check("v2: dangling episode sourceEntry rejected", rejected);
        check("v2: bad graph leaves no active partial state", !StoreFacade.active(badGraphTarget)
                && badGraphTarget.rawString(StorageManager.KEY_PROGRESS) == null);

        MockSharedPreferences commitTarget = newMock();
        useMock(commitTarget);
        commitTarget.setFailNextCommits(1);
        rejected = false;
        try {
            Store.importBackup(v2.toString());
        } catch (Exception expected) {
            rejected = true;
        }
        check("v2: commit failure reported", rejected);
        check("v2: commit failure is atomic", !StoreFacade.active(commitTarget)
                && commitTarget.rawString(StorageManager.KEY_TITLES) == null
                && commitTarget.rawString(StorageManager.KEY_PROGRESS) == null);

        MockSharedPreferences v1Source = committedMock();
        useMock(v1Source);
        JSONObject v1 = Store.exportBackupV1();
        MockSharedPreferences v1Target = newMock();
        useMock(v1Target);
        Store.importBackup(v1.toString());
        check("v1 import remains accepted", Store.favorites().size() == 1
                && Store.library().size() == 1);
    }

    private static void testUiFacadeSmokeBothModes() throws Exception {
        for (int mode = 0; mode < 2; mode++) {
            MockSharedPreferences mock = mode == 0 ? newMock() : committedMock();
            useMock(mock);
            Models.Anime a = anime("/pages/ui-" + mode + "/", "UI" + mode);
            check("UI mode " + mode + ": FavoritesScreen API", Store.toggleFavorite(a)
                    && Store.isFavorite(a.url));
            Store.setWatchStatus(a, Models.WatchStatus.WATCHING);
            check("UI mode " + mode + ": LibraryScreen API", Store.library().size() >= 1
                    && Models.WatchStatus.WATCHING.equals(Store.getWatchStatus(a.url)));
            Store.recordWatch(a, "u1", "Серия 1", 0);
            Store.recordPosition(a.url, 5000, 100000);
            check("UI mode " + mode + ": HistoryScreen/Player API", Store.history().size() >= 1
                    && Store.findHistory(a.url).posMs == 5000);
            Store.markEpisodeWatched(a, "u1", 0, true);
            check("UI mode " + mode + ": watched projection", Store.getLibraryEntry(a.url).watchedSids
                    .contains("u1"));
            DownloadItem item = new DownloadItem(1, a.url, a.title, "", 1, "Серия 1", "u1",
                    "https://example.invalid/u1.mp4");
            List<DownloadItem> downloads = new ArrayList<DownloadItem>();
            downloads.add(item);
            Store.saveDownloads(downloads);
            check("UI mode " + mode + ": Downloads API", Store.downloads().size() == 1
                    && "u1".equals(Store.downloads().get(0).sid));
        }
    }

    private static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("OK   " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }
}
