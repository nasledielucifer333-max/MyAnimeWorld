package com.myanimeworld.app;

import android.app.Application;
import android.util.Log;

import com.myanimeworld.app.storage.SharedPreferencesPrefStore;
import com.myanimeworld.app.sync.ProgressSynchronizer;
import com.myanimeworld.app.ui.Theme;

import java.util.concurrent.CountDownLatch;

public class App extends Application {
    private static final String TAG = "MawColdStart";
    private static final CountDownLatch INITIALIZATION_DONE = new CountDownLatch(1);
    private static volatile Throwable initializationFailure;

    @Override
    public void onCreate() {
        super.onCreate();
        // Restore the saved visual theme before any Activity or Service draws UI.
        Theme.init(this);
        // Receivers and services can start the process without MainActivity.
        // Keep preferences available immediately; all heavier work stays off the main thread.
        Store.init(this);
        Thread initializationThread = new Thread(new Runnable() {
            @Override public void run() { initialize(); }
        }, "maw-app-init");
        initializationThread.setDaemon(true);
        initializationThread.start();
    }

    private void initialize() {
        try {
            Store.init(this);
            // Single-writer first-launch rollout: finish staged migration before UI/schedulers start.
            SharedPreferencesPrefStore prefStore = new SharedPreferencesPrefStore(
                    getSharedPreferences("maw_prefs", MODE_PRIVATE));
            RolloutManager.start(prefStore);
            ProgressSynchronizer.start(prefStore);
            Repo.init(this);
            ImageLoader.init(this);
            ReleaseScheduler.ensureScheduled(this);
            ReleaseChecker.maybeAutoCheck(this);
        } catch (Throwable t) {
            initializationFailure = t;
            Log.e(TAG, "Application initialization failed", t);
        } finally {
            INITIALIZATION_DONE.countDown();
        }
    }

    /** Wait from a background thread; never call this on the main thread. */
    static void awaitInitialization() throws InterruptedException {
        INITIALIZATION_DONE.await();
        Throwable failure = initializationFailure;
        if (failure != null) throw new IllegalStateException("Application initialization failed", failure);
    }
}
