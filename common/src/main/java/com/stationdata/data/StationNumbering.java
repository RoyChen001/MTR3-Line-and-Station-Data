package com.stationdata.data;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A single station Numbering entry for a specific line (e.g. "JY-20", "F-16").
 * Note: "default" is NEVER a valid lineKey and never produces a Numbering.
 */
public final class StationNumbering {
    private static final Pattern SPLIT_PATTERN = Pattern.compile("^([A-Za-z]+)[\\s\\-]*([0-9]+[A-Za-z]?)$");

    public final String lineKey;
    public final String numbering;
    public final String shape;
    public final String ringColor;
    public final String bgColor;
    public final String textColor;

    public StationNumbering(String lineKey, String numbering, String shape, String ringColor, String bgColor, String textColor) {
        this.lineKey = clean(lineKey);
        this.numbering = clean(numbering);
        this.shape = clean(shape);
        this.ringColor = clean(ringColor);
        this.bgColor = clean(bgColor);
        this.textColor = clean(textColor);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    public boolean isValid() {
        return !lineKey.isEmpty() && !isDefaultKey(lineKey) && !numbering.isEmpty();
    }

    public static boolean isDefaultKey(String key) {
        return key == null || key.isBlank() || "default".equalsIgnoreCase(key.trim());
    }

    /** Letter prefix (e.g. "JY" from "JY-20"). */
    public String prefix() {
        final Matcher m = SPLIT_PATTERN.matcher(numbering);
        return m.matches() ? m.group(1).toUpperCase() : numbering;
    }

    /** Numeric portion (e.g. "20" from "JY-20"). */
    public String number() {
        final Matcher m = SPLIT_PATTERN.matcher(numbering);
        return m.matches() ? m.group(2) : "";
    }

    /** Compact form without hyphen/spaces (e.g. "JY20" from "JY-20"). */
    public String compact() {
        final String num = number();
        return num.isEmpty() ? numbering : prefix() + num;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StationNumbering that)) return false;
        return lineKey.equals(that.lineKey) && numbering.equals(that.numbering)
                && shape.equals(that.shape) && ringColor.equals(that.ringColor)
                && bgColor.equals(that.bgColor) && textColor.equals(that.textColor);
    }

    @Override
    public int hashCode() {
        return Objects.hash(lineKey, numbering, shape, ringColor, bgColor, textColor);
    }

    @Override
    public String toString() {
        return lineKey + ":" + numbering;
    }
}
