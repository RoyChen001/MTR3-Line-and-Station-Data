package com.stationdata.api;

import com.stationdata.data.LineRecord;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

/**
 * Immutable read-only view of a line definition.
 * Internal service-to-MTR synchronization keys are intentionally not exposed here.
 */
public final class LineView {
    public final String lineId;
    public final String numberingKey;
    /** Alias for {@link #numberingKey} kept for downstream PIDS script compatibility. */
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
    public final String transportMode;
    public final Set<Long> routeIds;
    public final Map<String, Object> extensions;

    public LineView(LineRecord src) {
        this.lineId = src.lineId;
        this.numberingKey = src.numberingKey;
        this.lineKey = src.numberingKey;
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
        this.transportMode = src.transportMode;
        this.routeIds = src.routeIds;
        this.extensions = Collections.unmodifiableMap(src.extensions);
    }

    public String lineId() { return lineId; }
    public String numberingKey() { return numberingKey; }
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
    public String transportMode() { return transportMode; }
    public boolean hasRoute(long routeId) { return routeIds.contains(routeId); }
}
