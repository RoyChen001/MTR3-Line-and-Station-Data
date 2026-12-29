package com.stationdata.data;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Lightweight, extensible line grouping binding arbitrary MTR routeIds (across multiple train types)
 * to a single lineKey (e.g. "F", "JY") for Numbering lookup and future line-level extensions.
 */
public final class LineRecord {
    public final String lineKey;
    public final String symbol;
    public final LocalizedNames names;
    public final String shape;
    public final String ringColor;
    public final String bgColor;
    public final String textColor;
    public final Set<Long> routeIds;
    public final Map<String, Object> extensions;

    public LineRecord(String lineKey,
                      String symbol,
                      LocalizedNames names,
                      String shape,
                      String ringColor,
                      String bgColor,
                      String textColor,
                      Set<Long> routeIds,
                      Map<String, Object> extensions) {
        this.lineKey = clean(lineKey);
        final String cleanSym = clean(symbol);
        this.symbol = cleanSym.isEmpty() ? this.lineKey : cleanSym;
        this.names = names == null ? LocalizedNames.EMPTY : names;
        this.shape = clean(shape);
        this.ringColor = clean(ringColor);
        this.bgColor = clean(bgColor);
        this.textColor = clean(textColor);

        final Set<Long> ids = new LinkedHashSet<>();
        if (routeIds != null) {
            ids.addAll(routeIds);
        }
        this.routeIds = Collections.unmodifiableSet(ids);

        final Map<String, Object> ext = new LinkedHashMap<>();
        if (extensions != null) {
            ext.putAll(extensions);
        }
        this.extensions = Collections.unmodifiableMap(ext);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LineRecord that)) return false;
        return lineKey.equals(that.lineKey) && symbol.equals(that.symbol)
                && names.equals(that.names) && shape.equals(that.shape)
                && ringColor.equals(that.ringColor) && bgColor.equals(that.bgColor)
                && textColor.equals(that.textColor) && routeIds.equals(that.routeIds)
                && extensions.equals(that.extensions);
    }

    @Override
    public int hashCode() {
        return Objects.hash(lineKey, symbol, names, shape, ringColor, bgColor, textColor, routeIds, extensions);
    }
}
