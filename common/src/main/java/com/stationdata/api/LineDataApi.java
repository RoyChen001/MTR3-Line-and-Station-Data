package com.stationdata.api;

import com.stationdata.core.StationDataRuntime;
import com.stationdata.data.LineRecord;
import com.stationdata.data.LineService;
import com.stationdata.data.StationDataSnapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Thread-safe, read-only public Java API for line data ({@code lines.json}).
 * Station queries live exclusively in {@link StationDataApi}.
 */
public final class LineDataApi {
    private LineDataApi() {
    }

    public static boolean isAvailable() {
        return true;
    }

    public static long snapshotVersion() {
        return StationDataRuntime.readSnapshot().version;
    }

    public static LineView line(String lineId) {
        final LineRecord r = StationDataRuntime.readSnapshot().line(lineId);
        return r == null ? null : new LineView(r);
    }

    public static LineView lineForRoute(long routeId) {
        final LineRecord r = StationDataRuntime.readSnapshot().lineForRoute(routeId);
        return r == null ? null : new LineView(r);
    }

    public static LineServiceView serviceForRoute(long routeId) {
        final LineService svc = StationDataRuntime.readSnapshot().serviceForRoute(routeId);
        return svc == null ? null : new LineServiceView(svc);
    }

    public static List<LineView> allLines() {
        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        final List<LineView> out = new ArrayList<>(snap.lines.size());
        for (LineRecord r : snap.lines.values()) {
            out.add(new LineView(r));
        }
        return Collections.unmodifiableList(out);
    }
}
