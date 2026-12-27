package com.movtery.zalithlauncher.replay;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Immutable key/value metadata stored in the .rkbrec header (version, world, player, compatibility...). */
public final class RkbrecMetadata {
    private final Map<String, String> values;

    private RkbrecMetadata(Map<String, String> values) {
        this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    public static RkbrecMetadata of(Map<String, String> values) {
        return new RkbrecMetadata(values);
    }

    public String get(String key) { return values.get(key); }
    public Map<String, String> asMap() { return values; }

    /** Returns the missing required keys (empty = ok). */
    public java.util.List<String> missingRequired() {
        java.util.List<String> missing = new java.util.ArrayList<>();
        for (String k : RkbrecFormat.REQUIRED_META) {
            String v = values.get(k);
            if (v == null || v.isEmpty()) missing.add(k);
        }
        return missing;
    }

    public static Builder builder() { return new Builder(); }

    public static final class Builder {
        private final Map<String, String> m = new LinkedHashMap<>();
        public Builder put(String key, String value) {
            if (key == null || key.isEmpty()) throw new IllegalArgumentException("empty metadata key");
            if (value == null) throw new IllegalArgumentException("null metadata value for " + key);
            m.put(key, value);
            return this;
        }
        public RkbrecMetadata build() { return new RkbrecMetadata(m); }
    }
}
