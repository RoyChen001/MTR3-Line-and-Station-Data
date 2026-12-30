package com.stationdata.core;

import com.stationdata.StationDataMod;
import com.stationdata.data.DiagramRecord;
import com.stationdata.data.DiagramTrip;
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
import mtr.data.Depot;
import mtr.data.RailwayData;
import mtr.data.Route;
import mtr.data.RouteType;
import mtr.data.Siding;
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
import java.util.Collections;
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

    /**
     * Groups a {@link DiagramRecord}'s trips by {@link DiagramTrip#dispatchKey()} and syncs each
     * distinct (service x direction x carCount x origin/destination) pattern into a managed MTR
     * {@link Route} and real-time {@link Depot} ({@code useRealTime = true}) with exact departures.
     */
    public static DiagramRecord syncDiagramToMtr(MinecraftServer server,
                                                 ServerLevel level,
                                                 StationDataSnapshot snapshot,
                                                 LineRecord line,
                                                 DiagramRecord diagram) {
        if (server == null || level == null || line == null || diagram == null) {
            return diagram;
        }
        final RailwayData rd = RailwayData.getInstance(level);
        if (rd == null) {
            return diagram;
        }
        enterSuppressHook();
        try {
            CACHE_TO_LEVEL.put(rd.dataCache, level);
            final TransportMode mode = parseTransportMode(line.transportMode);
            final int defaultColor = parseHexColorOrFallback(line.ringColor, 0x4488CC);

            final Map<String, LineService> svcById = new HashMap<>();
            for (LineService s : line.services) {
                svcById.put(s.id, s);
            }

            // Pass 1: explicit user turnaround pairs (turnaroundToTripId)
            final Map<String, DiagramTrip> tripById = new HashMap<>();
            for (DiagramTrip t : diagram.trips) {
                tripById.put(t.tripId, t);
            }
            final Set<String> consumedReturnTripIds = new HashSet<>();
            final Map<String, DiagramTrip> pairedReturnByTripId = new HashMap<>();
            for (DiagramTrip t : diagram.trips) {
                if (t.turnaroundToTripId.isEmpty() || consumedReturnTripIds.contains(t.tripId)) continue;
                final DiagramTrip ret = tripById.get(t.turnaroundToTripId);
                if (ret == null || ret.tripId.equals(t.tripId) || ret.isUp == t.isUp
                        || consumedReturnTripIds.contains(ret.tripId)) {
                    continue;
                }
                final LineService outSvc = svcById.get(t.serviceId);
                final boolean isCircular = outSvc != null && parseCircularState(outSvc.circularState) != Route.CircularState.NONE;
                if (isCircular) continue;
                pairedReturnByTripId.put(t.tripId, ret);
                consumedReturnTripIds.add(ret.tripId);
            }

            // Pass 2: automatic opposite-direction pairing for remaining unpaired non-circular trips
            // so separate Down/Up UI tables still sync as unified round-trip Routes & Depots.
            for (DiagramTrip out : diagram.trips) {
                if (out.isUp || pairedReturnByTripId.containsKey(out.tripId)
                        || consumedReturnTripIds.contains(out.tripId)) {
                    continue;
                }
                final LineService outSvc = svcById.get(out.serviceId);
                final boolean isCircular = outSvc != null && parseCircularState(outSvc.circularState) != Route.CircularState.NONE;
                if (isCircular) continue;

                DiagramTrip bestMatch = null;
                for (DiagramTrip cand : diagram.trips) {
                    if (!cand.isUp || pairedReturnByTripId.containsKey(cand.tripId)
                            || consumedReturnTripIds.contains(cand.tripId)) {
                        continue;
                    }
                    if (!out.serviceId.equals(cand.serviceId) || out.carCount != cand.carCount) {
                        continue;
                    }
                    if (out.originStationId == cand.destinationStationId
                            && out.destinationStationId == cand.originStationId
                            && cand.departureSeconds >= out.departureSeconds) {
                        bestMatch = cand;
                        break;
                    }
                }
                if (bestMatch == null) {
                    // Fallback wrap-around match (earliest unpaired Up trip matching service/cars/range)
                    for (DiagramTrip cand : diagram.trips) {
                        if (!cand.isUp || pairedReturnByTripId.containsKey(cand.tripId)
                                || consumedReturnTripIds.contains(cand.tripId)) {
                            continue;
                        }
                        if (out.serviceId.equals(cand.serviceId) && out.carCount == cand.carCount
                                && out.originStationId == cand.destinationStationId
                                && out.destinationStationId == cand.originStationId) {
                            bestMatch = cand;
                            break;
                        }
                    }
                }
                if (bestMatch != null) {
                    pairedReturnByTripId.put(out.tripId, bestMatch);
                    consumedReturnTripIds.add(bestMatch.tripId);
                }
            }

            final Map<String, List<DiagramTrip>> groups = new java.util.LinkedHashMap<>();
            for (DiagramTrip trip : diagram.trips) {
                if (consumedReturnTripIds.contains(trip.tripId)) {
                    continue; // Merged into its outbound trip's round-trip Route & Depot
                }
                final DiagramTrip ret = pairedReturnByTripId.get(trip.tripId);
                final String groupKey = ret != null
                        ? (trip.dispatchKey() + "=>" + ret.dispatchKey())
                        : trip.dispatchKey();
                groups.computeIfAbsent(groupKey, k -> new ArrayList<>()).add(trip);
            }

            final Map<String, Long> nextRouteBindings = new java.util.LinkedHashMap<>(diagram.routeBindings);
            final Map<String, Long> nextDepotBindings = new java.util.LinkedHashMap<>(diagram.depotBindings);
            final Depot sourceDepot = diagram.sourceDepotId != 0L
                    ? rd.dataCache.depotIdMap.get(diagram.sourceDepotId)
                    : null;
            final boolean inheritCorners = sourceDepot != null && AreaBase.nonNullCorners(sourceDepot);
            boolean anyChanged = false;

            for (Map.Entry<String, List<DiagramTrip>> entry : groups.entrySet()) {
                final String dispatchKey = entry.getKey();
                final List<DiagramTrip> groupTrips = entry.getValue();
                if (groupTrips.isEmpty()) continue;
                final DiagramTrip rep = groupTrips.get(0);
                final DiagramTrip repRet = pairedReturnByTripId.get(rep.tripId);

                final LineService outSvc = svcById.getOrDefault(
                        rep.serviceId,
                        line.services.isEmpty() ? null : line.services.get(0)
                );
                // 1. Reuse existing line Route for full-line trips; only create for declared short-turn legs
                final Route outRoute = resolveOrCreateLegRoute(
                        level, rd, snapshot, line, outSvc, rep, mode, defaultColor, nextRouteBindings
                );
                if (outRoute == null) {
                    continue;
                }
                final List<Long> depotRouteIds = new ArrayList<>();
                depotRouteIds.add(outRoute.id);
                if (repRet != null) {
                    final LineService retSvc = svcById.getOrDefault(repRet.serviceId, outSvc);
                    final Route retRoute = resolveOrCreateLegRoute(
                            level, rd, snapshot, line, retSvc, repRet, mode, defaultColor, nextRouteBindings
                    );
                    if (retRoute != null && retRoute.id != outRoute.id) {
                        depotRouteIds.add(retRoute.id);
                    }
                }

                // 2. Resolve or create managed MTR Depot attaching [outRouteId, retRouteId] natively
                final Long existingDepotId = nextDepotBindings.get(dispatchKey);
                Depot depot = (existingDepotId != null && existingDepotId != 0L)
                        ? rd.dataCache.depotIdMap.get(existingDepotId)
                        : null;
                if (depot == null) {
                    depot = new Depot(mode);
                    rd.depots.add(depot);
                }
                depot.name = outRoute.name;
                depot.color = outRoute.color;
                depot.useRealTime = true;
                depot.routeIds.clear();
                depot.routeIds.addAll(depotRouteIds);
                depot.departures.clear();
                for (DiagramTrip trip : groupTrips) {
                    final int depMs = localSecondsToMtrDepartureMillis(trip.departureSeconds);
                    if (!depot.departures.contains(depMs)) {
                        depot.departures.add(depMs);
                    }
                }
                depot.departures.sort(Integer::compareTo);
                depot.setData(buf -> broadcastToLevel(level, IPacket.PACKET_UPDATE_DEPOT, buf));
                if (inheritCorners && depot.id != sourceDepot.id) {
                    depot.corner1 = new Tuple<>(sourceDepot.corner1.getA(), sourceDepot.corner1.getB());
                    depot.corner2 = new Tuple<>(sourceDepot.corner2.getA(), sourceDepot.corner2.getB());
                    depot.setCorners(buf -> broadcastToLevel(level, IPacket.PACKET_UPDATE_DEPOT, buf));
                }
                nextDepotBindings.put(dispatchKey, depot.id);
                anyChanged = true;
            }

            // Clean up obsolete bindings for removed dispatchKeys
            nextRouteBindings.keySet().retainAll(groups.keySet());
            nextDepotBindings.keySet().retainAll(groups.keySet());

            // Collect physical sidings belonging to sourceDepot and rebalance only when dispatchKeys changed
            Map<String, List<Long>> nextSidingAssignments = diagram.sidingAssignments;
            if (inheritCorners) {
                final List<Long> poolSidings = new ArrayList<>();
                for (Siding s : rd.sidings) {
                    if (s == null || s.id == 0L || !s.isTransportMode(mode)) continue;
                    final net.minecraft.core.BlockPos mid = s.getMidPos();
                    if (sourceDepot.inArea(mid.getX(), mid.getZ())) {
                        poolSidings.add(s.id);
                    }
                }
                Collections.sort(poolSidings);
                final Map<String, Integer> tripCounts = new java.util.LinkedHashMap<>();
                for (Map.Entry<String, List<DiagramTrip>> e : groups.entrySet()) {
                    tripCounts.put(e.getKey(), e.getValue().size());
                }
                nextSidingAssignments = rebalanceSidingAssignments(
                        groups.keySet(), tripCounts, poolSidings, diagram.sidingAssignments
                );
                if (poolSidings.size() < groups.size()) {
                    StationDataMod.LOGGER.warn(
                            "[StationData] Diagram '{}' siding shortage: {} dispatch group(s) but only {} siding(s) in depot {}",
                            diagram.displayLabel(), groups.size(), poolSidings.size(), sourceDepot.id
                    );
                }
            }

            if (anyChanged || !nextSidingAssignments.equals(diagram.sidingAssignments)) {
                rd.setDirty();
                rd.dataCache.sync();
            }
            return diagram.withBindingsAndSidings(nextRouteBindings, nextDepotBindings, nextSidingAssignments);
        } finally {
            exitSuppressHook();
        }
    }

    /**
     * Reuses the line's existing MTR {@link Route} from {@code LineService.mtrRouteIds} for full-line
     * legs (never creating duplicates). Only creates/updates a route in {@code nextRouteBindings} when
     * the trip explicitly targets a short-turn (terminable intermediate) station.
     */
    private static Route resolveOrCreateLegRoute(ServerLevel level,
                                                 RailwayData rd,
                                                 StationDataSnapshot snapshot,
                                                 LineRecord line,
                                                 LineService svc,
                                                 DiagramTrip leg,
                                                 TransportMode mode,
                                                 int defaultColor,
                                                 Map<String, Long> nextRouteBindings) {
        final boolean isFullLine = (leg.originStationId == 0L && leg.destinationStationId == 0L);
        if (isFullLine && svc != null) {
            final Long exact = svc.mtrRouteIds.get(LineService.routeSlotKey(leg.isUp, leg.carCount));
            if (exact != null && exact != 0L) {
                final Route existing = rd.dataCache.routeIdMap.get(exact);
                if (existing != null) return existing;
            }
            final Long fallback = svc.mtrRouteIds.get(LineService.routeSlotKey(leg.isUp, 0));
            if (fallback != null && fallback != 0L) {
                final Route existing = rd.dataCache.routeIdMap.get(fallback);
                if (existing != null) return existing;
            }
        }

        final Set<Long> allowedStations = svc != null ? new HashSet<>(svc.stopStationIds) : Collections.emptySet();
        final List<Long> pids = resolveDiagramPlatformSequence(
                line.stops, allowedStations, leg.isUp, leg.carCount,
                leg.originStationId, leg.destinationStationId
        );
        if (pids.isEmpty()) {
            return null;
        }

        final String legKey = leg.dispatchKey();
        final Long existingId = nextRouteBindings.get(legKey);
        Route route = (existingId != null && existingId != 0L) ? rd.dataCache.routeIdMap.get(existingId) : null;
        if (route == null) {
            route = new Route(mode);
            rd.routes.add(route);
        }

        final String baseName = svc != null
                ? LocalizedNames.combineForMtr(line.names, svc.names)
                : line.displayLabel();
        final String destLabel = resolveDestinationLabel(snapshot, rd, leg, line);
        route.name = formatDiagramRouteName(baseName, destLabel, leg.carCount);
        route.color = svc != null ? parseHexColorOrFallback(svc.color, defaultColor) : defaultColor;
        route.lightRailRouteNumber = svc != null ? svc.names.toMtrBilingual() : "";
        route.routeType = svc != null ? parseRouteType(svc.routeType) : RouteType.NORMAL;
        route.isLightRailRoute = svc == null || svc.isLightRailRoute;
        route.isHidden = svc != null && svc.isHidden;
        route.disableNextStationAnnouncements = svc != null && svc.disableNextStationAnnouncements;
        route.circularState = svc != null ? parseCircularState(svc.circularState) : Route.CircularState.NONE;

        final Map<Long, Route.RoutePlatform> existingByPid = new HashMap<>();
        for (Route.RoutePlatform rp : route.platformIds) {
            if (rp != null) existingByPid.putIfAbsent(rp.platformId, rp);
        }
        route.platformIds.clear();
        for (Long pid : pids) {
            final Route.RoutePlatform reused = existingByPid.get(pid);
            route.platformIds.add(reused != null ? reused : new Route.RoutePlatform(pid));
        }

        route.setNameColor(buf -> broadcastToLevel(level, IPacket.PACKET_UPDATE_ROUTE, buf));
        route.setPlatformIds(buf -> broadcastToLevel(level, IPacket.PACKET_UPDATE_ROUTE, buf));
        route.setExtraData(buf -> broadcastToLevel(level, IPacket.PACKET_UPDATE_ROUTE, buf));
        nextRouteBindings.put(legKey, route.id);
        return route;
    }

    /**
     * Pure deterministic siding allocation helper:
     * <ul>
     *   <li>If {@code activeKeys} matches {@code previous.keySet()} and every assigned siding is still
     *       present in {@code poolSidings} with no duplicates, keeps {@code previous} unchanged.</li>
     *   <li>Otherwise rebalances all sidings: guarantees 1 siding per group first (ordered by trip count
     *       descending), then distributes surplus sidings proportionally to trip count.</li>
     *   <li>If {@code poolSidings.size() < activeKeys.size()}, assigns only to highest-traffic groups
     *       and leaves lower-traffic groups unassigned (never steals another group's siding).</li>
     * </ul>
     */
    public static Map<String, List<Long>> rebalanceSidingAssignments(Set<String> activeKeys,
                                                                     Map<String, Integer> tripCounts,
                                                                     List<Long> poolSidings,
                                                                     Map<String, List<Long>> previous) {
        if (activeKeys == null || activeKeys.isEmpty() || poolSidings == null || poolSidings.isEmpty()) {
            return Collections.emptyMap();
        }
        final Set<Long> poolSet = new LinkedHashSet<>(poolSidings);
        if (previous != null && previous.keySet().equals(activeKeys)) {
            final Set<Long> seen = new HashSet<>();
            boolean allValid = true;
            for (List<Long> assigned : previous.values()) {
                if (assigned == null || assigned.isEmpty()) {
                    allValid = false;
                    break;
                }
                for (Long sid : assigned) {
                    if (sid == null || !poolSet.contains(sid) || !seen.add(sid)) {
                        allValid = false;
                        break;
                    }
                }
                if (!allValid) break;
            }
            if (allValid) {
                return previous;
            }
        }

        final List<String> orderedKeys = new ArrayList<>(activeKeys);
        orderedKeys.sort((a, b) -> {
            final int ca = tripCounts != null ? tripCounts.getOrDefault(a, 0) : 0;
            final int cb = tripCounts != null ? tripCounts.getOrDefault(b, 0) : 0;
            final int cmp = Integer.compare(cb, ca);
            return cmp != 0 ? cmp : a.compareTo(b);
        });

        final List<Long> pool = new ArrayList<>(poolSet);
        final Map<String, List<Long>> result = new java.util.LinkedHashMap<>();
        int cursor = 0;

        // Pass 1: give 1 exclusive siding to as many groups as possible (highest traffic first)
        for (String key : orderedKeys) {
            if (cursor >= pool.size()) {
                break;
            }
            final List<Long> list = new ArrayList<>();
            list.add(pool.get(cursor++));
            result.put(key, list);
        }

        // Pass 2: distribute surplus sidings to groups proportionally by trip count
        while (cursor < pool.size() && !result.isEmpty()) {
            String bestKey = null;
            double bestRatio = Double.MAX_VALUE;
            for (String key : orderedKeys) {
                final List<Long> assigned = result.get(key);
                if (assigned == null) continue;
                final int weight = Math.max(1, tripCounts != null ? tripCounts.getOrDefault(key, 1) : 1);
                final double ratio = (double) assigned.size() / (double) weight;
                if (ratio < bestRatio) {
                    bestRatio = ratio;
                    bestKey = key;
                }
            }
            if (bestKey == null) break;
            result.get(bestKey).add(pool.get(cursor++));
        }

        final Map<String, List<Long>> frozen = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, List<Long>> e : result.entrySet()) {
            frozen.put(e.getKey(), Collections.unmodifiableList(e.getValue()));
        }
        return Collections.unmodifiableMap(frozen);
    }

    /**
     * Overrides MTR {@link DataCache#sidingIdToDepot} entries using active diagrams' explicit
     * {@code sidingAssignments} so overlapping managed depots never steal sidings from each other.
     */
    public static void applySidingAssignmentsToCache(DataCache cache) {
        if (cache == null) {
            return;
        }
        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        if (snap == null || snap.diagrams.isEmpty()) {
            return;
        }
        for (DiagramRecord dia : snap.diagrams.values()) {
            if (!dia.active || dia.sidingAssignments.isEmpty()) continue;
            for (Map.Entry<String, List<Long>> e : dia.sidingAssignments.entrySet()) {
                final Long depotId = dia.depotBindings.get(e.getKey());
                if (depotId == null || depotId == 0L) continue;
                final Depot managed = cache.depotIdMap.get(depotId);
                if (managed == null) continue;
                for (Long sidingId : e.getValue()) {
                    if (sidingId != null && sidingId != 0L) {
                        cache.sidingIdToDepot.put(sidingId, managed);
                    }
                }
            }
        }
    }

    /** Returns false only when {@code depotId} is managed by an active diagram and does not own {@code sidingId}. */
    public static boolean isSidingAllowedForDepot(long depotId, long sidingId) {
        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        if (snap == null || snap.diagrams.isEmpty()) {
            return true;
        }
        for (DiagramRecord dia : snap.diagrams.values()) {
            if (!dia.active || dia.sidingAssignments.isEmpty()) continue;
            for (Map.Entry<String, Long> e : dia.depotBindings.entrySet()) {
                if (e.getValue() != null && e.getValue() == depotId) {
                    final List<Long> allowed = dia.sidingAssignments.get(e.getKey());
                    return allowed != null && allowed.contains(sidingId);
                }
            }
        }
        return true;
    }

    /** Filters the siding set for {@code Depot.generateMainRoute} when {@code depotId} is managed by an active diagram. */
    public static Set<Siding> filterSidingsForDepot(long depotId, Set<Siding> sidings) {
        if (sidings == null || sidings.isEmpty()) {
            return sidings;
        }
        final StationDataSnapshot snap = StationDataRuntime.readSnapshot();
        if (snap == null || snap.diagrams.isEmpty()) {
            return sidings;
        }
        for (DiagramRecord dia : snap.diagrams.values()) {
            if (!dia.active || dia.sidingAssignments.isEmpty()) continue;
            for (Map.Entry<String, Long> e : dia.depotBindings.entrySet()) {
                if (e.getValue() != null && e.getValue() == depotId) {
                    final List<Long> allowedList = dia.sidingAssignments.get(e.getKey());
                    if (allowedList == null || allowedList.isEmpty()) {
                        return Collections.emptySet();
                    }
                    final Set<Long> allowed = new HashSet<>(allowedList);
                    final Set<Siding> filtered = new LinkedHashSet<>();
                    for (Siding s : sidings) {
                        if (s != null && allowed.contains(s.id)) {
                            filtered.add(s);
                        }
                    }
                    return filtered;
                }
            }
        }
        return sidings;
    }

    /**
     * Resolves the ordered platform list for a diagram trip, supporting partial origin..destination
     * intervals while respecting the service's stopping pattern.
     */
    public static List<Long> resolveDiagramPlatformSequence(List<LineStop> stops,
                                                            Set<Long> allowedStations,
                                                            boolean isUp,
                                                            int carCount,
                                                            long originStationId,
                                                            long destinationStationId) {
        final List<Long> out = new ArrayList<>();
        if (stops == null || stops.isEmpty()) {
            return out;
        }
        final int n = stops.size();
        boolean started = (originStationId == 0L);
        for (int idx = 0; idx < n; idx++) {
            final LineStop stop = isUp ? stops.get(n - 1 - idx) : stops.get(idx);
            if (stop == null) continue;
            if (!started) {
                if (stop.stationId == originStationId) {
                    started = true;
                } else {
                    continue;
                }
            }
            final boolean isEndpoint = (stop.stationId != 0L)
                    && (stop.stationId == originStationId || stop.stationId == destinationStationId);
            final boolean calls = isEndpoint
                    || allowedStations == null
                    || allowedStations.isEmpty()
                    || stop.stationId == 0L
                    || allowedStations.contains(stop.stationId);
            if (calls) {
                final long pid = stop.resolvePlatform(isUp, carCount);
                if (pid != 0L) {
                    out.add(pid);
                }
            }
            if (destinationStationId != 0L && stop.stationId == destinationStationId) {
                break;
            }
        }
        return out;
    }

    /**
     * Converts local wall-clock seconds from midnight into MTR's {@code Depot.departures}
     * millisecond value (matching YMTR {@code EditDepotScreen}'s {@code Calendar} convention).
     */
    public static int localSecondsToMtrDepartureMillis(int secondsFromMidnight) {
        final int norm = DiagramTrip.normalizeSeconds(secondsFromMidnight);
        final java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, norm / 3600);
        cal.set(java.util.Calendar.MINUTE, (norm % 3600) / 60);
        cal.set(java.util.Calendar.SECOND, norm % 60);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        int ms = (int) (cal.getTimeInMillis() % Depot.MILLISECONDS_PER_DAY);
        if (ms < 0) ms += Depot.MILLISECONDS_PER_DAY;
        return ms;
    }

    private static String resolveDestinationLabel(StationDataSnapshot snapshot,
                                                  RailwayData rd,
                                                  DiagramTrip trip,
                                                  LineRecord line) {
        if (!trip.customDestination.isEmpty()) {
            return trip.customDestination;
        }
        long targetStationId = trip.destinationStationId;
        if (targetStationId == 0L && !line.stops.isEmpty()) {
            final LineStop last = trip.isUp ? line.stops.get(0) : line.stops.get(line.stops.size() - 1);
            if (last != null) targetStationId = last.stationId;
        }
        if (targetStationId != 0L) {
            if (snapshot != null) {
                final StationRecord rec = snapshot.station(targetStationId);
                if (rec != null) {
                    final String bi = rec.names.toMtrBilingual();
                    if (!bi.isEmpty()) return bi;
                }
            }
            if (rd != null) {
                final Station st = rd.dataCache.stationIdMap.get(targetStationId);
                if (st != null && st.name != null && !st.name.isEmpty()) {
                    return st.name;
                }
            }
        }
        return "";
    }

    private static String formatDiagramRouteName(String baseName, String destLabel, int carCount) {
        final String base = baseName == null ? "" : baseName.trim();
        if (destLabel == null || destLabel.isEmpty()) {
            return formatExpandedRouteName(base, false, false, carCount);
        }
        final int dPipe = destLabel.indexOf('|');
        final String destCjk = dPipe >= 0 ? destLabel.substring(0, dPipe).trim() : destLabel.trim();
        final String destEn = dPipe >= 0 ? destLabel.substring(dPipe + 1).trim() : destLabel.trim();

        final StringBuilder cjkSuf = new StringBuilder(destCjk).append("行");
        final StringBuilder enSuf = new StringBuilder("for ").append(destEn);
        if (carCount > 0) {
            cjkSuf.append("·").append(carCount).append("両");
            enSuf.append(" ").append(carCount).append("-Car");
        }
        final int bPipe = base.indexOf('|');
        if (bPipe >= 0) {
            final String left = base.substring(0, bPipe).trim();
            final String right = base.substring(bPipe + 1).trim();
            return left + " (" + cjkSuf + ")|" + right + " (" + enSuf + ")";
        }
        return base + " (" + cjkSuf + ")";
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
