package com.stationdata.data;

import java.util.List;
import java.util.Objects;

/**
 * Immutable axis-aligned 2D rectangle (with optional minY/maxY reserved for 3D queries).
 * Coordinates are automatically normalized so minX <= maxX and minZ <= maxZ.
 */
public final class StationArea {
    public final int minX;
    public final int minZ;
    public final int maxX;
    public final int maxZ;
    public final Integer minY;
    public final Integer maxY;

    public StationArea(int x1, int z1, int x2, int z2) {
        this(x1, z1, x2, z2, null, null);
    }

    public StationArea(int x1, int z1, int x2, int z2, Integer y1, Integer y2) {
        this.minX = Math.min(x1, x2);
        this.maxX = Math.max(x1, x2);
        this.minZ = Math.min(z1, z2);
        this.maxZ = Math.max(z1, z2);
        if (y1 != null && y2 != null) {
            this.minY = Math.min(y1, y2);
            this.maxY = Math.max(y1, y2);
        } else {
            this.minY = y1;
            this.maxY = y2;
        }
    }

    public boolean contains(int x, int z) {
        return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
    }

    public boolean contains(int x, int y, int z) {
        if (!contains(x, z)) {
            return false;
        }
        if (minY != null && y < minY) {
            return false;
        }
        if (maxY != null && y > maxY) {
            return false;
        }
        return true;
    }

    public boolean intersects(StationArea other) {
        if (other == null) {
            return false;
        }
        return this.minX <= other.maxX && this.maxX >= other.minX
                && this.minZ <= other.maxZ && this.maxZ >= other.minZ;
    }

    public static StationArea enclosing(List<StationArea> areas) {
        if (areas == null || areas.isEmpty()) {
            return null;
        }
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (StationArea area : areas) {
            if (area == null) continue;
            if (area.minX < minX) minX = area.minX;
            if (area.minZ < minZ) minZ = area.minZ;
            if (area.maxX > maxX) maxX = area.maxX;
            if (area.maxZ > maxZ) maxZ = area.maxZ;
        }
        if (minX == Integer.MAX_VALUE) {
            return null;
        }
        return new StationArea(minX, minZ, maxX, maxZ);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StationArea that)) return false;
        return minX == that.minX && minZ == that.minZ && maxX == that.maxX && maxZ == that.maxZ
                && Objects.equals(minY, that.minY) && Objects.equals(maxY, that.maxY);
    }

    @Override
    public int hashCode() {
        return Objects.hash(minX, minZ, maxX, maxZ, minY, maxY);
    }

    @Override
    public String toString() {
        return "(" + minX + "," + minZ + ")..(" + maxX + "," + maxZ + ")";
    }
}
