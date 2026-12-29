package com.myanimeworld.app.schedule;

import com.myanimeworld.app.Models;
import com.myanimeworld.app.ReleaseCheckPolicy;
import com.myanimeworld.app.ReleaseLogic;
import com.myanimeworld.app.Store;
import com.myanimeworld.app.adapter.HttpGateway;
import com.myanimeworld.app.adapter.SourceRegistry;
import com.myanimeworld.app.storage.PrefStore;

import org.json.JSONArray;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Personal schedule policy built on top of the existing library and release
 * notification state.
 *
 * <p>This class deliberately does not post notifications, schedule jobs, alter
 * release baselines, or mark release events as seen. Those remain the
 * responsibility of {@code ReleaseChecker}/{@code ReleaseScheduler}. The
 * notification gateway exposes only the existing global switch, per-title mute
 * switch, adapter capability and seen-event ids. The only write operation is an
 * explicit per-title mute preference change.</p>
 *
 * <p>The core is plain Java. Android code can create it with
 * {@link #fromStore(PrefStore)} using a {@code SharedPreferencesPrefStore} over
 * the existing {@code maw_prefs} file.</p>
 */
public final class PersonalSchedule {
    public static final String KEY_INCLUDED_STATUSES = "personal_schedule_included_statuses_v1";
    public static final String KEY_ONLY_LIBRARY = "personal_schedule_only_library_v1";

    private static final String DEFAULT_SOURCE = "animakima";

    /** Library boundary; the Android implementation delegates to Store.library(). */
    public interface LibraryGateway {
        List<Models.LibraryEntry> load() throws Exception;
    }

    /**
     * Read-only view of the existing notification system, plus an explicit
     * per-title mute preference write. There is intentionally no post/mark-seen
     * method here: doing so could suppress ReleaseChecker's own retry logic.
     */
    public interface NotificationGateway {
        boolean globalEnabled();
        boolean isMuted(String titleUrl);
        void setMuted(String titleUrl, boolean muted);
        boolean supportsReleaseCheck(Models.LibraryEntry entry);
        List<String> seenReleaseEvents();
    }

    public enum NotificationDecision {
        ELIGIBLE,
        NOT_IN_LIBRARY,
        STATUS_DISABLED,
        GLOBAL_DISABLED,
        MUTED,
        UNSUPPORTED_SOURCE,
        NO_EVENT,
        DUPLICATE
    }

    /** One schedule row enriched with its library and notification state. */
    public static final class PersonalItem {
        public final ScheduleItem item;
        public final Models.LibraryEntry libraryEntry;
        public final String watchStatus;
        public final boolean notificationsEnabled;
        public final boolean episodeWatched;

        PersonalItem(ScheduleItem item, Models.LibraryEntry libraryEntry, String watchStatus,
                     boolean notificationsEnabled, boolean episodeWatched) {
            this.item = item;
            this.libraryEntry = libraryEntry;
            this.watchStatus = watchStatus;
            this.notificationsEnabled = notificationsEnabled;
            this.episodeWatched = episodeWatched;
        }

        /** Canonical library URL when available, otherwise the schedule URL. */
        public String titleUrl() {
            if (libraryEntry != null && !value(libraryEntry.url).trim().isEmpty()) {
                return libraryEntry.url;
            }
            return first(item.titleUrl, item.sourceUrl, item.sourceEntryId);
        }
    }

    private final LibraryGateway libraryGateway;
    private final NotificationGateway notificationGateway;
    private final PrefStore preferences;
    private Set<String> includedStatuses;
    private boolean onlyLibrary;

    public PersonalSchedule(LibraryGateway libraryGateway,
                            NotificationGateway notificationGateway,
                            PrefStore preferences) {
        if (libraryGateway == null) throw new IllegalArgumentException("libraryGateway is required");
        if (notificationGateway == null) throw new IllegalArgumentException("notificationGateway is required");
        if (preferences == null) throw new IllegalArgumentException("preferences is required");
        this.libraryGateway = libraryGateway;
        this.notificationGateway = notificationGateway;
        this.preferences = preferences;
        reloadPreferences();
    }

    /**
     * Creates the app adapter without changing any notification implementation.
     * The supplied PrefStore must point at the existing maw_prefs SharedPreferences.
     */
    public static PersonalSchedule fromStore(PrefStore preferences) {
        return new PersonalSchedule(new StoreLibraryGateway(), new StoreNotificationGateway(), preferences);
    }

    public synchronized Set<String> includedStatuses() {
        return Collections.unmodifiableSet(new LinkedHashSet<String>(includedStatuses));
    }

    public synchronized boolean onlyLibrary() { return onlyLibrary; }

    public synchronized void reloadPreferences() {
        includedStatuses = readStatuses(preferences.getString(KEY_INCLUDED_STATUSES, ""));
        onlyLibrary = preferences.getBoolean(KEY_ONLY_LIBRARY, true);
    }

    public void setIncludedStatuses(Collection<String> statuses) {
        if (statuses == null) throw new IllegalArgumentException("statuses is required");
        Set<String> normalized = new LinkedHashSet<String>();
        Set<String> allowed = allowedStatuses();
        for (String status : statuses) {
            String value = value(status);
            if (!allowed.contains(value)) {
                throw new IllegalArgumentException("unknown watch status: " + status);
            }
            normalized.add(value);
        }
        JSONArray array = new JSONArray();
        for (String status : normalized) array.put(status);
        synchronized (this) {
            if (!preferences.edit().putString(KEY_INCLUDED_STATUSES, array.toString()).commit()) {
                throw new IllegalStateException("Could not save personal schedule statuses");
            }
            includedStatuses = normalized;
        }
    }

    public void setOnlyLibrary(boolean value) {
        synchronized (this) {
            if (!preferences.edit().putBoolean(KEY_ONLY_LIBRARY, value).commit()) {
                throw new IllegalStateException("Could not save personal schedule preference");
            }
            onlyLibrary = value;
        }
    }

    /** Returns a fresh library snapshot; no cached library entries are retained. */
    public List<Models.LibraryEntry> library() throws Exception {
        List<Models.LibraryEntry> values = libraryGateway.load();
        return values == null
                ? new ArrayList<Models.LibraryEntry>()
                : new ArrayList<Models.LibraryEntry>(values);
    }

    /**
     * Filters schedule rows to the user's library and configured watch statuses.
     * Muted rows remain visible, but their notification flag is false.
     */
    public List<PersonalItem> personalItems(List<ScheduleItem> schedule) throws Exception {
        Set<String> statuses = includedStatuses();
        boolean libraryOnly = onlyLibrary();
        TitleIndex index = new TitleIndex(library());
        List<PersonalItem> out = new ArrayList<PersonalItem>();
        if (schedule == null) return out;
        for (ScheduleItem item : schedule) {
            if (item == null) continue;
            Models.LibraryEntry entry = index.find(item);
            if (entry == null && libraryOnly) continue;
            String status = entry == null ? Models.WatchStatus.NONE : normalizeStatus(entry.watchStatus);
            if (entry != null && !statuses.contains(status)) continue;
            boolean watched = isEpisodeWatched(entry, item);
            boolean notifications = entry != null && notificationEnabled(entry);
            out.add(new PersonalItem(item.copy(), entry, status, notifications, watched));
        }
        return out;
    }

    /** Convenience projection for callers that only need schedule items. */
    public List<ScheduleItem> filter(List<ScheduleItem> schedule) throws Exception {
        List<PersonalItem> personal = personalItems(schedule);
        List<ScheduleItem> out = new ArrayList<ScheduleItem>(personal.size());
        for (PersonalItem item : personal) out.add(item.item);
        return out;
    }

    public Models.LibraryEntry findLibraryEntry(ScheduleItem item) throws Exception {
        if (item == null) return null;
        return new TitleIndex(library()).find(item);
    }

    public Models.LibraryEntry findLibraryEntry(String titleUrl) throws Exception {
        return new TitleIndex(library()).find(titleUrl, "");
    }

    /** Exact watched Sid/index only; lastEpIndex alone means opened, not watched. */
    public boolean isEpisodeWatched(PersonalItem personal) {
        return personal != null && isEpisodeWatched(personal.libraryEntry, personal.item);
    }

    public boolean isEpisodeWatched(String titleUrl, ScheduleItem item) throws Exception {
        return isEpisodeWatched(findLibraryEntry(titleUrl), item);
    }

    public boolean isEpisodeWatched(Models.LibraryEntry entry, ScheduleItem item) {
        if (entry == null || item == null) return false;
        String sid = first(item.episodeSid, item.sourceEpisodeSid);
        if (!sid.isEmpty() && entry.watchedSids != null && entry.watchedSids.contains(sid)) return true;
        if (item.episodeNumber != null && item.episodeNumber > 0 && entry.watchedIdx != null
                && entry.watchedIdx.contains(Integer.valueOf(item.episodeNumber - 1))) return true;
        return false;
    }

    /** Current notification eligibility, including the existing adapter capability. */
    public boolean notificationsEnabled(PersonalItem personal) {
        return personal != null && notificationEnabled(personal.libraryEntry);
    }

    private boolean notificationEnabled(Models.LibraryEntry entry) {
        if (entry == null || value(entry.url).trim().isEmpty()) return false;
        if (!Models.WatchStatus.WATCHING.equals(normalizeStatus(entry.watchStatus))) return false;
        if (!notificationGateway.globalEnabled()) return false;
        if (notificationGateway.isMuted(entry.url)) return false;
        return notificationGateway.supportsReleaseCheck(entry);
    }

    /**
     * Evaluates an existing ReleaseLogic event without changing any state.
     * A positive result means the existing checker may consider it; it does not
     * reserve or post the notification.
     */
    public NotificationDecision evaluate(PersonalItem personal, ReleaseLogic.Event event) {
        if (personal == null || personal.libraryEntry == null
                || value(personal.libraryEntry.url).trim().isEmpty()) {
            return NotificationDecision.NOT_IN_LIBRARY;
        }
        Models.LibraryEntry entry = personal.libraryEntry;
        if (!Models.WatchStatus.WATCHING.equals(normalizeStatus(entry.watchStatus))) {
            return NotificationDecision.STATUS_DISABLED;
        }
        if (!notificationGateway.globalEnabled()) return NotificationDecision.GLOBAL_DISABLED;
        if (notificationGateway.isMuted(entry.url)) return NotificationDecision.MUTED;
        if (!notificationGateway.supportsReleaseCheck(entry)) {
            return NotificationDecision.UNSUPPORTED_SOURCE;
        }
        if (event == null || !event.notify) return NotificationDecision.NO_EVENT;
        if (isDuplicate(entry.url, event)) return NotificationDecision.DUPLICATE;
        return NotificationDecision.ELIGIBLE;
    }

    public boolean shouldNotify(PersonalItem personal, ReleaseLogic.Event event) {
        return evaluate(personal, event) == NotificationDecision.ELIGIBLE;
    }

    /** Uses the exact event id format already stored by ReleaseChecker. */
    public boolean isDuplicate(String titleUrl, ReleaseLogic.Event event) {
        if (event == null || value(titleUrl).trim().isEmpty()) return false;
        String id = eventId(titleUrl, event);
        List<String> seen = notificationGateway.seenReleaseEvents();
        return seen != null && new HashSet<String>(seen).contains(id);
    }

    public static String eventId(String titleUrl, ReleaseLogic.Event event) {
        return value(titleUrl) + "|" + (event == null ? "" : value(event.key));
    }

    /** Changes only the existing per-title mute preference. */
    public void setTitleNotifications(String titleUrl, boolean enabled) {
        if (value(titleUrl).trim().isEmpty()) {
            throw new IllegalArgumentException("titleUrl is required");
        }
        notificationGateway.setMuted(titleUrl, !enabled);
    }

    public void setTitleNotifications(PersonalItem personal, boolean enabled) {
        if (personal == null || personal.libraryEntry == null) {
            throw new IllegalArgumentException("library personal item is required");
        }
        setTitleNotifications(personal.titleUrl(), enabled);
    }

    private static Set<String> allowedStatuses() {
        Set<String> out = new HashSet<String>();
        Collections.addAll(out, Models.WatchStatus.values());
        return out;
    }

    private static Set<String> defaultStatuses() {
        Set<String> out = new LinkedHashSet<String>();
        out.add(Models.WatchStatus.WATCHING);
        out.add(Models.WatchStatus.PLANNED);
        out.add(Models.WatchStatus.ON_HOLD);
        return out;
    }

    private static Set<String> readStatuses(String raw) {
        if (raw == null || raw.trim().isEmpty()) return defaultStatuses();
        try {
            JSONArray array = new JSONArray(raw);
            Set<String> out = new LinkedHashSet<String>();
            Set<String> allowed = allowedStatuses();
            for (int i = 0; i < array.length(); i++) {
                Object value = array.opt(i);
                if (!(value instanceof String) || !allowed.contains((String) value)) {
                    return defaultStatuses();
                }
                out.add((String) value);
            }
            return out;
        } catch (Exception ignored) {
            return defaultStatuses();
        }
    }

    private static String normalizeStatus(String status) {
        String value = value(status);
        return allowedStatuses().contains(value) ? value : Models.WatchStatus.NONE;
    }

    private static final class TitleIndex {
        private final Map<String, List<Models.LibraryEntry>> byKey =
                new LinkedHashMap<String, List<Models.LibraryEntry>>();
        private final Map<String, List<Models.LibraryEntry>> byRawUrl =
                new LinkedHashMap<String, List<Models.LibraryEntry>>();

        TitleIndex(List<Models.LibraryEntry> entries) {
            if (entries == null) return;
            for (Models.LibraryEntry entry : entries) {
                if (entry == null || value(entry.url).trim().isEmpty()) continue;
                add(byRawUrl, value(entry.url), entry);
                add(byKey, key(entry.url, entry.source), entry);
            }
        }

        private static void add(Map<String, List<Models.LibraryEntry>> map, String key,
                                Models.LibraryEntry entry) {
            if (key == null || key.isEmpty()) return;
            List<Models.LibraryEntry> list = map.get(key);
            if (list == null) {
                list = new ArrayList<Models.LibraryEntry>();
                map.put(key, list);
            }
            if (!list.contains(entry)) list.add(entry);
        }

        Models.LibraryEntry find(ScheduleItem item) {
            if (item == null) return null;
            return find(first(item.titleUrl, item.sourceUrl, item.sourceEntryId), item.sourceId);
        }

        Models.LibraryEntry find(String url, String sourceId) {
            if (value(url).trim().isEmpty()) return null;
            Models.LibraryEntry exact = unique(byRawUrl.get(value(url)));
            if (exact != null) return exact;
            return unique(byKey.get(key(url, sourceId)));
        }

        private static Models.LibraryEntry unique(List<Models.LibraryEntry> values) {
            return values == null || values.size() != 1 ? null : values.get(0);
        }
    }

    private static String key(String url, String sourceId) {
        String path = pathOf(url);
        if (path.isEmpty()) return "";
        return sourceOf(url, sourceId) + "|" + path;
    }

    private static String sourceOf(String url, String sourceId) {
        String source = value(sourceId).trim();
        if (!source.isEmpty() && !"all".equals(source)) return source;
        String host = hostOf(url);
        if (host.contains("animego")) return "animego";
        if (host.contains("animefox")) return "animefox";
        return DEFAULT_SOURCE;
    }

    private static String pathOf(String raw) {
        String url = value(raw).trim();
        if (url.isEmpty()) return "";
        if (url.startsWith("//")) url = "https:" + url;
        String path = "";
        try {
            path = new URI(url).getPath();
        } catch (Exception ignored) {
            int query = url.indexOf('?');
            int fragment = url.indexOf('#');
            int end = url.length();
            if (query >= 0) end = Math.min(end, query);
            if (fragment >= 0) end = Math.min(end, fragment);
            path = url.substring(0, end);
            int scheme = path.indexOf("://");
            if (scheme >= 0) {
                int slash = path.indexOf('/', scheme + 3);
                path = slash >= 0 ? path.substring(slash) : "/";
            }
        }
        if (path == null || path.isEmpty()) path = "/";
        if (!path.startsWith("/")) path = "/" + path;
        while (path.length() > 1 && path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path;
    }

    private static String hostOf(String url) {
        String value = value(url).toLowerCase(java.util.Locale.US);
        int scheme = value.indexOf("://");
        if (scheme < 0) return "";
        String rest = value.substring(scheme + 3);
        int slash = rest.indexOf('/');
        String host = slash < 0 ? rest : rest.substring(0, slash);
        int colon = host.indexOf(':');
        if (colon >= 0) host = host.substring(0, colon);
        if (host.startsWith("www.")) host = host.substring(4);
        return host;
    }

    private static String first(String... values) {
        for (String value : values) if (!value(value).isEmpty()) return value;
        return "";
    }

    private static String value(String value) { return value == null ? "" : value; }

    /** Store adapter: all notification state remains owned by Store/ReleaseChecker. */
    private static final class StoreLibraryGateway implements LibraryGateway {
        @Override public List<Models.LibraryEntry> load() { return Store.library(); }
    }

    private static final class StoreNotificationGateway implements NotificationGateway {
        private final SourceRegistry registry = SourceRegistry.createDefault(new HttpGateway());

        @Override public boolean globalEnabled() { return Store.newEpisodeNotifications(); }

        @Override public boolean isMuted(String titleUrl) { return Store.isNotifyMuted(titleUrl); }

        @Override public void setMuted(String titleUrl, boolean muted) {
            Store.setNotifyMuted(titleUrl, muted);
        }

        @Override public boolean supportsReleaseCheck(Models.LibraryEntry entry) {
            return ReleaseCheckPolicy.supports(registry, entry);
        }

        @Override public List<String> seenReleaseEvents() { return Store.seenReleaseEvents(); }
    }
}
