package com.stationdata.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Canonical station input record keyed by MTR's 64-bit stationId.
 *
 * - Supports unlimited multi-line Numberings (e.g. JY-20, F-16).
 * - "default" NEVER has or returns a Numbering.
 * - Supports unlimited composite rectangular areas (for L/T-shaped / irregular stations).
 * - Supports interchangeGroup for multi-MTR-station interchange complexes.
 */
public final class StationRecord {
    public final long stationId;
    public final String dimension;
    public final String mtrName;
    public final LocalizedNames names;
    public final String interchangeGroup;
    public final List<StationArea> areas;
    public final Map<String, StationNumbering> numberings;

    public StationRecord(long stationId,
                         String dimension,
                         String mtrName,
                         LocalizedNames names,
                         String interchangeGroup,
                         List<StationArea> areas,
                         Map<String, StationNumbering> numberings) {
        this.stationId = stationId;
        this.dimension = dimension == null ? "" : dimension.trim();
        this.mtrName = mtrName == null ? "" : mtrName;
        this.names = names == null ? LocalizedNames.EMPTY : names;
        this.interchangeGroup = interchangeGroup == null ? "" : interchangeGroup.trim();

        final List<StationArea> areaCopy = new ArrayList<>();
        if (areas != null) {
            for (StationArea a : areas) {
                if (a != null) {
                    areaCopy.add(a);
                }
            }
        }
        this.areas = Collections.unmodifiableList(areaCopy);

        final Map<String, StationNumbering> numCopy = new LinkedHashMap<>();
        if (numberings != null) {
            for (Map.Entry<String, StationNumbering> entry : numberings.entrySet()) {
                final String key = entry.getKey() == null ? "" : entry.getKey().trim();
                final StationNumbering val = entry.getValue();
                if (!StationNumbering.isDefaultKey(key) && val != null && !val.numbering.isEmpty()) {
                    final StationNumbering normalized = key.equals(val.lineKey)
                            ? val
                            : new StationNumbering(key, val.numbering, val.shape, val.ringColor, val.bgColor, val.textColor);
                    numCopy.put(key, normalized);
                }
            }
        }
        this.numberings = Collections.unmodifiableMap(numCopy);
    }

    /**
     * Returns the Numbering for the specified lineKey, or null if absent.
     * Strictly returns null for null, blank, or "default".
     */
    public StationNumbering numberingFor(String lineKey) {
        if (StationNumbering.isDefaultKey(lineKey)) {
            return null;
        }
        final String trimmed = lineKey.trim();
        final StationNumbering exact = numberings.get(trimmed);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, StationNumbering> e : numberings.entrySet()) {
            if (e.getKey().equalsIgnoreCase(trimmed)) {
                return e.getValue();
            }
        }
        return null;
    }

    public boolean hasCustomAreas() {
        return !areas.isEmpty();
    }

    public StationArea enclosingBounds() {
        return StationArea.enclosing(areas);
    }

    public boolean containsPoint(int x, int z) {
        for (StationArea area : areas) {
            if (area.contains(x, z)) {
                return true;
            }
        }
        return false;
    }

    public boolean intersectsAny(List<StationArea> otherAreas) {
        if (otherAreas == null || otherAreas.isEmpty() || areas.isEmpty()) {
            return false;
        }
        for (StationArea a : areas) {
            for (StationArea b : otherAreas) {
                if (a.intersects(b)) {
                    return true;
                }
            }
        }
        return false;
    }

    public StationRecord withAreas(List<StationArea> newAreas) {
        return new StationRecord(stationId, dimension, mtrName, names, interchangeGroup, newAreas, numberings);
    }

    public StationRecord withNamesAndMtrName(LocalizedNames newNames, String newMtrName) {
        return new StationRecord(stationId, dimension, newMtrName, newNames, interchangeGroup, areas, numberings);
    }

    public StationRecord withDimensionAndMtrName(String newDim, String newMtrName) {
        return new StationRecord(stationId, newDim, newMtrName, names, interchangeGroup, areas, numberings);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StationRecord that)) return false;
        return stationId == that.stationId && dimension.equals(that.dimension)
                && mtrName.equals(that.mtrName) && names.equals(that.names)
                && interchangeGroup.equals(that.interchangeGroup)
                && areas.equals(that.areas) && numberings.equals(that.numberings);
    }

    @Override
    public int hashCode() {
        return Objects.hash(stationId, dimension, mtrName, names, interchangeGroup, areas, numberings);
    }
}
