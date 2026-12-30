package com.stationdata.data;

import java.util.List;
import java.util.Objects;

/**
 * Immutable 3D axis-aligned station area box.
 * Coordinates are automatically normalized so min <= max on all three axes.
 */
public final class StationArea {
    public static final int DEFAULT_MIN_Y = -64;
    public static final int DEFAULT_MAX_Y = 320;

    public final int minX;
    public final int minY;
    public final int minZ;
    public final int maxX;
    public final int maxY;
    public final int maxZ;

    public StationArea(int x1, int z1, int x2, int z2) {
        this(x1, DEFAULT_MIN_Y, z1, x2, DEFAULT_MAX_Y, z2);
    }

    public StationArea(int x1, int y1, int z1, int x2, int y2, int z2) {
        this.minX = Math.min(x1, x2);
        this.maxX = Math.max(x1, x2);
        this.minY = Math.min(y1, y2);
        this.maxY = Math.max(y1, y2);
        this.minZ = Math.min(z1, z2);
        this.maxZ = Math.max(z1, z2);
    }

    public boolean contains(int x, int z) {
        return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
    }

    public boolean contains(int x, int y, int z) {
        return contains(x, z) && y >= minY && y <= maxY;
    }

    public boolean intersects(StationArea other) {
        if (other == null) {
            return false;
        }
        return this.minX <= other.maxX && this.maxX >= other.minX
                && this.minZ <= other.maxZ && this.maxZ >= other.minZ;
    }

    public boolean sameXZ(StationArea other) {
        if (other == null) {
            return false;
        }
        return this.minX == other.minX && this.maxX == other.maxX
                && this.minZ == other.minZ && this.maxZ == other.maxZ;
    }

    public static StationArea enclosing(List<StationArea> areas) {
        if (areas == null || areas.isEmpty()) {
            return null;
        }
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (StationArea area : areas) {
            if (area == null) continue;
            if (area.minX < minX) minX = area.minX;
            if (area.minY < minY) minY = area.minY;
            if (area.minZ < minZ) minZ = area.minZ;
            if (area.maxX > maxX) maxX = area.maxX;
            if (area.maxY > maxY) maxY = area.maxY;
            if (area.maxZ > maxZ) maxZ = area.maxZ;
        }
        if (minX == Integer.MAX_VALUE) {
            return null;
        }
        return new StationArea(minX, minY, minZ, maxX, maxY, maxZ);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StationArea that)) return false;
        return minX == that.minX && minY == that.minY && minZ == that.minZ
                && maxX == that.maxX && maxY == that.maxY && maxZ == that.maxZ;
    }

    @Override
    public int hashCode() {
        return Objects.hash(minX, minY, minZ, maxX, maxY, maxZ);
    }

    @Override
    public String toString() {
        return "(" + minX + "," + minY + "," + minZ + ")..(" + maxX + "," + maxY + "," + maxZ + ")";
    }
}
