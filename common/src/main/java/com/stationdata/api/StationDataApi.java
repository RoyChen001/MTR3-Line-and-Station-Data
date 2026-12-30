package com.stationdata.api;

import com.stationdata.core.StationDataRuntime;
import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationNumbering;
import com.stationdata.data.StationRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Thread-safe, read-only public Java API for station data ({@code stations.json}).
 * Line queries live exclusively in {@link LineDataApi}.
 */
public final class StationDataApi {
    private StationDataApi() {
    }

    public static boolean isAvailable() {
        return true;
    }

    public static long snapshotVersion() {
        return StationDataRuntime.readSnapshot().version;
    }

    public static StationView station(long stationId) {
        final StationRecord r = StationDataRuntime.readSnapshot().station(stationId);
        return r == null ? null : new StationView(r);
    }

    /**
     * Returns all raw Numbering entries for (stationId, lineId).
     * Strictly returns an empty list for null, blank, "default", or unknown IDs.
     */
    public static List<NumberingView> numberings(long stationId, String lineId) {
        if (StationNumbering.isDefaultKey(lineId)) {
            return Collections.emptyList();
        }
        final StationRecord r = StationDataRuntime.readSnapshot().station(stationId);
        if (r == null) {
            return Collections.emptyList();
        }
        final List<StationNumbering> matched = r.numberingsForLine(lineId);
        if (matched.isEmpty()) {
            return Collections.emptyList();
        }
        final List<NumberingView> out = new ArrayList<>(matched.size());
        for (StationNumbering n : matched) {
            out.add(new NumberingView(n));
        }
        return Collections.unmodifiableList(out);
    }

    public static List<StationView> allStations() {
        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        final List<StationView> out = new ArrayList<>(snap.stations.size());
        for (StationRecord r : snap.stations.values()) {
            out.add(new StationView(r));
        }
        return Collections.unmodifiableList(out);
    }
}
