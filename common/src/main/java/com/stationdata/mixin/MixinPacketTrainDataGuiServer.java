package com.stationdata.mixin;

import com.stationdata.core.StationMtrBridge;
import mtr.data.NameColorDataBase;
import mtr.data.RailwayData;
import mtr.packet.IPacket;
import mtr.packet.PacketTrainDataGuiServer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Event-driven hook on MTR's server route deletion packet.
 * Peeks the deleted routeId without consuming the buffer and triggers O(1) cleanup in StationDataStore.
 */
@Mixin(value = PacketTrainDataGuiServer.class, remap = false)
public abstract class MixinPacketTrainDataGuiServer {

    @Inject(method = "receiveUpdateOrDeleteC2S", at = @At("HEAD"), require = 0)
    private static <T extends NameColorDataBase> void stationdata$onReceiveDeleteRoute(
            MinecraftServer minecraftServer,
            ServerPlayer player,
            FriendlyByteBuf packet,
            ResourceLocation packetId,
            Function<RailwayData, Set<T>> getDataSet,
            Function<RailwayData, Map<Long, T>> getDataIdMap,
            BiFunction<Long, mtr.data.TransportMode, T> createDataWithId,
            boolean isDelete,
            CallbackInfo ci) {
        if (!isDelete || packet == null || minecraftServer == null || player == null) {
            return;
        }
        if (!IPacket.PACKET_DELETE_ROUTE.equals(packetId) || RailwayData.hasNoPermission(player)) {
            return;
        }
        if (packet.readableBytes() < 8) {
            return;
        }
        final long routeId = packet.getLong(packet.readerIndex());
        if (routeId != 0L) {
            minecraftServer.execute(() -> StationMtrBridge.onMtrRouteDeleted(minecraftServer, routeId));
        }
    }
}
