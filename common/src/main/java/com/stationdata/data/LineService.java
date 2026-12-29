package com.stationdata.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * One train service/type under a {@link LineRecord} (e.g. Local, Express, F-Liner),
 * defining its multilingual names, direction(s), optional train lengths (carCounts),
 * which stations it stops at, and its MTR route attributes.
 *
 * <p>{@code mtrRouteIds} is strictly an internal synchronization map ({@code "DOWN:6" -> routeId})
 * used to update backing MTR Routes in-place; it must never be shown in UI or exposed via public API.
 */
public final class LineService {
    public static final String DIR_DOWN = "DOWN";
    public static final String DIR_UP = "UP";
    public static final String DIR_BOTH = "BOTH";

    public final String id;
    public final LocalizedNames names;
    public final String routeNameOverride;
    public final String color;
    public final String directionMode;
    public final List<Integer> carCounts;
    public final List<Long> stopStationIds;
    public final String routeType;
    public final boolean isLightRailRoute;
    public final boolean isHidden;
    public final boolean disableNextStationAnnouncements;
    public final String circularState;
    public final Map<String, Long> mtrRouteIds;

    public LineService(String id,
                       LocalizedNames names,
                       String routeNameOverride,
                       String color,
                       String directionMode,
                       List<Integer> carCounts,
                       List<Long> stopStationIds,
                       String routeType,
                       boolean isLightRailRoute,
                       boolean isHidden,
                       boolean disableNextStationAnnouncements,
                       String circularState,
                       Map<String, Long> mtrRouteIds) {
        final String cleanId = clean(id);
        this.id = cleanId.isEmpty() ? newServiceId() : cleanId;
        this.names = names == null ? LocalizedNames.EMPTY : names;
        this.routeNameOverride = clean(routeNameOverride);
        this.color = clean(color);
        this.directionMode = normalizeDirectionMode(directionMode);

        final Set<Integer> uniqueCars = new LinkedHashSet<>();
        if (carCounts != null) {
            for (Integer c : carCounts) {
                if (c != null && c > 0) {
                    uniqueCars.add(c);
                }
            }
        }
        this.carCounts = Collections.unmodifiableList(new ArrayList<>(uniqueCars));

        final List<Long> stopsCopy = new ArrayList<>();
        if (stopStationIds != null) {
            for (Long sid : stopStationIds) {
                if (sid != null && sid != 0L) {
                    stopsCopy.add(sid);
                }
            }
        }
        this.stopStationIds = Collections.unmodifiableList(stopsCopy);

        final String rt = clean(routeType);
        this.routeType = rt.isEmpty() ? "NORMAL" : rt;
        this.isLightRailRoute = isLightRailRoute;
        this.isHidden = isHidden;
        this.disableNextStationAnnouncements = disableNextStationAnnouncements;

        final String cs = clean(circularState);
        this.circularState = cs.isEmpty() ? "NONE" : cs;

        final Map<String, Long> ridMap = new LinkedHashMap<>();
        if (mtrRouteIds != null) {
            for (Map.Entry<String, Long> e : mtrRouteIds.entrySet()) {
                if (e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null && e.getValue() != 0L) {
                    ridMap.put(e.getKey().trim(), e.getValue());
                }
            }
        }
        this.mtrRouteIds = Collections.unmodifiableMap(ridMap);
    }

    public static String newServiceId() {
        return "svc_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    public static String routeSlotKey(boolean isUp, int carCount) {
        return (isUp ? DIR_UP : DIR_DOWN) + ":" + Math.max(0, carCount);
    }

    public static String normalizeDirectionMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return DIR_BOTH;
        }
        final String up = raw.trim().toUpperCase(Locale.ROOT);
        if (DIR_DOWN.equals(up) || DIR_UP.equals(up) || DIR_BOTH.equals(up)) {
            return up;
        }
        return DIR_BOTH;
    }

    public LineService withMtrRouteIds(Map<String, Long> nextMap) {
        return new LineService(
                id, names, routeNameOverride, color, directionMode, carCounts, stopStationIds,
                routeType, isLightRailRoute, isHidden, disableNextStationAnnouncements,
                circularState, nextMap
        );
    }

    public LineService withoutMtrRouteId(long deletedRouteId) {
        if (deletedRouteId == 0L || mtrRouteIds.isEmpty()) {
            return this;
        }
        boolean found = false;
        final Map<String, Long> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Long> e : mtrRouteIds.entrySet()) {
            if (e.getValue() == deletedRouteId) {
                found = true;
            } else {
                copy.put(e.getKey(), e.getValue());
            }
        }
        return found ? withMtrRouteIds(copy) : this;
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LineService that)) return false;
        return isLightRailRoute == that.isLightRailRoute
                && isHidden == that.isHidden
                && disableNextStationAnnouncements == that.disableNextStationAnnouncements
                && id.equals(that.id)
                && names.equals(that.names)
                && routeNameOverride.equals(that.routeNameOverride)
                && color.equals(that.color)
                && directionMode.equals(that.directionMode)
                && carCounts.equals(that.carCounts)
                && stopStationIds.equals(that.stopStationIds)
                && routeType.equals(that.routeType)
                && circularState.equals(that.circularState)
                && mtrRouteIds.equals(that.mtrRouteIds);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, names, routeNameOverride, color, directionMode, carCounts,
                stopStationIds, routeType, isLightRailRoute, isHidden,
                disableNextStationAnnouncements, circularState, mtrRouteIds);
    }
}
