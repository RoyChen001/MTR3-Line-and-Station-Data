package com.stationdata.api;

import java.util.List;

/**
 * Rhino / JavaScript-friendly flat wrapper around {@link StationDataApi}.
 * Exposed directly as global {@code StationData} to resource pack scripts.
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

    /** Returns all raw Numbering entries for (stationId, lineId), or empty array for "default"/unknown. */
    public static NumberingView[] numberings(long stationId, String lineId) {
        final List<NumberingView> list = StationDataApi.numberings(stationId, lineId);
        return list.toArray(new NumberingView[0]);
    }

    public static StationView[] allStations() {
        final List<StationView> list = StationDataApi.allStations();
        return list.toArray(new StationView[0]);
    }
}
