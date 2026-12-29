package com.myanimeworld.app;

import com.myanimeworld.app.ui.Theme;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;

import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.storage.PrefStore;
import com.myanimeworld.app.sync.ProgressSynchronizer;

/** Explicit UI for resolving a watched conflict without choosing a source automatically. */
public final class ConflictDialog {
    private ConflictDialog() {}

    public static void show(final Activity activity, final PrefStore store,
                            final StoreFacade.ConflictInfo info, final Runnable onResolved) {
        if (activity == null || store == null || info == null || info.progress == null
                || !info.progress.conflict || !info.progress.conflictFields.contains("watched")) return;
        int watched = 0;
        int unwatched = 0;
        StringBuilder candidates = new StringBuilder();
        for (EpisodeUserState state : info.progress.conflictStates) {
            if (state.watched) watched++; else unwatched++;
            if (candidates.length() > 0) candidates.append('\n');
            candidates.append(state.sourceEntryId).append('/').append(state.sid)
                    .append(": ").append(state.watched ? "watched" : "unwatched");
        }
        String message = safe(info.title) + "\n" + safe(info.episodeLabel)
                + "\n\nЕсть watched и unwatched состояния источников ("
                + watched + " / " + unwatched + "). Выберите общий статус."
                + "\nПозиции и длительность источников не изменятся."
                + (candidates.length() > 0 ? "\n\n" + candidates : "");
        Theme.dialogBuilder(activity)
                .setTitle("Разрешить конфликт просмотра")
                .setMessage(message)
                .setPositiveButton("Просмотрено", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        resolve(activity, store, info, true, onResolved);
                    }
                })
                .setNegativeButton("Непросмотрено", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        resolve(activity, store, info, false, onResolved);
                    }
                })
                .setNeutralButton("Отмена", null)
                .show();
    }

    private static void resolve(Activity activity, PrefStore store, StoreFacade.ConflictInfo info,
                                final boolean watched, Runnable onResolved) {
        try {
            ProgressSynchronizer.resolveWatchedConflict(store, info.titleId, info.episodeId, watched);
            Ui.toast(activity, watched ? "Общий статус: просмотрено" : "Общий статус: непросмотрено");
            if (onResolved != null) onResolved.run();
        } catch (Exception e) {
            Ui.toast(activity, "Не удалось разрешить конфликт: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private static String safe(String value) {
        return value == null || value.isEmpty() ? "Аниме" : value;
    }
}
