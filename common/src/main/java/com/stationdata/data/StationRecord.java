package com.stationdata.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Canonical station record keyed by MTR's 64-bit {@code stationId}.
 *
 * <ul>
 *   <li>4-language names + ruby (any 1+ language valid; MTR bilingual name is assembled on submit).</li>
 *   <li>Explicit {@code connectedStationIds} for multi-station interchange links.</li>
 *   <li>Unlimited 3D {@code areas} boxes (x1/y1/z1..x2/y2/z2).</li>
 *   <li>Flat atomic {@code numberings} list supporting multiple codes per line (e.g. C-01 and Cb-01).</li>
 * </ul>
 */
public final class StationRecord {
    public final long stationId;
    public final String dimension;
    public final LocalizedNames names;
    public final List<Long> connectedStationIds;
    public final List<StationArea> areas;
    public final List<StationNumbering> numberings;

    public StationRecord(long stationId,
                         String dimension,
                         LocalizedNames names,
                         List<Long> connectedStationIds,
                         List<StationArea> areas,
                         List<StationNumbering> numberings) {
        this.stationId = stationId;
        this.dimension = dimension == null ? "" : dimension.trim();
        this.names = names == null ? LocalizedNames.EMPTY : names;

        final Set<Long> conn = new LinkedHashSet<>();
        if (connectedStationIds != null) {
            for (Long cid : connectedStationIds) {
                if (cid != null && cid != 0L && cid != stationId) {
                    conn.add(cid);
                }
            }
        }
        this.connectedStationIds = Collections.unmodifiableList(new ArrayList<>(conn));

        final List<StationArea> areaCopy = new ArrayList<>();
        if (areas != null) {
            for (StationArea a : areas) {
                if (a != null) {
                    areaCopy.add(a);
                }
            }
        }
        this.areas = Collections.unmodifiableList(areaCopy);

        final List<StationNumbering> numCopy = new ArrayList<>();
        if (numberings != null) {
            for (StationNumbering n : numberings) {
                if (n != null && n.isValid()) {
                    numCopy.add(n);
                }
            }
        }
        this.numberings = Collections.unmodifiableList(numCopy);
    }

    /**
     * Returns all Numberings matching {@code lineId}.
     * Strictly returns an empty list for null, blank, or "default".
     */
    public List<StationNumbering> numberingsForLine(String lineId) {
        if (StationNumbering.isDefaultKey(lineId) || numberings.isEmpty()) {
            return Collections.emptyList();
        }
        final String trimmed = lineId.trim();
        final List<StationNumbering> out = new ArrayList<>();
        for (StationNumbering n : numberings) {
            if (n.lineId.equals(trimmed)) {
                out.add(n);
            }
        }
        return Collections.unmodifiableList(out);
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

    public boolean containsPoint(int x, int y, int z) {
        for (StationArea area : areas) {
            if (area.contains(x, y, z)) {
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
        return new StationRecord(stationId, dimension, names, connectedStationIds, newAreas, numberings);
    }

    public StationRecord withNames(LocalizedNames newNames) {
        return new StationRecord(stationId, dimension, newNames, connectedStationIds, areas, numberings);
    }

    public StationRecord withDimension(String newDim) {
        return new StationRecord(stationId, newDim, names, connectedStationIds, areas, numberings);
    }

    public StationRecord withConnectedStationIds(List<Long> newConnected) {
        return new StationRecord(stationId, dimension, names, newConnected, areas, numberings);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StationRecord that)) return false;
        return stationId == that.stationId
                && dimension.equals(that.dimension)
                && names.equals(that.names)
                && connectedStationIds.equals(that.connectedStationIds)
                && areas.equals(that.areas)
                && numberings.equals(that.numberings);
    }

    @Override
    public int hashCode() {
        return Objects.hash(stationId, dimension, names, connectedStationIds, areas, numberings);
    }
}
