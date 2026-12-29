package com.myanimeworld.app.home;

import com.myanimeworld.app.storage.PrefStore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Simple persistent home-section visibility and ordering settings. */
public final class HomeSettings {
    public static final String STORAGE_KEY = "home_sections_v1";

    private final PrefStore store;
    private final List<HomeSection> order = new ArrayList<HomeSection>();
    private final EnumSet<HomeSection> hidden = EnumSet.noneOf(HomeSection.class);

    public HomeSettings(PrefStore store) {
        if (store == null) throw new IllegalArgumentException("store is required");
        this.store = store;
        load();
    }

    public static HomeSettings load(PrefStore store) {
        return new HomeSettings(store);
    }

    public static List<HomeSection> defaultOrder() {
        return new ArrayList<HomeSection>(Arrays.asList(HomeSection.values()));
    }

    /** All sections in their current order, including hidden ones. */
    public synchronized List<HomeSection> getOrder() {
        return new ArrayList<HomeSection>(order);
    }

    /** Visible sections in their current order. */
    public synchronized List<HomeSection> getVisibleSections() {
        List<HomeSection> out = new ArrayList<HomeSection>();
        for (HomeSection section : order) {
            if (!hidden.contains(section)) out.add(section);
        }
        return out;
    }

    public synchronized boolean isSectionVisible(HomeSection section) {
        requireSection(section);
        return !hidden.contains(section);
    }

    public synchronized void setSectionVisible(HomeSection section, boolean visible) {
        requireSection(section);
        boolean wasVisible = !hidden.contains(section);
        if (wasVisible == visible) return;
        EnumSet<HomeSection> candidateHidden = hidden.clone();
        if (visible) candidateHidden.remove(section);
        else candidateHidden.add(section);
        commit(order, candidateHidden);
    }

    /** Move a section to its final zero-based index. */
    public synchronized void moveSection(HomeSection section, int index) {
        requireSection(section);
        if (index < 0 || index >= order.size()) {
            throw new IllegalArgumentException("index out of range");
        }
        List<HomeSection> candidateOrder = new ArrayList<HomeSection>(order);
        candidateOrder.remove(section);
        candidateOrder.add(index, section);
        commit(candidateOrder, hidden);
    }

    /** Replace the complete order; every section must occur exactly once. */
    public synchronized void reorder(List<HomeSection> newOrder) {
        if (newOrder == null || newOrder.size() != HomeSection.values().length) {
            throw new IllegalArgumentException("order must contain every section once");
        }
        Set<HomeSection> unique = EnumSet.noneOf(HomeSection.class);
        for (HomeSection section : newOrder) {
            if (section == null || !unique.add(section)) {
                throw new IllegalArgumentException("order contains null or duplicate section");
            }
        }
        if (!unique.containsAll(Arrays.asList(HomeSection.values()))) {
            throw new IllegalArgumentException("order must contain every section once");
        }
        commit(newOrder, hidden);
    }

    public synchronized void reset() {
        commit(defaultOrder(), EnumSet.noneOf(HomeSection.class));
    }

    private void load() {
        setDefaults();
        try {
            String raw = store.getString(STORAGE_KEY, "");
            if (raw == null || raw.trim().isEmpty()) return;
            String[] parts = raw.split("\\|", -1);
            if (parts.length != 2) throw new IllegalArgumentException("invalid home settings");
            List<HomeSection> parsedOrder = parseSections(parts[0]);
            Set<HomeSection> unique = EnumSet.noneOf(HomeSection.class);
            for (HomeSection section : parsedOrder) {
                if (!unique.add(section)) throw new IllegalArgumentException("duplicate section");
            }
            if (unique.size() != HomeSection.values().length
                    || !unique.containsAll(Arrays.asList(HomeSection.values()))) {
                throw new IllegalArgumentException("incomplete section order");
            }
            Set<HomeSection> parsedHidden = EnumSet.noneOf(HomeSection.class);
            for (HomeSection section : parseSections(parts[1])) {
                if (!parsedHidden.add(section)) throw new IllegalArgumentException("duplicate hidden section");
            }
            order.clear();
            order.addAll(parsedOrder);
            hidden.clear();
            hidden.addAll(parsedHidden);
        } catch (Exception ignored) {
            // Corrupt or incompatible values fail closed to a usable default.
            setDefaults();
        }
    }

    private void setDefaults() {
        order.clear();
        order.addAll(defaultOrder());
        hidden.clear();
    }

    private void commit(List<HomeSection> newOrder, EnumSet<HomeSection> newHidden) {
        // Copy before assignment: newOrder may be the current order instance.
        List<HomeSection> committedOrder = new ArrayList<HomeSection>(newOrder);
        EnumSet<HomeSection> committedHidden = newHidden.clone();
        String encoded = join(committedOrder) + "|" + join(committedHidden);
        boolean committed = store.edit().putString(STORAGE_KEY, encoded).commit();
        if (!committed) throw new IllegalStateException("Could not save home settings");
        order.clear();
        order.addAll(committedOrder);
        hidden.clear();
        hidden.addAll(committedHidden);
    }

    private static String join(Iterable<HomeSection> sections) {
        StringBuilder out = new StringBuilder();
        for (HomeSection section : sections) {
            if (out.length() > 0) out.append(',');
            out.append(section.name());
        }
        return out.toString();
    }

    private static List<HomeSection> parseSections(String value) {
        List<HomeSection> out = new ArrayList<HomeSection>();
        if (value.isEmpty()) return out;
        String[] tokens = value.split(",", -1);
        for (String token : tokens) {
            if (token.isEmpty()) throw new IllegalArgumentException("empty section");
            out.add(HomeSection.valueOf(token));
        }
        return out;
    }

    private static void requireSection(HomeSection section) {
        if (section == null) throw new IllegalArgumentException("section is required");
    }
}
