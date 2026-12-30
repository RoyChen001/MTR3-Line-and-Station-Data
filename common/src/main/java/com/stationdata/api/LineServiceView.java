package com.stationdata.api;

import com.stationdata.data.LineService;

import java.util.List;

/**
 * Immutable read-only view of one train service/type under a line.
 * Internal MTR route synchronization bindings ({@code mtrRouteIds}) are intentionally not exposed.
 */
public final class LineServiceView {
    public final String id;
    public final String ja;
    public final String en;
    public final String zh;
    public final String ko;
    public final String ruby;
    public final String routeNameOverride;
    public final String color;
    public final String directionMode;
    public final List<Integer> carCounts;
    public final List<Long> stopStationIds;
    public final String routeType;
    public final boolean isLightRailRoute;
    public final boolean isHidden;
    public final boolean disableNextStationAnnouncements;
    public final String circularState;

    public LineServiceView(LineService src) {
        this.id = src.id;
        this.ja = src.names.ja;
        this.en = src.names.en;
        this.zh = src.names.zh;
        this.ko = src.names.ko;
        this.ruby = src.names.ruby;
        this.routeNameOverride = src.routeNameOverride;
        this.color = src.color;
        this.directionMode = src.directionMode;
        this.carCounts = src.carCounts;
        this.stopStationIds = src.stopStationIds;
        this.routeType = src.routeType;
        this.isLightRailRoute = src.isLightRailRoute;
        this.isHidden = src.isHidden;
        this.disableNextStationAnnouncements = src.disableNextStationAnnouncements;
        this.circularState = src.circularState;
    }

    public String id() { return id; }
    public String ja() { return ja; }
    public String en() { return en; }
    public String zh() { return zh; }
    public String ko() { return ko; }
    public String ruby() { return ruby; }
    public String routeNameOverride() { return routeNameOverride; }
    public String color() { return color; }
    public String directionMode() { return directionMode; }
    public String routeType() { return routeType; }
    public boolean isLightRailRoute() { return isLightRailRoute; }
    public boolean isHidden() { return isHidden; }
    public boolean disableNextStationAnnouncements() { return disableNextStationAnnouncements; }
    public String circularState() { return circularState; }

    public int[] carCounts() {
        final int[] out = new int[carCounts.size()];
        for (int i = 0; i < carCounts.size(); i++) out[i] = carCounts.get(i);
        return out;
    }

    public long[] stopStationIds() {
        final long[] out = new long[stopStationIds.size()];
        for (int i = 0; i < stopStationIds.size(); i++) out[i] = stopStationIds.get(i);
        return out;
    }
}
