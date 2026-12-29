package com.stationdata.api;

import com.stationdata.data.StationArea;
import com.stationdata.data.StationNumbering;
import com.stationdata.data.StationRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable read-only view of a station's structured metadata.
 * Notice: numbering("default") / numbering("") / numbering(null) ALWAYS returns null.
 */
public final class StationView {
    public final long stationId;
    public final String ja;
    public final String en;
    public final String zh;
    public final String ko;
    public final String ruby;
    public final String mtrBilingual;
    public final String interchangeGroup;
    public final List<AreaView> areas;
    public final Map<String, NumberingView> numberings;

    public StationView(StationRecord src) {
        this.stationId = src.stationId;
        this.ja = src.names.ja;
        this.en = src.names.en;
        this.zh = src.names.zh;
        this.ko = src.names.ko;
        this.ruby = src.names.ruby;
        this.mtrBilingual = src.names.toMtrBilingual();
        this.interchangeGroup = src.interchangeGroup;

        final List<AreaView> areaViews = new ArrayList<>(src.areas.size());
        for (StationArea a : src.areas) {
            areaViews.add(new AreaView(a));
        }
        this.areas = Collections.unmodifiableList(areaViews);

        final Map<String, NumberingView> numViews = new LinkedHashMap<>();
        for (Map.Entry<String, StationNumbering> e : src.numberings.entrySet()) {
            numViews.put(e.getKey(), new NumberingView(e.getValue()));
        }
        this.numberings = Collections.unmodifiableMap(numViews);
    }

    public long stationId() { return stationId; }
    public String ja() { return ja; }
    public String en() { return en; }
    public String zh() { return zh; }
    public String ko() { return ko; }
    public String ruby() { return ruby; }
    public String mtrBilingual() { return mtrBilingual; }
    public String interchangeGroup() { return interchangeGroup; }

    public String nameForLang(int langIndex) {
        return switch (langIndex) {
            case 1 -> !en.isEmpty() ? en : ja;
            case 2 -> !zh.isEmpty() ? zh : (!ja.isEmpty() ? ja : en);
            case 3 -> !ko.isEmpty() ? ko : (!en.isEmpty() ? en : ja);
            default -> !ja.isEmpty() ? ja : en;
        };
    }

    /** Always returns null for null, blank, or "default". */
    public NumberingView numbering(String lineKey) {
        if (StationNumbering.isDefaultKey(lineKey)) {
            return null;
        }
        final String trimmed = lineKey.trim();
        final NumberingView exact = numberings.get(trimmed);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, NumberingView> e : numberings.entrySet()) {
            if (e.getKey().equalsIgnoreCase(trimmed)) {
                return e.getValue();
            }
        }
        return null;
    }

    public NumberingView[] allNumberings() {
        return numberings.values().toArray(new NumberingView[0]);
    }

    public AreaView[] allAreas() {
        return areas.toArray(new AreaView[0]);
    }
}
