package com.myanimeworld.app.adapter;

/** Checked-ошибка адаптера источника (сеть, разбор, неподдерживаемая операция). */
public class AdapterException extends Exception {
    public AdapterException(String message) { super(message); }

    public AdapterException(String message, Throwable cause) { super(message, cause); }
}
