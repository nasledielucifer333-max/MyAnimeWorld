package com.myanimeworld.app.storage;

import java.util.HashMap;
import java.util.Map;

/**
 * In-memory реализация PrefStore для unit-тестов миграции.
 * Поддерживает симуляцию сбоя commit() (failNextCommits) для проверки
 * восстановления после прерывания во время фиксации.
 */
public final class InMemoryPrefStore implements PrefStore {
    private final Map<String, Object> map = new HashMap<String, Object>();
    private int failNextCommits = 0;

    public synchronized void setFailNextCommits(int n) { failNextCommits = n; }

    public synchronized int commitCount() { return commitCount; }
    private int commitCount = 0;

    @Override public synchronized String getString(String key, String def) {
        Object v = map.get(key);
        return v instanceof String ? (String) v : def;
    }

    @Override public synchronized long getLong(String key, long def) {
        Object v = map.get(key);
        return v instanceof Number ? ((Number) v).longValue() : def;
    }

    @Override public synchronized boolean getBoolean(String key, boolean def) {
        Object v = map.get(key);
        return v instanceof Boolean ? (Boolean) v : def;
    }

    @Override public synchronized boolean contains(String key) {
        return map.containsKey(key);
    }

    /** Прямая установка сырого значения (для подготовки тестовых данных). */
    public synchronized void putRaw(String key, String value) {
        map.put(key, value);
    }

    @Override public Editor edit() {
        return new Editor() {
            private final Map<String, Object> pending = new HashMap<String, Object>();

            @Override public Editor putString(String key, String value) {
                pending.put(key, value);
                return this;
            }

            @Override public Editor putLong(String key, long value) {
                pending.put(key, value);
                return this;
            }

            @Override public Editor putBoolean(String key, boolean value) {
                pending.put(key, value);
                return this;
            }

            @Override public Editor remove(String key) {
                pending.put(key, null);
                return this;
            }

            @Override public void apply() {
                synchronized (InMemoryPrefStore.this) {
                    for (Map.Entry<String, Object> e : pending.entrySet()) {
                        if (e.getValue() == null) map.remove(e.getKey());
                        else map.put(e.getKey(), e.getValue());
                    }
                }
            }

            @Override public boolean commit() {
                synchronized (InMemoryPrefStore.this) {
                    commitCount++;
                    if (failNextCommits > 0) {
                        failNextCommits--;
                        return false; // сбой: ничего не применяем (атомарно "ничего")
                    }
                    for (Map.Entry<String, Object> e : pending.entrySet()) {
                        if (e.getValue() == null) map.remove(e.getKey());
                        else map.put(e.getKey(), e.getValue());
                    }
                    return true;
                }
            }
        };
    }
}
