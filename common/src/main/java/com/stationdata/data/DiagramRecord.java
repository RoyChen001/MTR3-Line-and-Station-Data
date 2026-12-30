package com.stationdata.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Japanese-style railway timetable & train diagram (ダイヤ) bound to a {@link LineRecord}.
 *
 * <p>Holds individual {@link DiagramTrip} entries (each with its own service type, direction,
 * car count, and origin/destination), reusable {@link DiagramPattern} cycle templates, and
 * internal MTR synchronization bindings ({@code dispatchKey -> mtrRouteId / mtrDepotId}).
 */
public final class DiagramRecord {
    public final String diagramId;
    public final String lineId;
    public final String name;
    public final boolean active;
    public final long sourceDepotId;
    public final List<DiagramTrip> trips;
    public final List<DiagramPattern> patterns;
    public final Map<String, Long> routeBindings; // dispatchKey -> mtrRouteId
    public final Map<String, Long> depotBindings; // dispatchKey -> mtrDepotId
    public final Map<String, List<Long>> sidingAssignments; // dispatchKey -> exclusively assigned sidingIds

    public DiagramRecord(String diagramId,
                         String lineId,
                         String name,
                         boolean active,
                         List<DiagramTrip> trips,
                         List<DiagramPattern> patterns,
                         Map<String, Long> routeBindings,
                         Map<String, Long> depotBindings) {
        this(diagramId, lineId, name, active, 0L, trips, patterns, routeBindings, depotBindings, Collections.emptyMap());
    }

    public DiagramRecord(String diagramId,
                         String lineId,
                         String name,
                         boolean active,
                         long sourceDepotId,
                         List<DiagramTrip> trips,
                         List<DiagramPattern> patterns,
                         Map<String, Long> routeBindings,
                         Map<String, Long> depotBindings) {
        this(diagramId, lineId, name, active, sourceDepotId, trips, patterns, routeBindings, depotBindings, Collections.emptyMap());
    }

    public DiagramRecord(String diagramId,
                         String lineId,
                         String name,
                         boolean active,
                         long sourceDepotId,
                         List<DiagramTrip> trips,
                         List<DiagramPattern> patterns,
                         Map<String, Long> routeBindings,
                         Map<String, Long> depotBindings,
                         Map<String, List<Long>> sidingAssignments) {
        final String did = diagramId == null ? "" : diagramId.trim();
        this.diagramId = did.isEmpty() ? newDiagramId() : did;
        this.lineId = lineId == null ? "" : lineId.trim();
        this.name = name == null ? "" : name.trim();
        this.active = active;
        this.sourceDepotId = sourceDepotId;

        final List<DiagramTrip> tripCopy = new ArrayList<>();
        if (trips != null) {
            for (DiagramTrip t : trips) {
                if (t != null) tripCopy.add(t);
            }
        }
        tripCopy.sort(Comparator.comparingInt(t -> t.departureSeconds));
        this.trips = Collections.unmodifiableList(tripCopy);

        final List<DiagramPattern> patCopy = new ArrayList<>();
        if (patterns != null) {
            for (DiagramPattern p : patterns) {
                if (p != null) patCopy.add(p);
            }
        }
        this.patterns = Collections.unmodifiableList(patCopy);

        this.routeBindings = freezeIdMap(routeBindings);
        this.depotBindings = freezeIdMap(depotBindings);
        this.sidingAssignments = freezeSidingMap(sidingAssignments);
    }

    public static String newDiagramId() {
        return "dia_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    public String displayLabel() {
        return !name.isEmpty() ? name : diagramId;
    }

    public DiagramRecord withBindings(Map<String, Long> nextRoutes, Map<String, Long> nextDepots) {
        return new DiagramRecord(diagramId, lineId, name, active, sourceDepotId, trips, patterns,
                nextRoutes, nextDepots, sidingAssignments);
    }

    public DiagramRecord withBindingsAndSidings(Map<String, Long> nextRoutes,
                                                Map<String, Long> nextDepots,
                                                Map<String, List<Long>> nextSidings) {
        return new DiagramRecord(diagramId, lineId, name, active, sourceDepotId, trips, patterns,
                nextRoutes, nextDepots, nextSidings);
    }

    public DiagramRecord withActive(boolean nextActive) {
        return new DiagramRecord(diagramId, lineId, name, nextActive, sourceDepotId, trips, patterns,
                routeBindings, depotBindings, sidingAssignments);
    }

    public DiagramRecord withSourceDepotId(long nextSourceDepotId) {
        return new DiagramRecord(diagramId, lineId, name, active, nextSourceDepotId, trips, patterns,
                routeBindings, depotBindings, sidingAssignments);
    }

    private static Map<String, List<Long>> freezeSidingMap(Map<String, List<Long>> src) {
        if (src == null || src.isEmpty()) {
            return Collections.emptyMap();
        }
        final Map<String, List<Long>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, List<Long>> e : src.entrySet()) {
            if (e.getKey() == null || e.getKey().isBlank() || e.getValue() == null || e.getValue().isEmpty()) {
                continue;
            }
            final List<Long> list = new ArrayList<>();
            for (Long sid : e.getValue()) {
                if (sid != null && sid != 0L && !list.contains(sid)) {
                    list.add(sid);
                }
            }
            if (!list.isEmpty()) {
                copy.put(e.getKey().trim(), Collections.unmodifiableList(list));
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Map<String, Long> freezeIdMap(Map<String, Long> src) {
        if (src == null || src.isEmpty()) {
            return Collections.emptyMap();
        }
        final Map<String, Long> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Long> e : src.entrySet()) {
            if (e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null && e.getValue() != 0L) {
                copy.put(e.getKey().trim(), e.getValue());
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DiagramRecord that)) return false;
        return active == that.active
                && sourceDepotId == that.sourceDepotId
                && diagramId.equals(that.diagramId)
                && lineId.equals(that.lineId)
                && name.equals(that.name)
                && trips.equals(that.trips)
                && patterns.equals(that.patterns)
                && routeBindings.equals(that.routeBindings)
                && depotBindings.equals(that.depotBindings)
                && sidingAssignments.equals(that.sidingAssignments);
    }

    @Override
    public int hashCode() {
        return Objects.hash(diagramId, lineId, name, active, sourceDepotId, trips, patterns,
                routeBindings, depotBindings, sidingAssignments);
    }
}
