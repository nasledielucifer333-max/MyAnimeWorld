package com.myanimeworld.app.adapter;

import com.myanimeworld.app.Html;
import com.myanimeworld.app.Source;
import com.myanimeworld.app.models.SeasonKind;

import java.io.File;
import java.util.List;

/**
 * Unit-тесты адаптеров источников (ЭТАП I.3) на сохранённых фикстурах.
 * Не зависит от live-сайтов. Plain-Java runner.
 * Запуск из каталога myanimeworld/: java com.myanimeworld.app.adapter.AdapterTests
 */
public final class AdapterTests {
    private static int passed = 0;
    private static int failed = 0;
    private static final File FIXTURES = new File("tests/adapter/fixtures");

    private static final String AK = "https://animakima.ru";
    private static final String GO = "https://animego.me";
    private static final String FOX = "https://www.animefox.org";

    public static void main(String[] args) throws Exception {
        testAnimakimaLoadTitle();
        testAnimakimaFilmAndMissingFields();
        testAnimakimaSearchCatalog();
        testAnimakimaPlayerAndDownload();
        testAnimakimaBadData();
        testTitlePathNormalization();
        testAnimeGoLoadTitleWithPlayerContent();
        testAnimeGoSearchCatalogEmpty();
        testAnimeGoPlayerAndUnsupportedDownload();
        testAnimeFoxLoadTitleIframeAjax();
        testAnimeFoxSearchCatalog();
        testAnimeFoxPlayerCompositeSid();
        testRegistryAndErrorIsolation();

        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    // ---------------------------------------------------------- Animakima

    private static AnimakimaAdapter animakima(FixtureGateway gw) {
        return new AnimakimaAdapter(gw);
    }

    private static void testAnimakimaLoadTitle() throws Exception {
        FixtureGateway gw = new FixtureGateway(FIXTURES);
        gw.onGet(AK + "/pages/test-anime/", "animakima_title.html");
        List<SourceTitleSnapshot> list = animakima(gw).loadTitle("/pages/test-anime/");
        check("animakima loadTitle: one snapshot", list.size() == 1);
        SourceTitleSnapshot s = list.get(0);
        check("animakima title", s.title.equals("Тестовое Аниме"));
        check("animakima altNames", s.altNames.size() == 1 && s.altNames.get(0).contains("alt"));
        check("animakima year", s.year != null && s.year == 2020);
        check("animakima sourceKey=aid", s.sourceKey.equals("100"));
        check("animakima originalUrl preserved", s.originalUrl.equals("/pages/test-anime/"));
        check("animakima canonicalUrl absolute", s.canonicalUrl.equals(AK + "/pages/test-anime/"));
        check("animakima seasonKey/number", "1".equals(s.seasonKey) && s.seasonNumber != null && s.seasonNumber == 1);
        check("animakima episodes 26 из 26", s.episodesAvailable == 26 && s.episodesTotal == 26);
        check("animakima status verbatim", s.status.equals("Ongoing"));
        check("animakima kind=season from Тип=ТВ", s.kind.equals(SeasonKind.SEASON));
        check("animakima poster", s.poster.equals("/public/images/pages/282-414/poster.jpg"));
        check("animakima description", s.description.contains("Описание теста"));
        check("animakima not complete", !s.complete);
        check("animakima sectionKey empty (single block)", s.sectionKey.isEmpty());
        check("animakima episodes parsed", s.episodes.size() == 2
                && s.episodes.get(0).sid.equals("501") && s.episodes.get(1).index == 1);
        check("animakima players parsed", s.players.size() == 2
                && s.players.get(0).key.equals("main") && s.players.get(1).provider.equals(""));
        check("animakima related season urls", s.relatedSeasonUrls.size() == 1
                && s.relatedSeasonUrls.get(0).equals("/pages/other-season/"));
    }

    private static void testAnimakimaFilmAndMissingFields() throws Exception {
        FixtureGateway gw = new FixtureGateway(FIXTURES);
        gw.onGet(AK + "/pages/film/", "animakima_title_film.html");
        SourceTitleSnapshot s = animakima(gw).loadTitle("/pages/film/").get(0);
        check("film kind=film", s.kind.equals(SeasonKind.FILM));
        check("film status Full", s.status.equals("Full"));
        check("film complete=true", s.complete);
        check("film year 2021", s.year != null && s.year == 2021);
        check("film missing episodes -> 0 (not invented)", s.episodesAvailable == 0 && s.episodesTotal == 0);
        check("film missing season -> null (not invented)", s.seasonNumber == null && s.seasonKey.isEmpty());
        check("film no episodes list", s.episodes.isEmpty());
        check("film no players list", s.players.isEmpty());
    }

    private static void testAnimakimaSearchCatalog() throws Exception {
        FixtureGateway gw = new FixtureGateway(FIXTURES);
        gw.onPost(AK + "/api/", "action=get_search_results&string=test", "animakima_search.json");
        List<SourceTitleSnapshot> res = animakima(gw).search("test");
        check("animakima search: 2 results", res.size() == 2);
        check("animakima search title", res.get(0).title.equals("Search One"));
        check("animakima search url", res.get(0).originalUrl.equals("/pages/s1/"));
        check("animakima search status", res.get(1).status.equals("Full"));
        check("animakima search kind unknown for status-only card (not guessed)",
                res.get(1).kind.equals(SeasonKind.UNKNOWN));

        gw.onGet(AK + "/catalog/?p=1", "animakima_catalog.html");
        List<SourceTitleSnapshot> cat = animakima(gw).catalog("", 1);
        check("animakima catalog: 2 cards", cat.size() == 2);
        check("animakima catalog year", cat.get(0).year != null && cat.get(0).year == 2021);
        check("animakima catalog titles", cat.get(1).title.equals("Cat Two"));
    }

    private static void testAnimakimaPlayerAndDownload() throws Exception {
        FixtureGateway gw = new FixtureGateway(FIXTURES);
        gw.onPost(AK + "/api/", "action=get_player_view&aid=100&type=main&sid=501", "animakima_player.json");
        PlayerRef pr = animakima(gw).player("100", "501");
        check("animakima player success", pr.success);
        check("animakima player qualities", pr.qualities.size() == 2
                && pr.qualities.get(0).label.equals("720p")
                && pr.qualities.get(1).url.equals("https://cdn.example.com/b.m3u8"));
        check("animakima player raw data preserved", pr.rawData.contains("720p"));

        gw.onPost(AK + "/api/", "action=get_download_link&sid=501", "animakima_download.json");
        String url = animakima(gw).downloadLink("100", "501");
        check("animakima downloadLink valid", url.equals("https://download.animehubadmin.ru/videos/100/501.mp4"));

        gw.onPost(AK + "/api/", "action=get_download_link&sid=999", "animakima_download_bad.json");
        boolean thrown = false;
        try { animakima(gw).downloadLink("100", "999"); } catch (AdapterException e) { thrown = true; }
        check("animakima invalid download url rejected", thrown);
    }

    private static void testAnimakimaBadData() throws Exception {
        FixtureGateway gw = new FixtureGateway(FIXTURES);
        gw.onGet(AK + "/pages/bad/", "animakima_bad.html");
        boolean thrown = false;
        try { animakima(gw).loadTitle("/pages/bad/"); } catch (AdapterException e) { thrown = true; }
        check("animakima bad page -> AdapterException", thrown);
    }

    // ---------------------------------------------------------- AnimeGO

    private static void testAnimeGoLoadTitleWithPlayerContent() throws Exception {
        FixtureGateway gw = new FixtureGateway(FIXTURES);
        String titleUrl = GO + "/anime/go-test-123/";
        gw.onGet(titleUrl, "animego_title.html");
        gw.onGet(GO + "/player/loader/123", "animego_player_loader.json");
        AnimeGoAdapter a = new AnimeGoAdapter(gw);
        List<SourceTitleSnapshot> list = a.loadTitle(titleUrl);
        check("animego loadTitle: one snapshot", list.size() == 1);
        SourceTitleSnapshot s = list.get(0);
        check("animego title", s.title.equals("GO Тест"));
        check("animego altNames from synonyms", s.altNames.size() == 1 && s.altNames.get(0).equals("GO Синоним"));
        check("animego year from ld+json", s.year != null && s.year == 2020);
        check("animego description from ld+json", s.description.equals("GO описание"));
        check("animego poster resolved", s.poster.equals(GO + "/img/go-poster.jpg"));
        check("animego status verbatim", s.status.equals("Завершён"));
        check("animego kind=season from Тип=Сериал", s.kind.equals(SeasonKind.SEASON));
        check("animego episodes count 12", s.episodesAvailable == 12 && s.episodesTotal == 12);
        check("animego seasonKey verbatim", s.seasonKey.equals("Осень 2020"));
        check("animego seasonNumber null (not numeric, not invented)", s.seasonNumber == null);
        check("animego sourceKey empty (no aid exposed)", s.sourceKey.isEmpty());
        check("animego episodes from player content", s.episodes.size() == 2
                && s.episodes.get(0).sid.equals("555") && s.episodes.get(1).sid.equals("556"));
        check("animego players from player content", s.players.size() == 1
                && s.players.get(0).key.equals("alt:7:cvh")
                && s.players.get(0).provider.equals("cvh"));
    }

    private static void testAnimeGoSearchCatalogEmpty() throws Exception {
        FixtureGateway gw = new FixtureGateway(FIXTURES);
        gw.onGet(GO + "/search/all?q=test", "animego_search.html");
        AnimeGoAdapter a = new AnimeGoAdapter(gw);
        List<SourceTitleSnapshot> res = a.search("test");
        check("animego search: 1 result", res.size() == 1);
        check("animego search title", res.get(0).title.equals("GO Search"));
        check("animego search url absolute", res.get(0).originalUrl.equals(GO + "/anime/go-test-123/"));
        check("animego search year 2023", res.get(0).year != null && res.get(0).year == 2023);
        check("animego search kind=season from Сериал", res.get(0).kind.equals(SeasonKind.SEASON));

        gw.onGet(GO + "/anime?sort=createdAt&direction=desc", "animego_catalog.html");
        List<SourceTitleSnapshot> cat = a.catalog("", 1);
        check("animego catalog: 1 card", cat.size() == 1);
        check("animego catalog title", cat.get(0).title.equals("GO Catalog"));
        check("animego catalog year 2022", cat.get(0).year != null && cat.get(0).year == 2022);

        gw.onGet(GO + "/search/all?q=nothing", "animego_search_empty.html");
        check("animego search empty result -> empty list, no error",
                a.search("nothing").isEmpty());

        gw.onGet(GO + "/anime/bad", "animego_bad.html");
        boolean thrown = false;
        try { a.loadTitle(GO + "/anime/bad"); } catch (AdapterException e) { thrown = true; }
        check("animego bad page -> AdapterException", thrown);
    }

    private static void testAnimeGoPlayerAndUnsupportedDownload() throws Exception {
        FixtureGateway gw = new FixtureGateway(FIXTURES);
        String titleUrl = GO + "/anime/go-test-123/";
        gw.onGet(GO + "/player/videos/555", "animego_player_videos.json");
        AnimeGoAdapter a = new AnimeGoAdapter(gw);
        PlayerRef pr = a.player(titleUrl, "555");
        check("animego player success", pr.success);
        check("animego player episodes", pr.episodes.size() == 1 && pr.episodes.get(0).sid.equals("555"));
        check("animego player providers", pr.players.size() == 1 && pr.players.get(0).provider.equals("cvh"));

        boolean thrown = false;
        try { a.downloadLink(titleUrl, "555"); } catch (AdapterException e) { thrown = true; }
        check("animego download unsupported -> AdapterException", thrown);
        check("animego capabilities: no download, no genreFilter",
                !a.capabilities().supportsDownload && !a.capabilities().supportsGenreFilter
                        && a.capabilities().supportsSearch && a.capabilities().supportsPlayer);
    }

    // ---------------------------------------------------------- AnimeFox

    private static void testAnimeFoxLoadTitleIframeAjax() throws Exception {
        FixtureGateway gw = new FixtureGateway(FIXTURES);
        String titleUrl = FOX + "/anime/555-fox-test.html";
        gw.onGet(titleUrl, "animefox_title.html");
        gw.onPost(FOX + "/index.php?controller=ajax&mod=iframePlayer",
                "post_id=12345&select=", "animefox_iframe.json");
        AnimeFoxAdapter a = new AnimeFoxAdapter(gw);
        List<SourceTitleSnapshot> list = a.loadTitle(titleUrl);
        check("animefox loadTitle: one snapshot", list.size() == 1);
        SourceTitleSnapshot s = list.get(0);
        check("animefox title split ru/original", s.title.equals("Fox Тест")
                && s.altNames.size() == 1 && s.altNames.get(0).equals("Fox Test"));
        check("animefox kind=film from Тип=Фильм", s.kind.equals(SeasonKind.FILM));
        check("animefox year 2021", s.year != null && s.year == 2021);
        check("animefox description", s.description.equals("Fox описание"));
        check("animefox poster resolved", s.poster.equals(FOX + "/img/fox-poster.jpg"));
        check("animefox episodes from iframe AJAX", s.episodes.size() == 2
                && s.episodes.get(0).sid.equals("afep:12345:series=67")
                && s.episodes.get(1).sid.equals("afep:12345:series=68"));
        check("animefox player from iframe AJAX", s.players.size() == 1
                && s.players.get(0).provider.equals("kodik"));
        check("animefox sourceKey empty (no aid)", s.sourceKey.isEmpty());
    }

    private static void testAnimeFoxSearchCatalog() throws Exception {
        FixtureGateway gw = new FixtureGateway(FIXTURES);
        gw.onPost(FOX + "/index.php", "do=search&subaction=search&story=test", "animefox_search.html");
        AnimeFoxAdapter a = new AnimeFoxAdapter(gw);
        List<SourceTitleSnapshot> res = a.search("test");
        check("animefox search: 1 result", res.size() == 1);
        check("animefox search title", res.get(0).title.equals("Fox Search"));
        check("animefox search kind=film", res.get(0).kind.equals(SeasonKind.FILM));
        check("animefox search year 2021", res.get(0).year != null && res.get(0).year == 2021);
        check("animefox search episodes from badge", res.get(0).episodesTotal == 1);

        gw.onGet(FOX + "/anime/", "animefox_catalog.html");
        List<SourceTitleSnapshot> cat = a.catalog("", 1);
        check("animefox catalog: 1 card", cat.size() == 1);
        check("animefox catalog kind=season from Сериал", cat.get(0).kind.equals(SeasonKind.SEASON));
        check("animefox catalog year 2020", cat.get(0).year != null && cat.get(0).year == 2020);

        gw.onPost(FOX + "/index.php", "do=search&subaction=search&story=nothing", "animefox_search_empty.html");
        check("animefox search empty result -> empty list",
                a.search("nothing").isEmpty());

        gw.onGet(FOX + "/anime/bad.html", "animefox_bad.html");
        boolean thrown = false;
        try { a.loadTitle(FOX + "/anime/bad.html"); } catch (AdapterException e) { thrown = true; }
        check("animefox bad page -> AdapterException", thrown);
    }

    private static void testAnimeFoxPlayerCompositeSid() throws Exception {
        FixtureGateway gw = new FixtureGateway(FIXTURES);
        String titleUrl = FOX + "/anime/555-fox-test.html";
        String body = "post_id=12345&select=" + Html.enc("series=67");
        gw.onPost(FOX + "/index.php?controller=ajax&mod=iframePlayer", body, "animefox_iframe.json");
        AnimeFoxAdapter a = new AnimeFoxAdapter(gw);
        PlayerRef pr = a.player(titleUrl, "afep:12345:series=67");
        check("animefox player success", pr.success);
        check("animefox player episodes parsed", pr.episodes.size() == 2
                && pr.episodes.get(0).sid.equals("afep:12345:series=67"));
        check("animefox player providers parsed", pr.players.size() == 1
                && pr.players.get(0).provider.equals("kodik"));

        boolean thrown = false;
        try { a.player(titleUrl, "bad-sid"); } catch (AdapterException e) { thrown = true; }
        check("animefox malformed sid rejected", thrown);

        thrown = false;
        try { a.downloadLink(titleUrl, "afep:12345:series=67"); } catch (AdapterException e) { thrown = true; }
        check("animefox download unsupported -> AdapterException", thrown);
    }

    private static void testTitlePathNormalization() {
        check("title URL: absolute Animakima URL becomes a path",
                "/pages/golubaya-shkatulka-tv-1/".equals(Source.titlePath(
                        "https://animakima.ru/pages/golubaya-shkatulka-tv-1/")));
        check("title URL: query and fragment are removed",
                "/pages/test/".equals(Source.titlePath("https://animakima.ru/pages/test/?x=1#top")));
        check("title URL: protocol-relative URL becomes a path",
                "/pages/test/".equals(Source.titlePath("//animakima.ru/pages/test/")));
        check("title URL: relative path remains normalized",
                "/pages/test/".equals(Source.titlePath("pages/test/")));
        check("title URL: empty input stays empty", Source.titlePath(null).isEmpty());
    }

    // ---------------------------------------------------------- registry / isolation

    private static void testRegistryAndErrorIsolation() throws Exception {
        FixtureGateway gw = new FixtureGateway(FIXTURES);
        SourceRegistry registry = SourceRegistry.createDefault(gw);
        check("registry has 3 adapters", registry.all().size() == 3);
        check("registry get animakima", registry.get(Source.ANIMAKIMA) != null);
        check("registry get animego", registry.get(Source.ANIMEGO) != null);
        check("registry get animefox", registry.get(Source.ANIMEFOX) != null);
        check("registry unknown source -> null", registry.get("unknown") == null);

        // ошибка одного источника не ломает остальные
        gw.onGet(AK + "/pages/bad/", "animakima_bad.html");
        gw.onGet(GO + "/search/all?q=test", "animego_search.html");
        boolean akFailed = false;
        try { registry.get(Source.ANIMAKIMA).loadTitle("/pages/bad/"); }
        catch (AdapterException e) { akFailed = true; }
        check("animakima failed independently", akFailed);
        check("animego still works after animakima failure",
                registry.get(Source.ANIMEGO).search("test").size() == 1);

        // сбой сети одного шлюза не влияет на другие адаптеры с другим шлюзом
        FixtureGateway gwFail = new FixtureGateway(FIXTURES);
        gwFail.setFailAll(true);
        gw.onGet(FOX + "/anime/", "animefox_catalog.html");
        boolean netFailed = false;
        try { new AnimeGoAdapter(gwFail).search("test"); } catch (AdapterException e) { netFailed = true; }
        check("network failure -> AdapterException", netFailed);
        check("animefox with working gateway unaffected",
                registry.get(Source.ANIMEFOX).catalog("", 1).size() == 1);
    }

    // ---------------------------------------------------------- helpers

    private static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("OK   " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }
}
