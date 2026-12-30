package com.stationdata.api;

import com.stationdata.data.LineStop;

import java.util.Collections;
import java.util.Map;

/** Immutable read-only view of one station stop along a line (default platforms + per-car-count tracks). */
public final class LineStopView {
    public final long stationId;
    public final long downPlatformId;
    public final long upPlatformId;
    public final Map<Integer, Long> downByCars;
    public final Map<Integer, Long> upByCars;

    public LineStopView(LineStop src) {
        this.stationId = src.stationId;
        this.downPlatformId = src.downPlatformId;
        this.upPlatformId = src.upPlatformId;
        this.downByCars = Collections.unmodifiableMap(src.downByCars);
        this.upByCars = Collections.unmodifiableMap(src.upByCars);
    }

    public long stationId() { return stationId; }
    public long downPlatformId() { return downPlatformId; }
    public long upPlatformId() { return upPlatformId; }
    public Map<Integer, Long> downByCars() { return downByCars; }
    public Map<Integer, Long> upByCars() { return upByCars; }
}
