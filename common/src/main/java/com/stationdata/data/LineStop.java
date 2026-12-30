package com.stationdata.data;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * One station entry along a line's ordered stop sequence, holding default down/up platforms
 * plus optional per-train-length (carCount) platform overrides (e.g. 6/8/10/12 cars).
 */
public final class LineStop {
    public final long stationId;
    public final long downPlatformId;
    public final long upPlatformId;
    public final Map<Integer, Long> downByCars;
    public final Map<Integer, Long> upByCars;
    public final boolean canTerminate;

    public LineStop(long stationId,
                    long downPlatformId,
                    long upPlatformId,
                    Map<Integer, Long> downByCars,
                    Map<Integer, Long> upByCars) {
        this(stationId, downPlatformId, upPlatformId, downByCars, upByCars, false);
    }

    public LineStop(long stationId,
                    long downPlatformId,
                    long upPlatformId,
                    Map<Integer, Long> downByCars,
                    Map<Integer, Long> upByCars,
                    boolean canTerminate) {
        this.stationId = stationId;
        this.downPlatformId = downPlatformId;
        this.upPlatformId = upPlatformId;
        this.downByCars = freezeCarMap(downByCars);
        this.upByCars = freezeCarMap(upByCars);
        this.canTerminate = canTerminate;
    }

    /** Convenience constructor for a simple station stop without per-car-count overrides. */
    public LineStop(long stationId, long downPlatformId, long upPlatformId) {
        this(stationId, downPlatformId, upPlatformId, Collections.emptyMap(), Collections.emptyMap());
    }

    private static Map<Integer, Long> freezeCarMap(Map<Integer, Long> src) {
        if (src == null || src.isEmpty()) {
            return Collections.emptyMap();
        }
        final Map<Integer, Long> copy = new TreeMap<>();
        for (Map.Entry<Integer, Long> e : src.entrySet()) {
            if (e.getKey() != null && e.getKey() > 0 && e.getValue() != null && e.getValue() != 0L) {
                copy.put(e.getKey(), e.getValue());
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    /**
     * Resolves the best matching platformId for the requested direction and train length.
     * Uses the carCount-specific platform if configured, otherwise falls back to the direction's default platform.
     */
    public long resolvePlatform(boolean isUp, int carCount) {
        final Map<Integer, Long> byCars = isUp ? upByCars : downByCars;
        if (carCount > 0) {
            final Long specific = byCars.get(carCount);
            if (specific != null && specific != 0L) {
                return specific;
            }
        }
        return isUp ? upPlatformId : downPlatformId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LineStop that)) return false;
        return stationId == that.stationId
                && downPlatformId == that.downPlatformId
                && upPlatformId == that.upPlatformId
                && canTerminate == that.canTerminate
                && downByCars.equals(that.downByCars)
                && upByCars.equals(that.upByCars);
    }

    @Override
    public int hashCode() {
        return Objects.hash(stationId, downPlatformId, upPlatformId, downByCars, upByCars, canTerminate);
    }

    @Override
    public String toString() {
        return "LineStop{stationId=" + stationId
                + ", down=" + downPlatformId
                + ", up=" + upPlatformId
                + ", downByCars=" + downByCars
                + ", upByCars=" + upByCars + "}";
    }
}
