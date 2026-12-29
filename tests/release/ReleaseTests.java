package com.myanimeworld.app;

import com.myanimeworld.app.adapter.AdapterException;
import com.myanimeworld.app.adapter.PlayerRef;
import com.myanimeworld.app.adapter.SourceAdapter;
import com.myanimeworld.app.adapter.SourceCapabilities;
import com.myanimeworld.app.adapter.SourceGateway;
import com.myanimeworld.app.adapter.SourceRegistry;
import com.myanimeworld.app.adapter.SourceTitleSnapshot;

import java.util.ArrayList;
import java.util.List;

/** Tests for capabilities-based ReleaseChecker policy (I.7), without live sites. */
public final class ReleaseTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testDefaultCapabilities();
        testCapabilityInsteadOfUrlPrefix();
        testLoadThroughAdapter();
        testUnsupportedAdapterIsNotCalled();
        testEmptyAndMalformedSnapshots();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static SourceRegistry defaultRegistry() {
        return SourceRegistry.createDefault(new SourceGateway() {
            @Override public String get(String url, String referer) throws Exception {
                throw new Exception("network disabled in test");
            }
            @Override public String postForm(String url, String body, String referer) throws Exception {
                throw new Exception("network disabled in test");
            }
        });
    }

    private static Models.LibraryEntry entry(String url, String source) {
        Models.LibraryEntry e = new Models.LibraryEntry();
        e.url = url;
        e.source = source;
        e.watchStatus = Models.WatchStatus.WATCHING;
        return e;
    }

    private static void testDefaultCapabilities() {
        SourceRegistry r = defaultRegistry();
        check("animakima releaseCheck enabled", r.get(Source.ANIMAKIMA).capabilities().releaseCheck);
        check("animego releaseCheck initially disabled", !r.get(Source.ANIMEGO).capabilities().releaseCheck);
        check("animefox releaseCheck initially disabled", !r.get(Source.ANIMEFOX).capabilities().releaseCheck);
    }

    private static void testCapabilityInsteadOfUrlPrefix() {
        SourceRegistry r = defaultRegistry();
        check("relative animakima URL supported", ReleaseCheckPolicy.supports(r, entry("/pages/a/", "")));
        check("absolute animakima URL supported", ReleaseCheckPolicy.supports(
                r, entry("https://animakima.ru/pages/a/", "")));
        check("animego URL skipped by capability", !ReleaseCheckPolicy.supports(
                r, entry("https://animego.me/anime/a/", "")));
        check("explicit alt source skipped even with legacy path", !ReleaseCheckPolicy.supports(
                r, entry("/pages/a/", Source.ANIMEGO)));
        check("unknown source skipped", !ReleaseCheckPolicy.supports(r, entry("/pages/a/", "unknown")));

        List<Models.LibraryEntry> all = new ArrayList<Models.LibraryEntry>();
        all.add(entry("/pages/a/", ""));
        all.add(entry("https://animego.me/anime/a/", ""));
        all.add(entry("https://www.animefox.org/anime/a/", ""));
        check("filter keeps only capable targets", ReleaseCheckPolicy.filterSupported(r, all).size() == 1);
    }

    private static void testLoadThroughAdapter() throws Exception {
        FakeAdapter adapter = new FakeAdapter(Source.ANIMEGO, true);
        SourceTitleSnapshot snapshot = new SourceTitleSnapshot();
        snapshot.originalUrl = "/custom/page";
        snapshot.canonicalUrl = "https://animego.me/custom/page";
        snapshot.episodes.add(new SourceTitleSnapshot.EpisodeInfo("s1", "Серия 1", 0));
        snapshot.episodes.add(new SourceTitleSnapshot.EpisodeInfo("s2", "Серия 2", 1));
        adapter.snapshots.add(snapshot);
        SourceRegistry r = new SourceRegistry();
        r.register(adapter);
        Models.LibraryEntry e = entry("/custom/page", Source.ANIMEGO);
        check("alt source can be enabled per adapter", ReleaseCheckPolicy.supports(r, e));
        ReleaseCheckPolicy.Snapshot loaded = ReleaseCheckPolicy.load(r, e);
        check("adapter snapshot available count", loaded != null && loaded.available == 2);
        check("adapter snapshot latest sid preserved", loaded != null && "s2".equals(loaded.latestSid));
        check("adapter snapshot latest label preserved", loaded != null && "Серия 2".equals(loaded.latestLabel));
        check("adapter load called once", adapter.loads == 1);
    }

    private static void testUnsupportedAdapterIsNotCalled() throws Exception {
        FakeAdapter adapter = new FakeAdapter(Source.ANIMEGO, false);
        SourceRegistry r = new SourceRegistry();
        r.register(adapter);
        Models.LibraryEntry e = entry("/pages/a/", Source.ANIMEGO);
        check("unsupported load returns null", ReleaseCheckPolicy.load(r, e) == null);
        check("unsupported adapter network/load not called", adapter.loads == 0);
    }

    private static void testEmptyAndMalformedSnapshots() throws Exception {
        FakeAdapter empty = new FakeAdapter(Source.ANIMAKIMA, true);
        SourceRegistry r = new SourceRegistry();
        r.register(empty);
        ReleaseCheckPolicy.Snapshot snap = ReleaseCheckPolicy.load(r, entry("/pages/empty/", ""));
        check("empty snapshot is zero baseline", snap != null && snap.available == 0);

        FakeAdapter multiple = new FakeAdapter(Source.ANIMAKIMA, true);
        SourceTitleSnapshot a = new SourceTitleSnapshot();
        a.originalUrl = "/pages/other/";
        SourceTitleSnapshot b = new SourceTitleSnapshot();
        b.originalUrl = "/pages/another/";
        multiple.snapshots.add(a);
        multiple.snapshots.add(b);
        r.register(multiple);
        boolean rejected = false;
        try {
            ReleaseCheckPolicy.load(r, entry("/pages/missing/", ""));
        } catch (AdapterException expected) {
            rejected = true;
        }
        check("ambiguous multiple snapshots rejected", rejected);
    }

    private static final class FakeAdapter implements SourceAdapter {
        final String id;
        final boolean release;
        final List<SourceTitleSnapshot> snapshots = new ArrayList<SourceTitleSnapshot>();
        int loads = 0;
        FakeAdapter(String id, boolean release) { this.id = id; this.release = release; }
        @Override public String sourceId() { return id; }
        @Override public SourceCapabilities capabilities() {
            return new SourceCapabilities(id, true, true, true, false, false, false, false, release);
        }
        @Override public List<SourceTitleSnapshot> loadTitle(String url) {
            loads++;
            return snapshots;
        }
        @Override public List<SourceTitleSnapshot> search(String query) { return new ArrayList<SourceTitleSnapshot>(); }
        @Override public List<SourceTitleSnapshot> catalog(String section, int page) { return new ArrayList<SourceTitleSnapshot>(); }
        @Override public PlayerRef player(String ref, String sid) { return new PlayerRef(); }
        @Override public String downloadLink(String ref, String sid) { return ""; }
    }

    private static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("OK   " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }
}
