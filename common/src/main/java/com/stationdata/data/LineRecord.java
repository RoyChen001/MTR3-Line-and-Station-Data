package com.stationdata.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Line-first definition keyed by an internal unique {@code lineId}.
 * Line names and {@code numberingKey} (line Numbering code, e.g. "F", "JY", "J") may duplicate across different lines.
 */
public final class LineRecord {
    public final String lineId;
    public final String numberingKey;
    /** Alias for {@link #numberingKey} kept for downstream view compatibility. */
    public final String symbol;
    public final LocalizedNames names;
    public final String shape;
    public final String ringColor;
    public final String bgColor;
    public final String textColor;
    public final String transportMode;
    public final List<LineStop> stops;
    public final List<LineService> services;
    public final Set<Long> routeIds;
    public final Map<String, Object> extensions;

    public LineRecord(String lineId,
                      String numberingKey,
                      LocalizedNames names,
                      String shape,
                      String ringColor,
                      String bgColor,
                      String textColor,
                      String transportMode,
                      List<LineStop> stops,
                      List<LineService> services,
                      Set<Long> routeIds,
                      Map<String, Object> extensions) {
        final String cleanId = clean(lineId);
        this.lineId = cleanId.isEmpty() ? newLineId() : cleanId;

        final String cleanNumKey = clean(numberingKey);
        this.numberingKey = StationNumbering.isDefaultKey(cleanNumKey) ? "" : cleanNumKey;
        this.symbol = this.numberingKey;
        this.names = names == null ? LocalizedNames.EMPTY : names;
        this.shape = clean(shape);
        this.ringColor = clean(ringColor);
        this.bgColor = clean(bgColor);
        this.textColor = clean(textColor);

        final String cleanMode = clean(transportMode);
        this.transportMode = cleanMode.isEmpty() ? "TRAIN" : cleanMode;

        final List<LineStop> stopsCopy = new ArrayList<>();
        if (stops != null) {
            for (LineStop s : stops) {
                if (s != null && (s.stationId != 0L || s.downPlatformId != 0L || s.upPlatformId != 0L)) {
                    stopsCopy.add(s);
                }
            }
        }
        this.stops = Collections.unmodifiableList(stopsCopy);

        final List<LineService> servicesCopy = new ArrayList<>();
        if (services != null) {
            for (LineService svc : services) {
                if (svc != null) {
                    servicesCopy.add(svc);
                }
            }
        }
        this.services = Collections.unmodifiableList(servicesCopy);

        final Set<Long> ids = new LinkedHashSet<>();
        if (routeIds != null) {
            for (Long rid : routeIds) {
                if (rid != null && rid != 0L) {
                    ids.add(rid);
                }
            }
        }
        for (LineService svc : this.services) {
            for (Long rid : svc.mtrRouteIds.values()) {
                if (rid != null && rid != 0L) {
                    ids.add(rid);
                }
            }
        }
        this.routeIds = Collections.unmodifiableSet(ids);

        final Map<String, Object> ext = new LinkedHashMap<>();
        if (extensions != null) {
            ext.putAll(extensions);
        }
        this.extensions = Collections.unmodifiableMap(ext);
    }

    public static String newLineId() {
        return "line_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    public LineRecord withServicesAndRoutes(List<LineService> nextServices, Set<Long> nextRouteIds) {
        return new LineRecord(
                lineId, numberingKey, names, shape, ringColor, bgColor, textColor,
                transportMode, stops, nextServices, nextRouteIds, extensions
        );
    }

    public String displayLabel() {
        final String base = names.primaryDisplay().isEmpty() ? lineId : names.primaryDisplay();
        return numberingKey.isEmpty() ? base : ("[" + numberingKey + "] " + base);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LineRecord that)) return false;
        return lineId.equals(that.lineId)
                && numberingKey.equals(that.numberingKey)
                && names.equals(that.names)
                && shape.equals(that.shape)
                && ringColor.equals(that.ringColor)
                && bgColor.equals(that.bgColor)
                && textColor.equals(that.textColor)
                && transportMode.equals(that.transportMode)
                && stops.equals(that.stops)
                && services.equals(that.services)
                && routeIds.equals(that.routeIds)
                && extensions.equals(that.extensions);
    }

    @Override
    public int hashCode() {
        return Objects.hash(lineId, numberingKey, names, shape, ringColor, bgColor, textColor,
                transportMode, stops, services, routeIds, extensions);
    }
}
