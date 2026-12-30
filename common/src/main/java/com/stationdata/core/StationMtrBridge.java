package com.stationdata.core;

import com.stationdata.StationDataMod;
import com.stationdata.data.LineRecord;
import com.stationdata.data.LineService;
import com.stationdata.data.LineStop;
import com.stationdata.data.LocalizedNames;
import com.stationdata.data.StationArea;
import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationRecord;
import io.netty.buffer.Unpooled;
import mtr.Registry;
import mtr.client.ClientData;
import mtr.data.AreaBase;
import mtr.data.DataCache;
import mtr.data.RailwayData;
import mtr.data.Route;
import mtr.data.RouteType;
import mtr.data.Station;
import mtr.data.TransportMode;
import mtr.packet.IPacket;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Tuple;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bidirectional real-time bridge between {@link StationDataStore} and MTR 3's {@link RailwayData} / {@link ClientData}.
 */
public final class StationMtrBridge {

    private static final ThreadLocal<Integer> SUPPRESS_HOOK_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final Map<DataCache, ServerLevel> CACHE_TO_LEVEL = new ConcurrentHashMap<>();
    private static volatile MinecraftServer activeServer;
    private static volatile boolean pendingReconcileAll = false;

    private StationMtrBridge() {
    }

    public static boolean isApplyingToMtr() {
        return SUPPRESS_HOOK_DEPTH.get() > 0;
    }

    private static void enterSuppressHook() {
        SUPPRESS_HOOK_DEPTH.set(SUPPRESS_HOOK_DEPTH.get() + 1);
    }

    private static void exitSuppressHook() {
        final int next = SUPPRESS_HOOK_DEPTH.get() - 1;
        SUPPRESS_HOOK_DEPTH.set(Math.max(0, next));
    }

    public static void attachServer(MinecraftServer server) {
        activeServer = server;
        pendingReconcileAll = false;
        CACHE_TO_LEVEL.clear();
    }

    public static void detachServer() {
        activeServer = null;
        pendingReconcileAll = false;
        CACHE_TO_LEVEL.clear();
    }

    public static boolean consumePendingReconcile() {
        if (pendingReconcileAll) {
            pendingReconcileAll = false;
            return true;
        }
        return false;
    }

    /**
     * Called from {@code MixinDataCache} on {@code DataCache.sync()} tail.
     * Immediately reconciles the corresponding server dimension if MTR stations changed.
     *
     * <p>CRITICAL: Never call {@link RailwayData#getInstance} inside this callback!
     * During world/dimension load, {@code DimensionDataStorage.computeIfAbsent} invokes
     * {@code RailwayData.load() -> dataCache.sync()} BEFORE caching the {@code RailwayData}
     * instance, so calling {@code RailwayData.getInstance()} here causes infinite recursion
     * and {@link StackOverflowError}.
     */
    public static void onDataCacheSynced(DataCache cache) {
        if (cache == null || isApplyingToMtr()) {
            return;
        }
        final MinecraftServer server = activeServer;
        if (server == null || !server.isSameThread()) {
            return;
        }
        final ServerLevel level = CACHE_TO_LEVEL.get(cache);
        if (level == null) {
            // Unregistered server-thread DataCache (e.g. a dimension loading RailwayData for the first time).
            // Defer registration and reconciliation safely to the next server tick after load() finishes.
            pendingReconcileAll = true;
            return;
        }
        reconcileLevel(server, level, true);
    }

    /**
     * Full alignment across all loaded dimensions:
     * 1. Reconciles all loaded dimensions against stations.json (adds missing MTR stations, removes deleted ones).
     * 2. Prunes any unassigned-dimension manual records that do not exist in any loaded dimension.
     * 3. Optionally injects canonical names & multi-area enclosing bounds from StationData into MTR stations.
     */
    public static void reconcileAllLevels(MinecraftServer server, boolean injectIntoMtr, boolean broadcastClients) {
        if (server == null) {
            return;
        }
        final StationDataStore store = StationDataRuntime.serverStore();
        if (store == null) {
            return;
        }
        enterSuppressHook();
        try {
            boolean anyChanged = false;
            final Set<Long> allLiveIds = new HashSet<>();
            for (ServerLevel level : server.getAllLevels()) {
                final RailwayData rd = RailwayData.getInstance(level);
                if (rd != null) {
                    CACHE_TO_LEVEL.put(rd.dataCache, level);
                    for (Station st : rd.stations) {
                        if (st != null && st.id != 0L) {
                            allLiveIds.add(st.id);
                        }
                    }
                    if (reconcileLevelInternal(store, level, rd)) {
                        anyChanged = true;
                    }
                    if (injectIntoMtr) {
                        injectAllIntoLevelMtr(level, rd, store.snapshot(), broadcastClients);
                    }
                }
            }
            try {
                final int pruned = store.pruneUnassignedMissing(allLiveIds);
                if (pruned > 0) {
                    StationDataMod.LOGGER.info("[StationData] Pruned {} missing unassigned station(s)", pruned);
                    anyChanged = true;
                }
            } catch (IOException e) {
                StationDataMod.LOGGER.error("[StationData] Failed to prune unassigned stations: {}", e.toString());
            }
            StationDataRuntime.updateServerSnapshot(store.snapshot());
            if (broadcastClients && (anyChanged || injectIntoMtr)) {
                StationDataNetwork.broadcastSnapshot(server, store.snapshot());
            }
        } finally {
            exitSuppressHook();
        }
    }

    public static boolean reconcileLevel(MinecraftServer server, ServerLevel level, boolean broadcastClients) {
        final StationDataStore store = StationDataRuntime.serverStore();
        if (store == null || level == null) {
            return false;
        }
        enterSuppressHook();
        try {
            final RailwayData rd = RailwayData.getInstance(level);
            if (rd == null) {
                return false;
            }
            CACHE_TO_LEVEL.put(rd.dataCache, level);
            final boolean changed = reconcileLevelInternal(store, level, rd);
            if (changed) {
                StationDataRuntime.updateServerSnapshot(store.snapshot());
                if (broadcastClients && server != null) {
                    StationDataNetwork.broadcastSnapshot(server, store.snapshot());
                }
            }
            return changed;
        } finally {
            exitSuppressHook();
        }
    }

    private static boolean reconcileLevelInternal(StationDataStore store, ServerLevel level, RailwayData rd) {
        final String dim = level.dimension().location().toString();
        final List<StationDataStore.MtrStationBrief> briefs = new ArrayList<>(rd.stations.size());
        for (Station st : rd.stations) {
            if (st == null) continue;
            StationArea rect = null;
            if (AreaBase.nonNullCorners(st)) {
                rect = new StationArea(st.corner1.getA(), st.corner1.getB(), st.corner2.getA(), st.corner2.getB());
            }
            briefs.add(new StationDataStore.MtrStationBrief(st.id, st.name, rect));
        }
        try {
            final StationDataStore.ReconcileResult res = store.reconcileDimension(dim, briefs);
            if (res.changed) {
                StationDataMod.LOGGER.info("[StationData] Real-time sync {}: +{} ~{} -{} (total={})",
                        dim, res.added, res.updated, res.removed, res.snapshot.stations.size());
            }
            return res.changed;
        } catch (IOException e) {
            StationDataMod.LOGGER.error("[StationData] Failed to reconcile dimension {}: {}", dim, e.toString());
            return false;
        }
    }

    /**
     * Injects a single station's canonical bilingual name, enclosing AABB bounds, and optional color/zone
     * into MTR 3's RailwayData, syncs DataCache, and broadcasts MTR update packets to all players in the level.
     */
    public static boolean applyStationToMtr(MinecraftServer server,
                                            ServerLevel preferredLevel,
                                            StationRecord record,
                                            Integer newColor,
                                            Integer newZone,
                                            boolean broadcastMtrPackets) {
        return applyStationToMtr(server, preferredLevel, record, newColor, newZone, broadcastMtrPackets, false);
    }

    public static boolean applyStationToMtr(MinecraftServer server,
                                            ServerLevel preferredLevel,
                                            StationRecord record,
                                            Integer newColor,
                                            Integer newZone,
                                            boolean broadcastMtrPackets,
                                            boolean createIfMissing) {
        if (server == null || record == null) {
            return false;
        }
        enterSuppressHook();
        try {
            ServerLevel targetLevel = null;
            RailwayData targetRd = null;
            Station targetStation = null;
            boolean created = false;

            if (preferredLevel != null) {
                final RailwayData rd = RailwayData.getInstance(preferredLevel);
                if (rd != null) {
                    CACHE_TO_LEVEL.put(rd.dataCache, preferredLevel);
                    final Station st = rd.dataCache.stationIdMap.get(record.stationId);
                    if (st != null) {
                        targetLevel = preferredLevel;
                        targetRd = rd;
                        targetStation = st;
                    }
                }
            }
            if (targetStation == null) {
                for (ServerLevel lvl : server.getAllLevels()) {
                    final RailwayData rd = RailwayData.getInstance(lvl);
                    if (rd == null) continue;
                    CACHE_TO_LEVEL.put(rd.dataCache, lvl);
                    final Station st = rd.dataCache.stationIdMap.get(record.stationId);
                    if (st != null) {
                        targetLevel = lvl;
                        targetRd = rd;
                        targetStation = st;
                        break;
                    }
                }
            }
            if (targetStation == null && createIfMissing) {
                final ServerLevel createLevel = preferredLevel != null ? preferredLevel : server.overworld();
                final RailwayData rd = createLevel != null ? RailwayData.getInstance(createLevel) : null;
                if (rd != null) {
                    CACHE_TO_LEVEL.put(rd.dataCache, createLevel);
                    targetLevel = createLevel;
                    targetRd = rd;
                    targetStation = new Station(record.stationId);
                    rd.stations.add(targetStation);
                    created = true;
                }
            }
            if (targetStation == null) {
                return false;
            }

            final boolean changed = applySingleStationInternal(targetLevel, targetStation, record, newColor, newZone, broadcastMtrPackets, created);
            if (changed || created) {
                targetRd.setDirty();
                targetRd.dataCache.sync();
            }
            return true;
        } finally {
            exitSuppressHook();
        }
    }

    public static void injectAllIntoLevelMtr(ServerLevel level, RailwayData rd, StationDataSnapshot snapshot, boolean broadcastMtrPackets) {
        if (level == null || rd == null || snapshot == null) {
            return;
        }
        enterSuppressHook();
        try {
            boolean anyChanged = false;
            for (Station st : rd.stations) {
                if (st == null) continue;
                final StationRecord rec = snapshot.station(st.id);
                if (rec == null) continue;
                if (applySingleStationInternal(level, st, rec, null, null, broadcastMtrPackets, false)) {
                    anyChanged = true;
                }
            }
            if (anyChanged) {
                rd.setDirty();
                rd.dataCache.sync();
            }
        } finally {
            exitSuppressHook();
        }
    }

    private static boolean applySingleStationInternal(ServerLevel level,
                                                      Station station,
                                                      StationRecord record,
                                                      Integer newColor,
                                                      Integer newZone,
                                                      boolean broadcastMtrPackets,
                                                      boolean forceBroadcastNameColor) {
        boolean modified = false;

        final String targetName = record.names.toMtrBilingual();
        boolean nameOrColorChanged = forceBroadcastNameColor;
        if (!targetName.isEmpty() && !targetName.equals(station.name)) {
            station.name = targetName;
            nameOrColorChanged = true;
        }
        if (newColor != null && (newColor & 0xFFFFFF) != (station.color & 0xFFFFFF)) {
            station.color = newColor & 0xFFFFFF;
            nameOrColorChanged = true;
        }
        if (nameOrColorChanged) {
            modified = true;
            if (broadcastMtrPackets) {
                station.setNameColor(buf -> broadcastToLevel(level, IPacket.PACKET_UPDATE_STATION, buf));
            }
        }

        final StationArea bounds = record.enclosingBounds();
        if (bounds != null) {
            final boolean cornersMatch = AreaBase.nonNullCorners(station)
                    && Math.min(station.corner1.getA(), station.corner2.getA()) == bounds.minX
                    && Math.max(station.corner1.getA(), station.corner2.getA()) == bounds.maxX
                    && Math.min(station.corner1.getB(), station.corner2.getB()) == bounds.minZ
                    && Math.max(station.corner1.getB(), station.corner2.getB()) == bounds.maxZ;
            if (!cornersMatch) {
                station.corner1 = new Tuple<>(bounds.minX, bounds.minZ);
                station.corner2 = new Tuple<>(bounds.maxX, bounds.maxZ);
                modified = true;
                if (broadcastMtrPackets) {
                    station.setCorners(buf -> broadcastToLevel(level, IPacket.PACKET_UPDATE_STATION, buf));
                }
            }
        }

        if (newZone != null && station.zone != newZone) {
            station.zone = newZone;
            modified = true;
            if (broadcastMtrPackets) {
                station.setZone(buf -> broadcastToLevel(level, IPacket.PACKET_UPDATE_STATION, buf));
            }
        }

        return modified;
    }

    /**
     * Event-driven O(1) handler invoked when MTR deletes a Route on the server.
     * Unbinds the deleted routeId from lines.json only if tracked; zero overhead otherwise.
     */
    public static void onMtrRouteDeleted(MinecraftServer server, long routeId) {
        if (server == null || routeId == 0L) {
            return;
        }
        final StationDataStore store = StationDataRuntime.serverStore();
        if (store == null) {
            return;
        }
        try {
            if (store.onMtrRouteDeleted(routeId)) {
                final StationDataSnapshot next = store.snapshot();
                StationDataRuntime.updateServerSnapshot(next);
                StationDataNetwork.broadcastSnapshot(server, next);
            }
        } catch (IOException e) {
            StationDataMod.LOGGER.error("[StationData] Failed to unbind deleted MTR route {}: {}", routeId, e.toString());
        }
    }

    /**
     * Syncs all {@link LineService} patterns under a {@link LineRecord} back to MTR's {@link RailwayData#routes}.
     * Expands each service across its configured direction(s) (DOWN/UP/BOTH) and optional carCounts,
     * resolving per-car-count platforms with fallback to each station's default platform,
     * names each MTR Route as "LineName ServiceName" (with direction/car suffix when expanded),
     * updates existing Routes in-place, and broadcasts updates to clients.
     */
    public static LineRecord syncLineServicesToMtr(MinecraftServer server, ServerLevel level, LineRecord line) {
        if (server == null || level == null || line == null || line.services.isEmpty()) {
            return line;
        }
        final RailwayData rd = RailwayData.getInstance(level);
        if (rd == null) {
            return line;
        }
        enterSuppressHook();
        try {
            CACHE_TO_LEVEL.put(rd.dataCache, level);
            final TransportMode mode = parseTransportMode(line.transportMode);
            final int defaultColor = parseHexColorOrFallback(line.ringColor, 0x4488CC);

            final List<LineService> updatedServices = new ArrayList<>(line.services.size());
            final Set<Long> nextRouteIds = new LinkedHashSet<>(line.routeIds);
            boolean anyMtrChanged = false;

            for (LineService svc : line.services) {
                final List<Boolean> directions = resolveDirections(svc.directionMode);
                final Set<Long> allowedStations = new HashSet<>(svc.stopStationIds);
                final List<Integer> carList = resolveEffectiveCarCounts(line.stops, allowedStations, svc.carCounts);
                final Map<String, Long> nextSlotMap = new java.util.LinkedHashMap<>(svc.mtrRouteIds);

                final String baseCombinedName = !svc.routeNameOverride.isEmpty()
                        ? svc.routeNameOverride
                        : LocalizedNames.combineForMtr(line.names, svc.names);
                final String fallbackBaseName = !baseCombinedName.isEmpty() ? baseCombinedName : line.displayLabel();
                final String svcTypeLabel = svc.names.toMtrBilingual();
                final int svcColor = parseHexColorOrFallback(svc.color, defaultColor);
                final RouteType rType = parseRouteType(svc.routeType);
                final Route.CircularState cState = parseCircularState(svc.circularState);

                for (boolean isUp : directions) {
                    for (int carCount : carList) {
                        final List<Long> resolvedPids = resolveServicePlatformSequence(line.stops, allowedStations, isUp, carCount);
                        final String slotKey = LineService.routeSlotKey(isUp, carCount);
                        final Long existingId = svc.mtrRouteIds.get(slotKey);

                        // Avoid creating brand-new empty MTR routes when one direction has no configured platforms yet
                        if (resolvedPids.isEmpty() && (existingId == null || existingId == 0L)) {
                            continue;
                        }

                        Route route = (existingId != null && existingId != 0L)
                                ? rd.dataCache.routeIdMap.get(existingId)
                                : null;
                        if (route == null) {
                            route = new Route(mode);
                            rd.routes.add(route);
                        }

                        route.name = formatExpandedRouteName(fallbackBaseName, directions.size() > 1, isUp, carCount);
                        route.color = svcColor;
                        route.lightRailRouteNumber = svcTypeLabel;
                        route.routeType = rType;
                        route.isLightRailRoute = svc.isLightRailRoute;
                        route.isHidden = svc.isHidden;
                        route.disableNextStationAnnouncements = svc.disableNextStationAnnouncements;
                        route.circularState = cState;

                        // Preserve existing per-platform custom settings (customDestination, dwellTime, etc.)
                        final Map<Long, Route.RoutePlatform> existingByPid = new HashMap<>();
                        for (Route.RoutePlatform rp : route.platformIds) {
                            if (rp != null) {
                                existingByPid.putIfAbsent(rp.platformId, rp);
                            }
                        }
                        route.platformIds.clear();
                        for (Long pid : resolvedPids) {
                            final Route.RoutePlatform reused = existingByPid.get(pid);
                            route.platformIds.add(reused != null ? reused : new Route.RoutePlatform(pid));
                        }

                        route.setNameColor(buf -> broadcastToLevel(level, IPacket.PACKET_UPDATE_ROUTE, buf));
                        route.setPlatformIds(buf -> broadcastToLevel(level, IPacket.PACKET_UPDATE_ROUTE, buf));
                        route.setExtraData(buf -> broadcastToLevel(level, IPacket.PACKET_UPDATE_ROUTE, buf));

                        anyMtrChanged = true;
                        nextSlotMap.put(slotKey, route.id);
                        nextRouteIds.add(route.id);
                    }
                }
                updatedServices.add(svc.withMtrRouteIds(nextSlotMap));
            }

            if (anyMtrChanged) {
                rd.setDirty();
                rd.dataCache.sync();
            }
            return line.withServicesAndRoutes(updatedServices, nextRouteIds);
        } finally {
            exitSuppressHook();
        }
    }

    private static List<Integer> resolveEffectiveCarCounts(List<LineStop> stops,
                                                         Set<Long> allowedStations,
                                                         List<Integer> explicitCars) {
        if (explicitCars != null && !explicitCars.isEmpty()) {
            return explicitCars;
        }
        final java.util.Set<Integer> detected = new java.util.TreeSet<>();
        if (stops != null) {
            for (LineStop stop : stops) {
                if (stop == null) continue;
                if (allowedStations != null && !allowedStations.isEmpty()
                        && stop.stationId != 0L && !allowedStations.contains(stop.stationId)) {
                    continue;
                }
                for (Integer c : stop.downByCars.keySet()) {
                    if (c != null && c > 0) detected.add(c);
                }
                for (Integer c : stop.upByCars.keySet()) {
                    if (c != null && c > 0) detected.add(c);
                }
            }
        }
        return detected.isEmpty() ? List.of(0) : new ArrayList<>(detected);
    }

    private static List<Boolean> resolveDirections(String directionMode) {
        if (LineService.DIR_DOWN.equals(directionMode)) {
            return List.of(false);
        }
        if (LineService.DIR_UP.equals(directionMode)) {
            return List.of(true);
        }
        return List.of(false, true);
    }

    private static List<Long> resolveServicePlatformSequence(List<LineStop> stops,
                                                             Set<Long> allowedStations,
                                                             boolean isUp,
                                                             int carCount) {
        final List<Long> out = new ArrayList<>();
        if (stops == null || stops.isEmpty()) {
            return out;
        }
        final int n = stops.size();
        for (int idx = 0; idx < n; idx++) {
            final LineStop stop = isUp ? stops.get(n - 1 - idx) : stops.get(idx);
            if (stop == null) continue;
            if (!allowedStations.isEmpty() && stop.stationId != 0L && !allowedStations.contains(stop.stationId)) {
                continue;
            }
            final long pid = stop.resolvePlatform(isUp, carCount);
            if (pid != 0L) {
                out.add(pid);
            }
        }
        return out;
    }

    private static String formatExpandedRouteName(String baseName, boolean multiDir, boolean isUp, int carCount) {
        if (!multiDir && carCount <= 0) {
            return baseName;
        }
        final StringBuilder cjkSuffix = new StringBuilder();
        final StringBuilder enSuffix = new StringBuilder();
        if (multiDir) {
            cjkSuffix.append(isUp ? "上行" : "下行");
            enSuffix.append(isUp ? "Up" : "Down");
        }
        if (carCount > 0) {
            if (cjkSuffix.length() > 0) cjkSuffix.append("·");
            if (enSuffix.length() > 0) enSuffix.append(" ");
            cjkSuffix.append(carCount).append("両");
            enSuffix.append(carCount).append("-Car");
        }
        final int pipe = baseName.indexOf('|');
        if (pipe >= 0) {
            final String left = baseName.substring(0, pipe).trim();
            final String right = baseName.substring(pipe + 1).trim();
            return left + " (" + cjkSuffix + ")|" + right + " (" + enSuffix + ")";
        }
        return baseName + " (" + cjkSuffix + ")";
    }

    private static TransportMode parseTransportMode(String raw) {
        if (raw != null && !raw.isBlank()) {
            try {
                return TransportMode.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return TransportMode.TRAIN;
    }

    private static RouteType parseRouteType(String raw) {
        if (raw != null && !raw.isBlank()) {
            try {
                return RouteType.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return RouteType.NORMAL;
    }

    private static Route.CircularState parseCircularState(String raw) {
        if (raw != null && !raw.isBlank()) {
            try {
                return Route.CircularState.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return Route.CircularState.NONE;
    }

    private static int parseHexColorOrFallback(String raw, int fallback) {
        if (raw != null) {
            String s = raw.trim();
            if (s.startsWith("#")) s = s.substring(1);
            else if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
            if (s.length() == 6) {
                try {
                    return Integer.parseInt(s, 16) & 0xFFFFFF;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return fallback & 0xFFFFFF;
    }

    private static void broadcastToLevel(ServerLevel level, net.minecraft.resources.ResourceLocation packetId, FriendlyByteBuf source) {
        if (level == null || source == null) {
            return;
        }
        final byte[] bytes = new byte[source.readableBytes()];
        source.getBytes(source.readerIndex(), bytes);
        for (ServerPlayer player : level.players()) {
            final FriendlyByteBuf copy = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
            Registry.sendToPlayer(player, packetId, copy);
        }
    }

    /**
     * Client-side: updates MTR ClientData stations with our snapshot's names & enclosing bounds,
     * then re-runs ClientData.DATA_CACHE.sync() so multi-rectangle areas take effect immediately.
     */
    public static void applySnapshotToClientMtr(StationDataSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        try {
            boolean anyChanged = false;
            for (Station st : ClientData.STATIONS) {
                if (st == null) continue;
                final StationRecord rec = snapshot.station(st.id);
                if (rec == null) continue;
                final String targetName = rec.names.toMtrBilingual();
                if (!targetName.isEmpty() && !targetName.equals(st.name)) {
                    st.name = targetName;
                    anyChanged = true;
                }
                final StationArea bounds = rec.enclosingBounds();
                if (bounds != null) {
                    st.corner1 = new Tuple<>(bounds.minX, bounds.minZ);
                    st.corner2 = new Tuple<>(bounds.maxX, bounds.maxZ);
                    anyChanged = true;
                }
            }
            if (anyChanged || !snapshot.stations.isEmpty()) {
                ClientData.DATA_CACHE.sync();
            }
        } catch (Throwable ignored) {
            // Safe in headless/unit-test environments where ClientData is uninitialized.
        }
    }
}
