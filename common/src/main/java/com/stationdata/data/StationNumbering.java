package com.stationdata.data;

import java.util.Objects;

/**
 * Atomic station Numbering entry storing raw {@code prefix} and {@code number} separately
 * (e.g. prefix="C", number="01" and prefix="Cb", number="01" under the same {@code lineId}).
 *
 * <p>"default" is never a valid lineId and never produces a Numbering.
 */
public final class StationNumbering {
    public final String lineId;
    public final String prefix;
    public final String number;
    public final String shape;
    public final String ringColor;
    public final String bgColor;
    public final String textColor;

    public StationNumbering(String lineId,
                            String prefix,
                            String number,
                            String shape,
                            String ringColor,
                            String bgColor,
                            String textColor) {
        final String cleanLine = clean(lineId);
        this.lineId = "default".equalsIgnoreCase(cleanLine) ? "" : cleanLine;
        this.prefix = clean(prefix);
        this.number = clean(number);
        this.shape = clean(shape);
        this.ringColor = clean(ringColor);
        this.bgColor = clean(bgColor);
        this.textColor = clean(textColor);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    public boolean isValid() {
        return !prefix.isEmpty() || !number.isEmpty();
    }

    public static boolean isDefaultKey(String key) {
        return key == null || key.isBlank() || "default".equalsIgnoreCase(key.trim());
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StationNumbering that)) return false;
        return lineId.equals(that.lineId)
                && prefix.equals(that.prefix)
                && number.equals(that.number)
                && shape.equals(that.shape)
                && ringColor.equals(that.ringColor)
                && bgColor.equals(that.bgColor)
                && textColor.equals(that.textColor);
    }

    @Override
    public int hashCode() {
        return Objects.hash(lineId, prefix, number, shape, ringColor, bgColor, textColor);
    }

    @Override
    public String toString() {
        return (lineId.isEmpty() ? "" : lineId + ":") + prefix + "-" + number;
    }
}
