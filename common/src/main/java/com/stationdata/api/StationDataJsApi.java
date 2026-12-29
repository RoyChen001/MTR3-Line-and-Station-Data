package com.stationdata.api;

import java.util.List;

/**
 * Rhino / JavaScript-friendly flat wrapper around {@link StationDataApi}.
 * Exposed as global {@code StationData} inside YJCM-PIDS-Addon scripts.
 */
public final class StationDataJsApi {
    private StationDataJsApi() {
    }

    public static boolean isAvailable() {
        return StationDataApi.isAvailable();
    }

    public static long version() {
        return StationDataApi.snapshotVersion();
    }

    public static StationView station(long stationId) {
        return StationDataApi.station(stationId);
    }

    public static LineView line(String lineKey) {
        return StationDataApi.line(lineKey);
    }

    public static LineView lineForRoute(long routeId) {
        return StationDataApi.lineForRoute(routeId);
    }

    /** Strictly returns null for null, empty, or "default". */
    public static NumberingView numbering(long stationId, String lineKey) {
        return StationDataApi.numbering(stationId, lineKey);
    }

    public static NumberingView numberingForRoute(long stationId, long routeId) {
        return StationDataApi.numberingForRoute(stationId, routeId);
    }

    public static StationView[] interchangeStations(long stationId) {
        final List<StationView> list = StationDataApi.interchangeStations(stationId);
        return list.toArray(new StationView[0]);
    }

    public static StationView[] allStations() {
        final List<StationView> list = StationDataApi.allStations();
        return list.toArray(new StationView[0]);
    }

    public static LineView[] allLines() {
        final List<LineView> list = StationDataApi.allLines();
        return list.toArray(new LineView[0]);
    }
}
