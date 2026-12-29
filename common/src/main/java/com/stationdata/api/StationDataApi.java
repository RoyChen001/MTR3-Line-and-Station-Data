package com.stationdata.api;

import com.stationdata.core.StationDataRuntime;
import com.stationdata.data.LineRecord;
import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationNumbering;
import com.stationdata.data.StationRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Stable, thread-safe, read-only public Java API for StationData.
 * Consumed by YJCM-PIDS-Addon and any downstream mods.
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

    public static LineView line(String lineKey) {
        final LineRecord r = StationDataRuntime.readSnapshot().line(lineKey);
        return r == null ? null : new LineView(r);
    }

    public static LineView lineForRoute(long routeId) {
        final LineRecord r = StationDataRuntime.readSnapshot().lineForRoute(routeId);
        return r == null ? null : new LineView(r);
    }

    /**
     * Returns Numbering for (stationId, lineKey). Strictly returns null for "default" / empty / unknown.
     */
    public static NumberingView numbering(long stationId, String lineKey) {
        final StationNumbering n = StationDataRuntime.readSnapshot().numberingFor(stationId, lineKey);
        return n == null ? null : new NumberingView(n);
    }

    /**
     * Resolves lineKey via routeId in lines.json, then returns that station's Numbering for that line.
     * Strictly returns null if routeId is unmapped or the station has no Numbering for that line.
     */
    public static NumberingView numberingForRoute(long stationId, long routeId) {
        final StationNumbering n = StationDataRuntime.readSnapshot().numberingForRoute(stationId, routeId);
        return n == null ? null : new NumberingView(n);
    }

    public static List<StationView> interchangeStations(long stationId) {
        final List<StationRecord> list = StationDataRuntime.readSnapshot().interchangeStations(stationId);
        if (list.isEmpty()) {
            return Collections.emptyList();
        }
        final List<StationView> out = new ArrayList<>(list.size());
        for (StationRecord r : list) {
            out.add(new StationView(r));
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

    public static List<LineView> allLines() {
        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        final List<LineView> out = new ArrayList<>(snap.lines.size());
        for (LineRecord r : snap.lines.values()) {
            out.add(new LineView(r));
        }
        return Collections.unmodifiableList(out);
    }
}
