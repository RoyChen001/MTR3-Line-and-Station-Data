package com.stationdata.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.stationdata.StationDataMod;
import com.stationdata.StationDataPackets;
import com.stationdata.data.DiagramRecord;
import com.stationdata.data.LineRecord;
import com.stationdata.data.LineService;
import com.stationdata.data.StationDataSnapshot;
import com.stationdata.data.StationNumbering;
import com.stationdata.data.StationRecord;
import io.netty.buffer.Unpooled;
import mtr.Registry;
import mtr.RegistryClient;
import mtr.data.RailwayData;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Server <-> Client networking for StationData (GZIP-compressed S2C snapshot, C2S editor save, S2C open editor).
 */
public final class StationDataNetwork {

    private static final int MAX_COMPRESSED_BYTES = 8 * 1024 * 1024;

    private StationDataNetwork() {
    }

    public static void sendSnapshotToPlayer(ServerPlayer player, StationDataSnapshot snapshot) {
        if (player == null || snapshot == null) {
            return;
        }
        final byte[] gz = gzip(snapshot.toBundleJson());
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(gz.length + 8));
        buf.writeByteArray(gz);
        Registry.sendToPlayer(player, StationDataPackets.PACKET_SYNC_SNAPSHOT_S2C, buf);
    }

    public static void broadcastSnapshot(MinecraftServer server, StationDataSnapshot snapshot) {
        if (server == null || snapshot == null) {
            return;
        }
        final byte[] gz = gzip(snapshot.toBundleJson());
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(gz.length + 8));
            buf.writeByteArray(gz);
            Registry.sendToPlayer(player, StationDataPackets.PACKET_SYNC_SNAPSHOT_S2C, buf);
        }
    }

    public static void sendOpenEditorS2C(ServerPlayer player, long stationId) {
        if (player == null) {
            return;
        }
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(8));
        buf.writeLong(stationId);
        Registry.sendToPlayer(player, StationDataPackets.PACKET_OPEN_EDITOR_S2C, buf);
    }

    public static void sendOpenLinesEditorS2C(ServerPlayer player) {
        if (player == null) {
            return;
        }
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(1));
        buf.writeBoolean(true);
        Registry.sendToPlayer(player, StationDataPackets.PACKET_OPEN_LINES_EDITOR_S2C, buf);
    }

    public static void sendSaveLineC2S(String oldLineId, LineRecord record, boolean syncToMtr) {
        final JsonObject payload = new JsonObject();
        payload.addProperty("oldLineId", oldLineId == null ? "" : oldLineId.trim());
        payload.addProperty("lineId", record.lineId);
        payload.addProperty("syncToMtr", syncToMtr);
        payload.add("line", StationDataSnapshot.lineToJson(record));
        final byte[] gz = gzip(StationDataSnapshot.GSON.toJson(payload));
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(gz.length + 8));
        buf.writeByteArray(gz);
        RegistryClient.sendToServer(StationDataPackets.PACKET_SAVE_LINE_C2S, buf);
    }

    public static void sendDeleteLineC2S(String lineId) {
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(32));
        buf.writeUtf(lineId == null ? "" : lineId.trim());
        RegistryClient.sendToServer(StationDataPackets.PACKET_DELETE_LINE_C2S, buf);
    }

    public static void sendSaveDiagramC2S(DiagramRecord record, boolean syncToMtr) {
        final JsonObject payload = new JsonObject();
        payload.addProperty("diagramId", record.diagramId);
        payload.addProperty("syncToMtr", syncToMtr);
        payload.add("diagram", StationDataSnapshot.diagramToJson(record));
        final byte[] gz = gzip(StationDataSnapshot.GSON.toJson(payload));
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(gz.length + 8));
        buf.writeByteArray(gz);
        RegistryClient.sendToServer(StationDataPackets.PACKET_SAVE_DIAGRAM_C2S, buf);
    }

    public static void sendDeleteDiagramC2S(String diagramId) {
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(32));
        buf.writeUtf(diagramId == null ? "" : diagramId.trim());
        RegistryClient.sendToServer(StationDataPackets.PACKET_DELETE_DIAGRAM_C2S, buf);
    }

    public static void receiveSaveDiagramC2S(MinecraftServer server, ServerPlayer player, FriendlyByteBuf packet) {
        final byte[] compressed = packet.readByteArray(MAX_COMPRESSED_BYTES);
        server.execute(() -> {
            if (RailwayData.hasNoPermission(player)) {
                player.displayClientMessage(Component.literal("[StationData] No permission to edit diagrams."), false);
                return;
            }
            final StationDataStore store = StationDataRuntime.serverStore();
            if (store == null) {
                return;
            }
            try {
                final String raw = gunzip(compressed);
                final JsonObject payload = JsonParser.parseString(raw).getAsJsonObject();
                final String diagramId = payload.has("diagramId") ? payload.get("diagramId").getAsString().trim() : "";
                final boolean syncToMtr = !payload.has("syncToMtr") || payload.get("syncToMtr").getAsBoolean();
                final JsonObject diaObj = payload.getAsJsonObject("diagram");
                DiagramRecord parsed = StationDataSnapshot.parseDiagramEntry(diagramId, diaObj);

                // Inherit server-side MTR Route & Depot bindings so repeated saves update in-place
                final StationDataSnapshot curSnap = store.snapshot();
                final DiagramRecord existing = curSnap.diagram(parsed.diagramId);
                if (existing != null) {
                    final java.util.Map<String, Long> mergedRoutes = new java.util.LinkedHashMap<>(existing.routeBindings);
                    mergedRoutes.putAll(parsed.routeBindings);
                    final java.util.Map<String, Long> mergedDepots = new java.util.LinkedHashMap<>(existing.depotBindings);
                    mergedDepots.putAll(parsed.depotBindings);
                    final java.util.Map<String, java.util.List<Long>> mergedSidings = new java.util.LinkedHashMap<>(existing.sidingAssignments);
                    mergedSidings.putAll(parsed.sidingAssignments);
                    parsed = parsed.withBindingsAndSidings(mergedRoutes, mergedDepots, mergedSidings);
                }

                if (syncToMtr && parsed.active) {
                    final LineRecord line = curSnap.line(parsed.lineId);
                    if (line != null) {
                        parsed = StationMtrBridge.syncDiagramToMtr(server, player.serverLevel(), curSnap, line, parsed);
                    }
                }

                final StationDataSnapshot next = store.replaceDiagram(parsed);
                StationDataRuntime.updateServerSnapshot(next);
                broadcastSnapshot(server, next);
            } catch (Exception e) {
                StationDataMod.LOGGER.error("[StationData] Failed to save diagram from {}: {}",
                        player.getName().getString(), e.toString());
            }
        });
    }

    public static void receiveDeleteDiagramC2S(MinecraftServer server, ServerPlayer player, FriendlyByteBuf packet) {
        final String diagramId = packet.readUtf(128).trim();
        server.execute(() -> {
            if (RailwayData.hasNoPermission(player)) {
                player.displayClientMessage(Component.literal("[StationData] No permission to edit diagrams."), false);
                return;
            }
            final StationDataStore store = StationDataRuntime.serverStore();
            if (store == null || diagramId.isEmpty()) {
                return;
            }
            try {
                if (store.removeDiagram(diagramId)) {
                    final StationDataSnapshot next = store.snapshot();
                    StationDataRuntime.updateServerSnapshot(next);
                    broadcastSnapshot(server, next);
                }
            } catch (Exception e) {
                StationDataMod.LOGGER.error("[StationData] Failed to delete diagram '{}' from {}: {}",
                        diagramId, player.getName().getString(), e.toString());
            }
        });
    }

    public static void receiveSaveLineC2S(MinecraftServer server, ServerPlayer player, FriendlyByteBuf packet) {
        final byte[] compressed = packet.readByteArray(MAX_COMPRESSED_BYTES);
        server.execute(() -> {
            if (RailwayData.hasNoPermission(player)) {
                player.displayClientMessage(Component.literal("[StationData] No permission to edit lines."), false);
                return;
            }
            final StationDataStore store = StationDataRuntime.serverStore();
            if (store == null) {
                return;
            }
            try {
                final String raw = gunzip(compressed);
                final JsonObject payload = JsonParser.parseString(raw).getAsJsonObject();
                final String oldId = payload.has("oldLineId") ? payload.get("oldLineId").getAsString().trim() : "";
                final String lineId = payload.has("lineId") ? payload.get("lineId").getAsString().trim() : "";
                final boolean syncToMtr = !payload.has("syncToMtr") || payload.get("syncToMtr").getAsBoolean();
                final JsonObject lineObj = payload.getAsJsonObject("line");
                LineRecord parsed = StationDataSnapshot.parseLineEntry(lineId, lineObj);
                // Always inherit server-side mtrRouteIds bindings by service.id so editing/saving repeatedly
                // in the same open screen updates the bound MTR Route in-place instead of creating duplicates.
                parsed = mergeServerRouteBindings(store.snapshot(), oldId, parsed);
                if (syncToMtr && !parsed.services.isEmpty()) {
                    parsed = StationMtrBridge.syncLineServicesToMtr(server, player.serverLevel(), parsed);
                }
                final StationDataSnapshot next = store.replaceLine(oldId, parsed);
                StationDataRuntime.updateServerSnapshot(next);
                broadcastSnapshot(server, next);
            } catch (Exception e) {
                StationDataMod.LOGGER.error("[StationData] Failed to save line from {}: {}",
                        player.getName().getString(), e.toString());
            }
        });
    }

    /**
     * Merges server-known {@code mtrRouteIds} bindings into an incoming client {@link LineRecord}
     * by matching {@code service.id}, guaranteeing in-place MTR Route updates across consecutive saves.
     */
    public static LineRecord mergeServerRouteBindings(StationDataSnapshot serverSnap, String oldId, LineRecord incoming) {
        if (serverSnap == null || incoming == null) {
            return incoming;
        }
        LineRecord existing = serverSnap.lines.get(incoming.lineId);
        if (existing == null && oldId != null && !oldId.isBlank()) {
            existing = serverSnap.lines.get(oldId.trim());
        }
        if (existing == null) {
            return incoming;
        }
        final java.util.Map<String, LineService> existingBySvcId = new java.util.HashMap<>();
        for (LineService s : existing.services) {
            existingBySvcId.put(s.id, s);
        }
        final java.util.List<LineService> mergedServices = new java.util.ArrayList<>(incoming.services.size());
        final java.util.Set<Long> mergedRouteIds = new java.util.LinkedHashSet<>(incoming.routeIds);
        for (LineService svc : incoming.services) {
            final LineService prev = existingBySvcId.get(svc.id);
            if (prev != null && !prev.mtrRouteIds.isEmpty()) {
                final java.util.Map<String, Long> combined = new java.util.LinkedHashMap<>(prev.mtrRouteIds);
                combined.putAll(svc.mtrRouteIds);
                mergedServices.add(svc.withMtrRouteIds(combined));
                mergedRouteIds.addAll(combined.values());
            } else {
                mergedServices.add(svc);
            }
        }
        return incoming.withServicesAndRoutes(mergedServices, mergedRouteIds);
    }

    public static void receiveDeleteLineC2S(MinecraftServer server, ServerPlayer player, FriendlyByteBuf packet) {
        final String lineId = packet.readUtf(128).trim();
        server.execute(() -> {
            if (RailwayData.hasNoPermission(player)) {
                player.displayClientMessage(Component.literal("[StationData] No permission to edit lines."), false);
                return;
            }
            final StationDataStore store = StationDataRuntime.serverStore();
            if (store == null || lineId.isEmpty()) {
                return;
            }
            try {
                if (store.removeLine(lineId)) {
                    final StationDataSnapshot next = store.snapshot();
                    StationDataRuntime.updateServerSnapshot(next);
                    broadcastSnapshot(server, next);
                }
            } catch (Exception e) {
                StationDataMod.LOGGER.error("[StationData] Failed to delete line '{}' from {}: {}",
                        lineId, player.getName().getString(), e.toString());
            }
        });
    }

    public static void sendSaveStationC2S(StationRecord record, int color, int zone) {
        sendSaveStationC2S(record, color, zone, false);
    }

    public static void sendSaveStationC2S(StationRecord record, int color, int zone, boolean isNew) {
        final JsonObject payload = new JsonObject();
        payload.addProperty("stationId", record.stationId);
        payload.addProperty("color", color & 0xFFFFFF);
        payload.addProperty("zone", zone);
        payload.addProperty("isNew", isNew);
        payload.add("station", StationDataSnapshot.stationToJson(record));
        final byte[] gz = gzip(StationDataSnapshot.GSON.toJson(payload));
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(gz.length + 8));
        buf.writeByteArray(gz);
        RegistryClient.sendToServer(StationDataPackets.PACKET_SAVE_STATION_C2S, buf);
    }

    public static void receiveSaveStationC2S(MinecraftServer server, ServerPlayer player, FriendlyByteBuf packet) {
        final byte[] compressed = packet.readByteArray(MAX_COMPRESSED_BYTES);
        server.execute(() -> {
            if (RailwayData.hasNoPermission(player)) {
                player.displayClientMessage(Component.literal("[StationData] No permission to edit station."), false);
                return;
            }
            final StationDataStore store = StationDataRuntime.serverStore();
            if (store == null) {
                return;
            }
            try {
                final String raw = gunzip(compressed);
                final JsonObject payload = JsonParser.parseString(raw).getAsJsonObject();
                final long stationId = payload.get("stationId").getAsLong();
                final int color = payload.get("color").getAsInt();
                final int zone = payload.get("zone").getAsInt();
                final boolean isNew = payload.has("isNew") && payload.get("isNew").getAsBoolean();
                final JsonObject stationObj = payload.getAsJsonObject("station");
                final StationRecord parsed = StationDataSnapshot.parseStationEntry(stationId, stationObj);

                final ServerLevel level = player.serverLevel();
                final StationRecord withDim = parsed.dimension.isEmpty()
                        ? parsed.withDimension(level.dimension().location().toString())
                        : parsed;

                final StationDataSnapshot next = store.upsertStationWithBidirectionalLinks(withDim);
                StationDataRuntime.updateServerSnapshot(next);
                StationMtrBridge.applyStationToMtr(server, level, withDim, color, zone, true, isNew);
                broadcastSnapshot(server, next);
            } catch (Exception e) {
                StationDataMod.LOGGER.error("[StationData] Failed to save station from {}: {}",
                        player.getName().getString(), e.toString());
            }
        });
    }

    public static StationDataSnapshot decodeSnapshotS2C(FriendlyByteBuf packet) {
        final byte[] compressed = packet.readByteArray(MAX_COMPRESSED_BYTES);
        try {
            final String json = gunzip(compressed);
            return StationDataSnapshot.fromBundleJson(json);
        } catch (Exception e) {
            StationDataMod.LOGGER.error("[StationData] Failed to decode S2C snapshot: {}", e.toString());
            return null;
        }
    }

    public static byte[] gzip(String text) {
        final byte[] raw = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             GZIPOutputStream gz = new GZIPOutputStream(baos)) {
            gz.write(raw);
            gz.finish();
            return baos.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("GZIP failed", e);
        }
    }

    public static String gunzip(byte[] compressed) throws IOException {
        try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(compressed));
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            final byte[] buf = new byte[4096];
            int n;
            while ((n = gz.read(buf)) >= 0) {
                baos.write(buf, 0, n);
            }
            return baos.toString(StandardCharsets.UTF_8);
        }
    }
}
