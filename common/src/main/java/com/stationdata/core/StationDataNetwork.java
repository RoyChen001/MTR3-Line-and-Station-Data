package com.stationdata.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.stationdata.StationDataMod;
import com.stationdata.StationDataPackets;
import com.stationdata.data.LineRecord;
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

    public static void sendSaveLineC2S(String oldLineKey, LineRecord record) {
        final JsonObject payload = new JsonObject();
        payload.addProperty("oldLineKey", oldLineKey == null ? "" : oldLineKey.trim());
        payload.addProperty("lineKey", record.lineKey);
        payload.add("line", StationDataSnapshot.lineToJson(record));
        final byte[] gz = gzip(StationDataSnapshot.GSON.toJson(payload));
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(gz.length + 8));
        buf.writeByteArray(gz);
        RegistryClient.sendToServer(StationDataPackets.PACKET_SAVE_LINE_C2S, buf);
    }

    public static void sendDeleteLineC2S(String lineKey) {
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(32));
        buf.writeUtf(lineKey == null ? "" : lineKey.trim());
        RegistryClient.sendToServer(StationDataPackets.PACKET_DELETE_LINE_C2S, buf);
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
                final String oldKey = payload.has("oldLineKey") ? payload.get("oldLineKey").getAsString().trim() : "";
                final String lineKey = payload.get("lineKey").getAsString().trim();
                if (StationNumbering.isDefaultKey(lineKey)) {
                    player.displayClientMessage(Component.literal("[StationData] 'default' cannot be used as a lineKey."), false);
                    return;
                }
                final JsonObject lineObj = payload.getAsJsonObject("line");
                final LineRecord parsed = StationDataSnapshot.parseLineEntry(lineKey, lineObj);
                final StationDataSnapshot next = store.replaceLine(oldKey, parsed);
                StationDataRuntime.updateServerSnapshot(next);
                broadcastSnapshot(server, next);
            } catch (Exception e) {
                StationDataMod.LOGGER.error("[StationData] Failed to save line from {}: {}",
                        player.getName().getString(), e.toString());
            }
        });
    }

    public static void receiveDeleteLineC2S(MinecraftServer server, ServerPlayer player, FriendlyByteBuf packet) {
        final String lineKey = packet.readUtf(128).trim();
        server.execute(() -> {
            if (RailwayData.hasNoPermission(player)) {
                player.displayClientMessage(Component.literal("[StationData] No permission to edit lines."), false);
                return;
            }
            final StationDataStore store = StationDataRuntime.serverStore();
            if (store == null || lineKey.isEmpty()) {
                return;
            }
            try {
                if (store.removeLine(lineKey)) {
                    final StationDataSnapshot next = store.snapshot();
                    StationDataRuntime.updateServerSnapshot(next);
                    broadcastSnapshot(server, next);
                }
            } catch (Exception e) {
                StationDataMod.LOGGER.error("[StationData] Failed to delete line '{}' from {}: {}",
                        lineKey, player.getName().getString(), e.toString());
            }
        });
    }

    public static void sendSaveStationC2S(StationRecord record, int color, int zone) {
        final JsonObject payload = new JsonObject();
        payload.addProperty("stationId", record.stationId);
        payload.addProperty("color", color & 0xFFFFFF);
        payload.addProperty("zone", zone);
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
                final JsonObject stationObj = payload.getAsJsonObject("station");
                final StationRecord parsed = StationDataSnapshot.parseStationEntry(stationId, stationObj);

                final ServerLevel level = player.serverLevel();
                final StationRecord withDim = parsed.dimension.isEmpty()
                        ? parsed.withDimensionAndMtrName(level.dimension().location().toString(), parsed.names.toMtrBilingual())
                        : parsed.withDimensionAndMtrName(parsed.dimension, parsed.names.toMtrBilingual());

                final StationDataSnapshot next = store.upsertStation(withDim);
                StationDataRuntime.updateServerSnapshot(next);
                StationMtrBridge.applyStationToMtr(server, level, withDim, color, zone, true);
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
