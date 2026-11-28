package com.orderdesk.config;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The languages Order Desk supports in v1, by ISO 639-1 code. */
public final class Language {
    public static final Map<String, String> NAMES;

    static {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("en", "English");
        m.put("hi", "Hindi");
        m.put("te", "Telugu");
        m.put("ta", "Tamil");
        m.put("kn", "Kannada");
        m.put("es", "Spanish");
        NAMES = java.util.Collections.unmodifiableMap(m);
    }

    public static final List<String> CODES = List.copyOf(NAMES.keySet());

    /** The languages the phone assistant can speak today, in menu order. The others are coming. */
    public static final List<String> READY = List.of("en", "te", "ta");

    private Language() {}
}
