package com.myanimeworld.app.adapter;

import java.util.List;

/**
 * Единый интерфейс адаптера источника. Адаптер преобразует данные своего
 * источника в модель I.1 (SourceTitleSnapshot) и НЕ принимает решений
 * об объединении тайтлов (это I.5 matching service).
 *
 * Ошибки:AdapterException — сбой адаптера (сеть/разбор). API-отказ источника
 * (success=false) возвращается как данные в PlayerRef, не как исключение.
 */
public interface SourceAdapter {
    String sourceId();

    SourceCapabilities capabilities();

    /** Страница тайтла -> один или несколько snapshots (разные sectionKey для сезонных блоков). */
    List<SourceTitleSnapshot> loadTitle(String url) throws AdapterException;

    List<SourceTitleSnapshot> search(String query) throws AdapterException;

    /** section — путь раздела каталога на источнике (может быть пустым -> дефолт источника). */
    List<SourceTitleSnapshot> catalog(String section, int page) throws AdapterException;

    /** ref — идентификатор тайтла на источнике (sourceKey или URL страницы). */
    PlayerRef player(String ref, String sid) throws AdapterException;

    /** Прямая ссылка на скачивание; если источник её не поддерживает — AdapterException. */
    String downloadLink(String ref, String sid) throws AdapterException;
}
