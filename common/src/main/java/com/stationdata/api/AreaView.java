package com.stationdata.api;

import com.stationdata.data.StationArea;

/** Immutable read-only view of one station area rectangle. */
public final class AreaView {
    public final int minX;
    public final int minZ;
    public final int maxX;
    public final int maxZ;
    public final Integer minY;
    public final Integer maxY;

    public AreaView(StationArea area) {
        this.minX = area.minX;
        this.minZ = area.minZ;
        this.maxX = area.maxX;
        this.maxZ = area.maxZ;
        this.minY = area.minY;
        this.maxY = area.maxY;
    }

    public int minX() { return minX; }
    public int minZ() { return minZ; }
    public int maxX() { return maxX; }
    public int maxZ() { return maxZ; }
    public boolean contains(int x, int z) { return x >= minX && x <= maxX && z >= minZ && z <= maxZ; }
}
