package com.stationdata;

import com.stationdata.client.screen.LineManagerScreen;
import com.stationdata.client.screen.StationEditorScreen;
import com.stationdata.core.StationDataNetwork;
import com.stationdata.core.StationDataRuntime;
import com.stationdata.core.StationMtrBridge;
import com.stationdata.data.StationDataSnapshot;
import mtr.RegistryClient;
import mtr.client.ClientData;
import mtr.data.Station;
import net.minecraft.client.Minecraft;

public final class StationDataClient {

    private static volatile boolean bypassNextEditStationScreen = false;

    private StationDataClient() {
    }

    public static void allowVanillaEditStationScreenOnce() {
        bypassNextEditStationScreen = true;
    }

    public static boolean consumeVanillaBypass() {
        if (bypassNextEditStationScreen) {
            bypassNextEditStationScreen = false;
            return true;
        }
        return false;
    }

    public static void init() {
        RegistryClient.registerNetworkReceiver(StationDataPackets.PACKET_SYNC_SNAPSHOT_S2C, packet -> {
            final StationDataSnapshot snap = StationDataNetwork.decodeSnapshotS2C(packet);
            if (snap == null) {
                return;
            }
            Minecraft.getInstance().execute(() -> {
                StationDataRuntime.updateClientSnapshot(snap);
                StationMtrBridge.applySnapshotToClientMtr(snap);
            });
        });

        RegistryClient.registerNetworkReceiver(StationDataPackets.PACKET_OPEN_EDITOR_S2C, packet -> {
            final long stationId = packet.readLong();
            Minecraft.getInstance().execute(() -> {
                final Station st = ClientData.DATA_CACHE.stationIdMap.get(stationId);
                if (st != null) {
                    Minecraft.getInstance().setScreen(new StationEditorScreen(st, null));
                }
            });
        });

        RegistryClient.registerNetworkReceiver(StationDataPackets.PACKET_OPEN_LINES_EDITOR_S2C, packet -> {
            packet.readBoolean();
            Minecraft.getInstance().execute(() ->
                    Minecraft.getInstance().setScreen(new LineManagerScreen(null)));
        });
    }
}
