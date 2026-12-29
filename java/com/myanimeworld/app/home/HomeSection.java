package com.myanimeworld.app.home;

/** Personal sections that can be shown, hidden and reordered on the home screen. */
public enum HomeSection {
    CONTINUE_WATCHING("Продолжить просмотр"),
    NEW_EPISODES("Новые серии"),
    LIBRARY("Моя библиотека"),
    RECOMMENDATIONS("Рекомендации для вас"),
    RECENT_WATCHED("Недавно просмотренное");

    private final String label;

    HomeSection(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
