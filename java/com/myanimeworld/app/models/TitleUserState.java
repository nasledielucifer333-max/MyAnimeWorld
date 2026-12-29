package com.myanimeworld.app.models;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/**
 * Пользовательское состояние на уровне произведения (ОБЩЕЕ состояние, уровень 1).
 * Привязано к TitleId, НЕ к URL источника.
 *
 * Правила конфликтов (дизайн 1.5) — НЕ молчаливый выбор max/newest:
 *  - favorite: ИЛИ; addedTs = min(nonzero); updatedTs = max; lastWatchTs = max
 *  - watchStatus/rating: если значения совпадают или одно пустое/нуль — выбирается
 *    непустое без конфликта; если ОBA непустые и РАЗЛИЧАЮТЬСЯ — результат получает
 *    conflict=true, оба значения сохраняются в candidates, а оба исходных состояния
 *    остаются в MergeResult для ручного выбора.
 *  - posMs/durMs НЕ вычисляются канонически: per-source прогресс живёт в
 *    EpisodeUserState (sourceEntryId+sid). Поля lastPositionMs/lastDurationMs/
 *    lastEpisodeId — legacy projection, НЕ участвуют в merge.
 */
public class TitleUserState {
    public String titleId = "";
    public boolean inLibrary = false;
    public boolean favorite = false;
    public String watchStatus = "";          // "" = без статуса (совместимо с Models.WatchStatus)
    public int rating = 0;                   // 0 = нет оценки, 1..10
    public List<String> watchedEpisodeIds = new ArrayList<String>();
    public long addedTs = 0;
    public long updatedTs = 0;
    public long lastWatchTs = 0;

    /** true — требуется РУЧНОЕ разрешение конфликта статусов/оценок (дизайн 1.5). */
    public boolean conflict = false;
    /** Какие поля в конфликте: "watchStatus", "rating". */
    public List<String> conflictFields = new ArrayList<String>();
    /** Оба (все) значения watchStatus, сохранённые при конфликте. */
    public List<String> watchStatusCandidates = new ArrayList<String>();
    /** Оба (все) ненулевые значения rating, сохранённые при конфликте. */
    public List<Integer> ratingCandidates = new ArrayList<Integer>();

    // Legacy projection (не канонический прогресс; per-source прогресс — в EpisodeUserState).
    public String lastEpisodeId = "";
    public long lastPositionMs = 0;
    public long lastDurationMs = 0;

    public TitleUserState() {}

    public TitleUserState(String titleId) { this.titleId = titleId; }

    /** Результат слияния:merged состояние + оба исходных состояния + флаг конфликта. */
    public static final class MergeResult {
        public TitleUserState merged;
        public boolean conflict;
        public TitleUserState originalA;
        public TitleUserState originalB;
    }

    /**
     * Детерминированное слияние двух состояний одного тайтла (дизайн 1.5).
     * При конфликте watchStatus/rating НЕ выбирается max/newest: conflict=true,
     * оба значения сохраняются в candidates, оба originals — в результате.
     */
    public static MergeResult mergeDeterministic(TitleUserState a, TitleUserState b) {
        if (a == null && b == null) throw new IllegalArgumentException("merge of two null states");
        if (a == null) {
            MergeResult r = new MergeResult();
            r.merged = copyOf(b); r.originalA = null; r.originalB = copyOf(b);
            return r;
        }
        if (b == null) {
            MergeResult r = new MergeResult();
            r.merged = copyOf(a); r.originalA = copyOf(a); r.originalB = null;
            return r;
        }
        if (!a.titleId.equals(b.titleId)) {
            throw new IllegalArgumentException("merge только для одного titleId: "
                    + a.titleId + " vs " + b.titleId);
        }
        MergeResult res = new MergeResult();
        res.originalA = copyOf(a);
        res.originalB = copyOf(b);

        TitleUserState out = new TitleUserState(a.titleId);
        out.inLibrary = a.inLibrary || b.inLibrary;
        out.favorite = a.favorite || b.favorite;
        out.addedTs = minPositive(a.addedTs, b.addedTs);
        out.updatedTs = Math.max(a.updatedTs, b.updatedTs);
        out.lastWatchTs = Math.max(a.lastWatchTs, b.lastWatchTs);
        // watched: union только для подтверждённых canonical episode link (в I.1 — union).
        TreeSet<String> watched = new TreeSet<String>();
        watched.addAll(a.watchedEpisodeIds);
        watched.addAll(b.watchedEpisodeIds);
        out.watchedEpisodeIds.addAll(watched);
        // Каноническая позиция НЕ вычисляется (дизайн 1.5): lastPositionMs/lastDurationMs/
        // lastEpisodeId остаются пустыми — per-source прогресс в EpisodeUserState.

        // watchStatus
        String va = a.watchStatus == null ? "" : a.watchStatus;
        String vb = b.watchStatus == null ? "" : b.watchStatus;
        if (va.equals(vb) || va.isEmpty() || vb.isEmpty()) {
            out.watchStatus = va.isEmpty() ? vb : va;
        } else {
            out.conflict = true;
            out.conflictFields.add("watchStatus");
            TreeSet<String> cands = new TreeSet<String>();
            cands.add(va); cands.add(vb);
            out.watchStatusCandidates.addAll(cands);
            out.watchStatus = ""; // не выбрано молча — требуется ручное разрешение
        }

        // rating
        if (a.rating == b.rating || a.rating == 0 || b.rating == 0) {
            out.rating = Math.max(a.rating, b.rating);
        } else {
            out.conflict = true;
            out.conflictFields.add("rating");
            TreeSet<Integer> cands = new TreeSet<Integer>();
            cands.add(a.rating); cands.add(b.rating);
            out.ratingCandidates.addAll(cands);
            out.rating = 0; // не выбрано молча — требуется ручное разрешение
        }
        // конфликт уже мог быть унаследован от исходных состояний
        if (a.conflict || b.conflict) {
            out.conflict = true;
            for (String f : a.conflictFields) if (!out.conflictFields.contains(f)) out.conflictFields.add(f);
            for (String f : b.conflictFields) if (!out.conflictFields.contains(f)) out.conflictFields.add(f);
            out.watchStatusCandidates.addAll(a.watchStatusCandidates);
            out.watchStatusCandidates.addAll(b.watchStatusCandidates);
            out.ratingCandidates.addAll(a.ratingCandidates);
            out.ratingCandidates.addAll(b.ratingCandidates);
            dedupe(out.watchStatusCandidates);
            dedupeInt(out.ratingCandidates);
        }

        res.merged = out;
        res.conflict = out.conflict;
        return res;
    }

    /**
     * Ручное разрешение конфликта (дизайн 1.5).
     * Поле можно изменить ТОЛЬКО если оно находится в conflictFields, и ТОЛЬКО
     * значением из сохранённых кандидатов. Попытка установить произвольное
     * значение для поля без конфликта (или значение вне кандидатов) отклоняется.
     * Разрешение частичное: conflict остаётся true, пока не разрешены все поля
     * из conflictFields.
     */
    public void resolveConflict(String chosenWatchStatus, int chosenRating) {
        boolean wantsStatus = chosenWatchStatus != null && !chosenWatchStatus.isEmpty();
        boolean wantsRating = chosenRating > 0;
        if (wantsStatus && !conflictFields.contains("watchStatus")) {
            throw new IllegalArgumentException(
                    "watchStatus is not in conflictFields; refusing to set arbitrary value");
        }
        if (wantsRating && !conflictFields.contains("rating")) {
            throw new IllegalArgumentException(
                    "rating is not in conflictFields; refusing to set arbitrary value");
        }
        if (wantsStatus) {
            if (!watchStatusCandidates.contains(chosenWatchStatus)) {
                throw new IllegalArgumentException("chosen watchStatus not among candidates");
            }
            watchStatus = chosenWatchStatus;
            conflictFields.remove("watchStatus");
            watchStatusCandidates.clear();
        }
        if (wantsRating) {
            if (!ratingCandidates.contains(chosenRating)) {
                throw new IllegalArgumentException("chosen rating not among candidates");
            }
            rating = chosenRating;
            conflictFields.remove("rating");
            ratingCandidates.clear();
        }
        if (conflictFields.isEmpty()) {
            conflict = false;
            watchStatusCandidates.clear();
            ratingCandidates.clear();
        }
        // иначе conflict остаётся true для ещё не разрешённых полей
    }

    private static void dedupe(List<String> l) {
        TreeSet<String> s = new TreeSet<String>(l);
        l.clear(); l.addAll(s);
    }

    private static void dedupeInt(List<Integer> l) {
        TreeSet<Integer> s = new TreeSet<Integer>(l);
        l.clear(); l.addAll(s);
    }

    private static long minPositive(long x, long y) {
        if (x <= 0) return y;
        if (y <= 0) return x;
        return Math.min(x, y);
    }

    public static TitleUserState copyOf(TitleUserState o) {
        if (o == null) return new TitleUserState();
        TitleUserState c = new TitleUserState(o.titleId);
        c.inLibrary = o.inLibrary;
        c.favorite = o.favorite;
        c.watchStatus = o.watchStatus;
        c.rating = o.rating;
        c.watchedEpisodeIds.addAll(o.watchedEpisodeIds);
        c.addedTs = o.addedTs;
        c.updatedTs = o.updatedTs;
        c.lastWatchTs = o.lastWatchTs;
        c.conflict = o.conflict;
        c.conflictFields.addAll(o.conflictFields);
        c.watchStatusCandidates.addAll(o.watchStatusCandidates);
        c.ratingCandidates.addAll(o.ratingCandidates);
        c.lastEpisodeId = o.lastEpisodeId;
        c.lastPositionMs = o.lastPositionMs;
        c.lastDurationMs = o.lastDurationMs;
        return c;
    }

    public boolean isEmpty() {
        return !inLibrary && !favorite && watchStatus.isEmpty() && rating == 0
                && watchedEpisodeIds.isEmpty() && lastPositionMs == 0 && !conflict;
    }

    public List<String> sortedWatchedEpisodeIds() {
        List<String> l = new ArrayList<String>(watchedEpisodeIds);
        Collections.sort(l);
        return l;
    }
}
