package com.stationdata.core;

import com.stationdata.StationDataMod;
import com.stationdata.data.StationArea;
import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationRecord;
import io.netty.buffer.Unpooled;
import mtr.Registry;
import mtr.client.ClientData;
import mtr.data.AreaBase;
import mtr.data.DataCache;
import mtr.data.RailwayData;
import mtr.data.Station;
import mtr.packet.IPacket;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Tuple;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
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
        if (server == null || record == null) {
            return false;
        }
        enterSuppressHook();
        try {
            ServerLevel targetLevel = null;
            RailwayData targetRd = null;
            Station targetStation = null;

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
            if (targetStation == null) {
                return false;
            }

            final boolean changed = applySingleStationInternal(targetLevel, targetStation, record, newColor, newZone, broadcastMtrPackets);
            if (changed) {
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
                if (applySingleStationInternal(level, st, rec, null, null, broadcastMtrPackets)) {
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
                                                      boolean broadcastMtrPackets) {
        boolean modified = false;

        final String targetName = record.names.toMtrBilingual();
        boolean nameOrColorChanged = false;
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
