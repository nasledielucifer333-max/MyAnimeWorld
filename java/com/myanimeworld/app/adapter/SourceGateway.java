package com.myanimeworld.app.adapter;

/**
 * Сетевой шлюз адаптера. Абстракция нужна для тестирования без live-сайтов:
 * production — HttpGateway (Http), тесты — FixtureGateway (сохранённые фикстуры).
 * Адаптеры не знают о деталях сети.
 */
public interface SourceGateway {
    /** GET страницы; referer может быть null. */
    String get(String url, String referer) throws Exception;

    /** POST form-данных. */
    String postForm(String url, String body, String referer) throws Exception;
}
