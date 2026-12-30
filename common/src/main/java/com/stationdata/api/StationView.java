package com.stationdata.api;

import com.stationdata.data.StationArea;
import com.stationdata.data.StationNumbering;
import com.stationdata.data.StationRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Immutable read-only view of one station's raw metadata.
 * Notice: {@code numberingsForLine("default")} / blank / null ALWAYS returns an empty array.
 */
public final class StationView {
    public final long stationId;
    public final String ja;
    public final String en;
    public final String zh;
    public final String ko;
    public final String ruby;
    public final List<Long> connectedStationIds;
    public final List<AreaView> areas;
    public final List<NumberingView> numberings;

    public StationView(StationRecord src) {
        this.stationId = src.stationId;
        this.ja = src.names.ja;
        this.en = src.names.en;
        this.zh = src.names.zh;
        this.ko = src.names.ko;
        this.ruby = src.names.ruby;
        this.connectedStationIds = src.connectedStationIds;

        final List<AreaView> areaViews = new ArrayList<>(src.areas.size());
        for (StationArea a : src.areas) {
            areaViews.add(new AreaView(a));
        }
        this.areas = Collections.unmodifiableList(areaViews);

        final List<NumberingView> numViews = new ArrayList<>(src.numberings.size());
        for (StationNumbering n : src.numberings) {
            numViews.add(new NumberingView(n));
        }
        this.numberings = Collections.unmodifiableList(numViews);
    }

    public long stationId() { return stationId; }
    public String ja() { return ja; }
    public String en() { return en; }
    public String zh() { return zh; }
    public String ko() { return ko; }
    public String ruby() { return ruby; }

    public long[] connectedStationIds() {
        final long[] out = new long[connectedStationIds.size()];
        for (int i = 0; i < connectedStationIds.size(); i++) {
            out[i] = connectedStationIds.get(i);
        }
        return out;
    }

    /** Returns all Numberings bound to {@code lineId}. Always returns empty array for null/blank/"default". */
    public NumberingView[] numberingsForLine(String lineId) {
        if (StationNumbering.isDefaultKey(lineId) || numberings.isEmpty()) {
            return new NumberingView[0];
        }
        final String trimmed = lineId.trim();
        final List<NumberingView> out = new ArrayList<>();
        for (NumberingView n : numberings) {
            if (n.lineId.equals(trimmed)) {
                out.add(n);
            }
        }
        return out.toArray(new NumberingView[0]);
    }

    public NumberingView[] allNumberings() {
        return numberings.toArray(new NumberingView[0]);
    }

    public AreaView[] allAreas() {
        return areas.toArray(new AreaView[0]);
    }
}
