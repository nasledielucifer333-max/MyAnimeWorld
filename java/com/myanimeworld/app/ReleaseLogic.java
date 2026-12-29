package com.myanimeworld.app;

/** Pure comparison logic for new-episode detection (no Android imports, so it can be checked with plain javac). */
public final class ReleaseLogic {
    private ReleaseLogic() {}

    public static final class Prev {
        public int avail = 0;
        public String latestSid = "";
        public String latestLabel = "";
    }

    public static final class Event {
        public String key = "";      // identifies the release state (latest episode id or available count)
        public String message = "";  // human-readable text for the notification
        public int added = 0;
        public boolean notify = false; // false for baseline / no growth
    }

    public static Prev prev(int avail, String latestSid, String latestLabel) {
        Prev p = new Prev();
        p.avail = avail;
        p.latestSid = latestSid == null ? "" : latestSid;
        p.latestLabel = latestLabel == null ? "" : latestLabel;
        return p;
    }

    /**
     * Compare the previous baseline with the freshly parsed episode list (ascending order, latest episode is last).
     * First observation (prev == null) never notifies; only a growth of the available episode count does.
     */
    public static Event evaluate(Prev prev, int avail, String latestSid, String latestLabel) {
        Event ev = new Event();
        latestSid = latestSid == null ? "" : latestSid;
        latestLabel = latestLabel == null ? "" : latestLabel;
        ev.key = latestSid.isEmpty() ? ("avail:" + avail) : ("sid:" + latestSid);
        if (prev == null || avail <= 0) {
            ev.added = 0;
            ev.notify = false;
            return ev;
        }
        // a zero baseline means the source had no published episodes at the previous check; growth notifies
        int added = avail - prev.avail;
        if (added <= 0) {
            ev.added = 0;
            ev.notify = false;
            return ev;
        }
        ev.added = added;
        ev.notify = true;
        if (added == 1) {
            ev.message = latestLabel.isEmpty()
                    ? ("Вышел новый эпизод (всего " + avail + ")")
                    : ("Вышел новый эпизод: " + latestLabel);
        } else {
            ev.message = "Вышли новые серии: +" + added + " (всего " + avail + ")";
        }
        return ev;
    }
}
