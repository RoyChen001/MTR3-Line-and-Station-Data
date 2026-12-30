package com.stationdata.core;

import com.stationdata.data.DiagramRecord;
import com.stationdata.data.LineRecord;
import com.stationdata.data.LineService;
import com.stationdata.data.LocalizedNames;
import com.stationdata.data.StationArea;
import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationRecord;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Server-side station & line store backed by {@code <world>/data/stationdata/{stations,lines}.json}.
 * Pure Java (no Minecraft runtime dependency) so every deduplication, reconciliation, and persistence
 * invariant is directly unit-testable.
 */
public final class StationDataStore {

    public static final String STATIONS_FILE = "stations.json";
    public static final String LINES_FILE = "lines.json";
    public static final String DIAGRAMS_FILE = "diagrams.json";

    /** Minimal snapshot of one MTR Station used during real-time reconciliation. */
    public static final class MtrStationBrief {
        public final long id;
        public final String name;
        public final StationArea mtrRect; // nullable if corners are null in MTR

        public MtrStationBrief(long id, String name, StationArea mtrRect) {
            this.id = id;
            this.name = name == null ? "" : name;
            this.mtrRect = mtrRect;
        }
    }

    /** Result of reconciling one dimension's MTR stations against this store. */
    public static final class ReconcileResult {
        public final boolean changed;
        public final int added;
        public final int updated;
        public final int removed;
        public final StationDataSnapshot snapshot;

        public ReconcileResult(boolean changed, int added, int updated, int removed, StationDataSnapshot snapshot) {
            this.changed = changed;
            this.added = added;
            this.updated = updated;
            this.removed = removed;
            this.snapshot = snapshot;
        }
    }

    private final Path dataDir;
    private final AtomicLong versionCounter = new AtomicLong(0L);
    private final Map<Long, StationRecord> stations = new LinkedHashMap<>();
    private final Map<String, LineRecord> lines = new LinkedHashMap<>();
    private final Map<String, DiagramRecord> diagrams = new LinkedHashMap<>();
    private final Map<Long, String> routeIdToLineId = new HashMap<>();
    private volatile StationDataSnapshot snapshot = StationDataSnapshot.EMPTY;

    public StationDataStore(Path dataDir) {
        this.dataDir = Objects.requireNonNull(dataDir, "dataDir");
    }

    public Path dataDir() {
        return dataDir;
    }

    public StationDataSnapshot snapshot() {
        return snapshot;
    }

    /**
     * Loads stations.json and lines.json from disk (creating directory/empty files if absent).
     */
    public synchronized StationDataSnapshot loadFromDisk() throws IOException {
        Files.createDirectories(dataDir);
        stations.clear();
        lines.clear();
        diagrams.clear();

        final Path stPath = dataDir.resolve(STATIONS_FILE);
        if (Files.isRegularFile(stPath)) {
            final String raw = Files.readString(stPath, StandardCharsets.UTF_8);
            stations.putAll(StationDataSnapshot.parseStationsJson(raw));
        }

        final Path lnPath = dataDir.resolve(LINES_FILE);
        if (Files.isRegularFile(lnPath)) {
            final String raw = Files.readString(lnPath, StandardCharsets.UTF_8);
            lines.putAll(StationDataSnapshot.parseLinesJson(raw));
        }

        final Path diaPath = dataDir.resolve(DIAGRAMS_FILE);
        if (Files.isRegularFile(diaPath)) {
            final String raw = Files.readString(diaPath, StandardCharsets.UTF_8);
            diagrams.putAll(StationDataSnapshot.parseDiagramsJson(raw));
        }

        rebuildSnapshot();
        if (!Files.exists(stPath)) {
            writeStationsFile();
        }
        if (!Files.exists(lnPath)) {
            writeLinesFile();
        }
        if (!Files.exists(diaPath)) {
            writeDiagramsFile();
        }
        return snapshot;
    }

    /**
     * Real-time reconciliation against MTR's live station list for one dimension:
     * - New MTR stationId -> auto-added (never duplicated on repeated calls).
     * - Existing stationId -> preserves all user fields (zh/ko/ruby/numberings/interchangeGroup);
     *   syncs external MTR rename (ja/en) or external single-rectangle corner drag.
     * - Deleted MTR stationId (belonging to this dimension) -> removed in real time.
     */
    public synchronized ReconcileResult reconcileDimension(String dimension, List<MtrStationBrief> mtrStations) throws IOException {
        final String dim = dimension == null ? "" : dimension.trim();
        final Map<Long, MtrStationBrief> liveById = new LinkedHashMap<>();
        if (mtrStations != null) {
            for (MtrStationBrief brief : mtrStations) {
                if (brief != null && brief.id != 0L) {
                    liveById.put(brief.id, brief);
                }
            }
        }

        int added = 0;
        int updated = 0;
        int removed = 0;

        // 1. Add missing stations or sync external edits on existing stations
        for (MtrStationBrief live : liveById.values()) {
            final StationRecord existing = stations.get(live.id);
            if (existing == null) {
                final LocalizedNames parsedNames = LocalizedNames.parseFromMtr(live.name);
                final List<StationArea> initAreas = live.mtrRect != null
                        ? List.of(live.mtrRect)
                        : Collections.emptyList();
                final StationRecord created = new StationRecord(
                        live.id,
                        dim,
                        parsedNames,
                        Collections.emptyList(),
                        initAreas,
                        Collections.emptyList()
                );
                stations.put(live.id, created);
                added++;
            } else {
                StationRecord next = existing;
                boolean recordChanged = false;

                // Record dimension if previously unknown
                if (next.dimension.isEmpty() && !dim.isEmpty()) {
                    next = next.withDimension(dim);
                    recordChanged = true;
                }

                // External rename detection: if MTR name differs from our canonical bilingual projection,
                // update ja/en while preserving user-filled zh/ko/ruby/numberings/connectedStationIds.
                final String expectedMtr = next.names.toMtrBilingual();
                if (!live.name.isEmpty() && !live.name.equals(expectedMtr)) {
                    final LocalizedNames parsed = LocalizedNames.parseFromMtr(live.name);
                    final LocalizedNames merged = next.names.withMtrJaEn(
                            parsed.ja.isEmpty() ? next.names.ja : parsed.ja,
                            parsed.en.isEmpty() ? next.names.en : parsed.en
                    );
                    if (!merged.equals(next.names)) {
                        next = next.withNames(merged);
                        recordChanged = true;
                    }
                }

                // External corner drag on MTR dashboard:
                // - If station has 0 areas, adopt MTR's corners.
                // - If station has exactly 1 area and MTR XZ corners differ, update XZ while preserving Y range.
                // - If station has 2+ composite areas (L/T-shaped), keep composite areas intact.
                if (live.mtrRect != null) {
                    if (next.areas.isEmpty()) {
                        next = next.withAreas(List.of(live.mtrRect));
                        recordChanged = true;
                    } else if (next.areas.size() == 1 && !next.areas.get(0).sameXZ(live.mtrRect)) {
                        final StationArea prev = next.areas.get(0);
                        next = next.withAreas(List.of(new StationArea(
                                live.mtrRect.minX, prev.minY, live.mtrRect.minZ,
                                live.mtrRect.maxX, prev.maxY, live.mtrRect.maxZ)));
                        recordChanged = true;
                    }
                }

                if (recordChanged) {
                    stations.put(live.id, next);
                    updated++;
                }
            }
        }

        // 2. Real-time removal for stations deleted in MTR (scoped strictly to this dimension).
        // Records without a recorded dimension are NOT pruned during single-dimension reconciliation
        // to avoid falsely deleting manual entries belonging to another dimension; use
        // pruneUnassignedMissing(allLiveIds) after scanning all loaded dimensions instead.
        final Set<Long> toRemove = new HashSet<>();
        for (StationRecord rec : stations.values()) {
            if (!liveById.containsKey(rec.stationId)) {
                if (dim.isEmpty() || rec.dimension.equals(dim)) {
                    toRemove.add(rec.stationId);
                }
            }
        }
        for (Long id : toRemove) {
            stations.remove(id);
            removed++;
        }
        if (!toRemove.isEmpty()) {
            removeDanglingConnections(toRemove);
        }

        final boolean changed = (added > 0 || updated > 0 || removed > 0);
        if (changed) {
            rebuildSnapshot();
            writeStationsFile();
        }
        return new ReconcileResult(changed, added, updated, removed, snapshot);
    }

    /**
     * Removes records whose {@code dimension} is empty and whose {@code stationId} does not exist
     * in any loaded dimension. Safe to call after scanning all dimensions in a server tick/startup.
     */
    public synchronized int pruneUnassignedMissing(Set<Long> allLiveStationIds) throws IOException {
        final Set<Long> live = allLiveStationIds == null ? Collections.emptySet() : allLiveStationIds;
        final Set<Long> toRemove = new HashSet<>();
        for (StationRecord rec : stations.values()) {
            if (rec.dimension.isEmpty() && !live.contains(rec.stationId)) {
                toRemove.add(rec.stationId);
            }
        }
        if (toRemove.isEmpty()) {
            return 0;
        }
        for (Long id : toRemove) {
            stations.remove(id);
        }
        rebuildSnapshot();
        writeStationsFile();
        return toRemove.size();
    }

    /**
     * Upserts a station record (e.g. from StationEditorScreen C2S save or /stationdata bounds)
     * and persists stations.json immediately.
     */
    public synchronized StationDataSnapshot upsertStation(StationRecord record) throws IOException {
        Objects.requireNonNull(record, "record");
        stations.put(record.stationId, record);
        rebuildSnapshot();
        writeStationsFile();
        return snapshot;
    }

    /**
     * Upserts a station record and automatically keeps {@code connectedStationIds} symmetric:
     * adding B to A also adds A to B; removing B from A also removes A from B.
     */
    public synchronized StationDataSnapshot upsertStationWithBidirectionalLinks(StationRecord record) throws IOException {
        Objects.requireNonNull(record, "record");
        final StationRecord previous = stations.get(record.stationId);
        final Set<Long> oldLinks = previous != null ? new LinkedHashSet<>(previous.connectedStationIds) : Collections.emptySet();
        final Set<Long> newLinks = new LinkedHashSet<>(record.connectedStationIds);

        stations.put(record.stationId, record);

        // Added links: ensure target station also links back to record.stationId
        for (Long targetId : newLinks) {
            if (!oldLinks.contains(targetId)) {
                final StationRecord target = stations.get(targetId);
                if (target != null && !target.connectedStationIds.contains(record.stationId)) {
                    final List<Long> nextConn = new ArrayList<>(target.connectedStationIds);
                    nextConn.add(record.stationId);
                    stations.put(targetId, target.withConnectedStationIds(nextConn));
                }
            }
        }

        // Removed links: remove record.stationId from former target stations
        for (Long formerId : oldLinks) {
            if (!newLinks.contains(formerId)) {
                final StationRecord target = stations.get(formerId);
                if (target != null && target.connectedStationIds.contains(record.stationId)) {
                    final List<Long> nextConn = new ArrayList<>(target.connectedStationIds);
                    nextConn.remove(record.stationId);
                    stations.put(formerId, target.withConnectedStationIds(nextConn));
                }
            }
        }

        rebuildSnapshot();
        writeStationsFile();
        return snapshot;
    }

    /**
     * Removes a station record immediately when deleted in MTR.
     */
    public synchronized boolean removeStation(long stationId) throws IOException {
        if (stations.remove(stationId) != null) {
            removeDanglingConnections(Set.of(stationId));
            rebuildSnapshot();
            writeStationsFile();
            return true;
        }
        return false;
    }

    private void removeDanglingConnections(Set<Long> deletedStationIds) {
        if (deletedStationIds == null || deletedStationIds.isEmpty()) {
            return;
        }
        for (Map.Entry<Long, StationRecord> entry : new ArrayList<>(stations.entrySet())) {
            final StationRecord rec = entry.getValue();
            if (rec.connectedStationIds.isEmpty()) continue;
            boolean dirty = false;
            final List<Long> filtered = new ArrayList<>(rec.connectedStationIds.size());
            for (Long cid : rec.connectedStationIds) {
                if (deletedStationIds.contains(cid)) {
                    dirty = true;
                } else {
                    filtered.add(cid);
                }
            }
            if (dirty) {
                stations.put(entry.getKey(), rec.withConnectedStationIds(filtered));
            }
        }
    }

    public synchronized StationDataSnapshot upsertLine(LineRecord line) throws IOException {
        Objects.requireNonNull(line, "line");
        lines.put(line.lineId, line);
        rebuildSnapshot();
        writeLinesFile();
        return snapshot;
    }

    /**
     * Replaces a line record by internal {@code lineId} and persists lines.json.
     */
    public synchronized StationDataSnapshot replaceLine(String oldLineId, LineRecord line) throws IOException {
        Objects.requireNonNull(line, "line");
        if (oldLineId != null && !oldLineId.isBlank() && !oldLineId.equals(line.lineId)) {
            lines.remove(oldLineId.trim());
        }
        lines.put(line.lineId, line);
        rebuildSnapshot();
        writeLinesFile();
        return snapshot;
    }

    /**
     * Removes a line record by {@code lineId} and persists lines.json.
     */
    public synchronized boolean removeLine(String lineId) throws IOException {
        if (lineId == null || lineId.isBlank()) {
            return false;
        }
        if (lines.remove(lineId.trim()) != null) {
            rebuildSnapshot();
            writeLinesFile();
            return true;
        }
        return false;
    }

    /**
     * Event-driven O(1) cleanup when an MTR Route is deleted:
     * looks up {@code routeId} in {@code routeIdToLineId}, clears the matching internal
     * {@code LineService.mtrRouteId} and removes it from {@code routeIds}.
     * Does nothing and avoids disk writes if the deleted route is not tracked.
     */
    public synchronized boolean onMtrRouteDeleted(long routeId) throws IOException {
        if (routeId == 0L) {
            return false;
        }
        final String lineId = routeIdToLineId.get(routeId);
        if (lineId == null) {
            return false;
        }
        final LineRecord existing = lines.get(lineId);
        if (existing == null) {
            routeIdToLineId.remove(routeId);
            return false;
        }
        boolean modified = false;
        final List<LineService> nextServices = new ArrayList<>(existing.services.size());
        for (LineService svc : existing.services) {
            final LineService cleaned = svc.withoutMtrRouteId(routeId);
            if (cleaned != svc) {
                modified = true;
            }
            nextServices.add(cleaned);
        }
        final Set<Long> nextRouteIds = new LinkedHashSet<>(existing.routeIds);
        if (nextRouteIds.remove(routeId)) {
            modified = true;
        }
        if (!modified) {
            return false;
        }
        lines.put(lineId, existing.withServicesAndRoutes(nextServices, nextRouteIds));
        rebuildSnapshot();
        writeLinesFile();
        return true;
    }

    public synchronized StationDataSnapshot replaceDiagram(DiagramRecord record) throws IOException {
        Objects.requireNonNull(record, "record");
        if (record.active && !record.lineId.isEmpty()) {
            for (Map.Entry<String, DiagramRecord> e : new ArrayList<>(diagrams.entrySet())) {
                final DiagramRecord other = e.getValue();
                if (record.lineId.equals(other.lineId) && !other.diagramId.equals(record.diagramId) && other.active) {
                    diagrams.put(other.diagramId, other.withActive(false));
                }
            }
        }
        diagrams.put(record.diagramId, record);
        rebuildSnapshot();
        writeDiagramsFile();
        return snapshot;
    }

    public synchronized boolean removeDiagram(String diagramId) throws IOException {
        if (diagramId == null || diagramId.isBlank()) {
            return false;
        }
        final DiagramRecord removed = diagrams.remove(diagramId.trim());
        if (removed == null) {
            return false;
        }
        rebuildSnapshot();
        writeDiagramsFile();
        return true;
    }

    private void rebuildSnapshot() {
        routeIdToLineId.clear();
        for (LineRecord line : lines.values()) {
            for (Long rid : line.routeIds) {
                if (rid != null && rid != 0L) {
                    routeIdToLineId.putIfAbsent(rid, line.lineId);
                }
            }
        }
        final long nextVer = versionCounter.incrementAndGet();
        this.snapshot = new StationDataSnapshot(
                nextVer,
                new LinkedHashMap<>(stations),
                new LinkedHashMap<>(lines),
                new LinkedHashMap<>(diagrams)
        );
    }

    private void writeStationsFile() throws IOException {
        writeAtomically(dataDir.resolve(STATIONS_FILE), snapshot.stationsToJson());
    }

    private void writeLinesFile() throws IOException {
        writeAtomically(dataDir.resolve(LINES_FILE), snapshot.linesToJson());
    }

    private void writeDiagramsFile() throws IOException {
        writeAtomically(dataDir.resolve(DIAGRAMS_FILE), snapshot.diagramsToJson());
    }

    private static void writeAtomically(Path target, String content) throws IOException {
        Files.createDirectories(target.getParent());
        final Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException fallback) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Utility for building a quick list copy. */
    public static List<StationArea> copyAreasWithAdded(List<StationArea> base, StationArea extra) {
        final List<StationArea> out = new ArrayList<>(base == null ? Collections.emptyList() : base);
        if (extra != null) {
            out.add(extra);
        }
        return out;
    }
}
