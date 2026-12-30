package com.stationdata.api;

import com.stationdata.data.LineRecord;
import com.stationdata.data.LineService;
import com.stationdata.data.LineStop;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Immutable read-only view of a line definition ({@code lines.json}).
 * Internal service-to-MTR synchronization keys are intentionally not exposed.
 */
public final class LineView {
    public final String lineId;
    public final String numberingKey;
    public final String ja;
    public final String en;
    public final String zh;
    public final String ko;
    public final String ruby;
    public final String shape;
    public final String ringColor;
    public final String bgColor;
    public final String textColor;
    public final String transportMode;
    public final List<LineStopView> stops;
    public final List<LineServiceView> services;
    public final Set<Long> routeIds;
    public final Map<String, Object> extensions;

    public LineView(LineRecord src) {
        this.lineId = src.lineId;
        this.numberingKey = src.numberingKey;
        this.ja = src.names.ja;
        this.en = src.names.en;
        this.zh = src.names.zh;
        this.ko = src.names.ko;
        this.ruby = src.names.ruby;
        this.shape = src.shape;
        this.ringColor = src.ringColor;
        this.bgColor = src.bgColor;
        this.textColor = src.textColor;
        this.transportMode = src.transportMode;

        final List<LineStopView> stopViews = new ArrayList<>(src.stops.size());
        for (LineStop st : src.stops) stopViews.add(new LineStopView(st));
        this.stops = Collections.unmodifiableList(stopViews);

        final List<LineServiceView> svcViews = new ArrayList<>(src.services.size());
        for (LineService svc : src.services) svcViews.add(new LineServiceView(svc));
        this.services = Collections.unmodifiableList(svcViews);

        this.routeIds = src.routeIds;
        this.extensions = Collections.unmodifiableMap(src.extensions);
    }

    public String lineId() { return lineId; }
    public String numberingKey() { return numberingKey; }
    public String ja() { return ja; }
    public String en() { return en; }
    public String zh() { return zh; }
    public String ko() { return ko; }
    public String ruby() { return ruby; }
    public String shape() { return shape; }
    public String ringColor() { return ringColor; }
    public String bgColor() { return bgColor; }
    public String textColor() { return textColor; }
    public String transportMode() { return transportMode; }
    public boolean hasRoute(long routeId) { return routeIds.contains(routeId); }

    public LineStopView[] allStops() {
        return stops.toArray(new LineStopView[0]);
    }

    public LineServiceView[] allServices() {
        return services.toArray(new LineServiceView[0]);
    }

    public long[] routeIds() {
        final long[] out = new long[routeIds.size()];
        int i = 0;
        for (Long rid : routeIds) out[i++] = rid;
        return out;
    }
}
