package com.stationdata.api;

import com.stationdata.data.LineRecord;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

/** Immutable read-only view of an extensible line definition. */
public final class LineView {
    public final String lineKey;
    public final String symbol;
    public final String ja;
    public final String en;
    public final String zh;
    public final String ko;
    public final String ruby;
    public final String shape;
    public final String ringColor;
    public final String bgColor;
    public final String textColor;
    public final Set<Long> routeIds;
    public final Map<String, Object> extensions;

    public LineView(LineRecord src) {
        this.lineKey = src.lineKey;
        this.symbol = src.symbol;
        this.ja = src.names.ja;
        this.en = src.names.en;
        this.zh = src.names.zh;
        this.ko = src.names.ko;
        this.ruby = src.names.ruby;
        this.shape = src.shape;
        this.ringColor = src.ringColor;
        this.bgColor = src.bgColor;
        this.textColor = src.textColor;
        this.routeIds = src.routeIds;
        this.extensions = Collections.unmodifiableMap(src.extensions);
    }

    public String lineKey() { return lineKey; }
    public String symbol() { return symbol; }
    public String ja() { return ja; }
    public String en() { return en; }
    public String zh() { return zh; }
    public String ko() { return ko; }
    public String ruby() { return ruby; }
    public String shape() { return shape; }
    public String ringColor() { return ringColor; }
    public String bgColor() { return bgColor; }
    public String textColor() { return textColor; }
    public boolean hasRoute(long routeId) { return routeIds.contains(routeId); }
}
