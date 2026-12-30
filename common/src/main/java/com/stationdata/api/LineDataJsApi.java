package com.stationdata.api;

import java.util.List;

/**
 * Rhino / JavaScript-friendly flat wrapper around {@link LineDataApi}.
 * Exposed directly as global {@code LineData} to resource pack scripts.
 */
public final class LineDataJsApi {
    private LineDataJsApi() {
    }

    public static boolean isAvailable() {
        return LineDataApi.isAvailable();
    }

    public static long version() {
        return LineDataApi.snapshotVersion();
    }

    public static LineView line(String lineId) {
        return LineDataApi.line(lineId);
    }

    public static LineView lineForRoute(long routeId) {
        return LineDataApi.lineForRoute(routeId);
    }

    public static LineServiceView serviceForRoute(long routeId) {
        return LineDataApi.serviceForRoute(routeId);
    }

    public static LineView[] allLines() {
        final List<LineView> list = LineDataApi.allLines();
        return list.toArray(new LineView[0]);
    }
}
