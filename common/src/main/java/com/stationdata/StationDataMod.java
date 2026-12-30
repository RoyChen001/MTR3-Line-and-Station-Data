package com.stationdata;

import com.stationdata.command.StationDataCommands;
import com.stationdata.core.StationDataNetwork;
import com.stationdata.core.StationDataRuntime;
import com.stationdata.core.StationDataStore;
import com.stationdata.core.StationMtrBridge;
import dev.architectury.event.events.common.CommandRegistrationEvent;
import mtr.Registry;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;

public final class StationDataMod {
    public static final String MOD_ID = "stationdata";
    public static final Logger LOGGER = LogManager.getLogger("StationData");

    private static final LevelResource DATA_ROOT = new LevelResource("data/stationdata");
    private static int tickCounter = 0;

    private StationDataMod() {
    }

    public static void init() {
        Registry.registerNetworkReceiver(
                StationDataPackets.PACKET_SAVE_STATION_C2S,
                StationDataNetwork::receiveSaveStationC2S
        );
        Registry.registerNetworkReceiver(
                StationDataPackets.PACKET_SAVE_LINE_C2S,
                StationDataNetwork::receiveSaveLineC2S
        );
        Registry.registerNetworkReceiver(
                StationDataPackets.PACKET_DELETE_LINE_C2S,
                StationDataNetwork::receiveDeleteLineC2S
        );
        Registry.registerNetworkReceiver(
                StationDataPackets.PACKET_SAVE_DIAGRAM_C2S,
                StationDataNetwork::receiveSaveDiagramC2S
        );
        Registry.registerNetworkReceiver(
                StationDataPackets.PACKET_DELETE_DIAGRAM_C2S,
                StationDataNetwork::receiveDeleteDiagramC2S
        );

        CommandRegistrationEvent.EVENT.register((dispatcher, registryAccess, selection) ->
                StationDataCommands.register(dispatcher));

        Registry.registerServerStartingEvent(server -> {
            try {
                final Path dir = server.getWorldPath(DATA_ROOT);
                final StationDataStore store = new StationDataStore(dir);
                store.loadFromDisk();
                StationDataRuntime.attachServer(store, Thread.currentThread());
                StationMtrBridge.attachServer(server);
                StationMtrBridge.reconcileAllLevels(server, true, false);
                LOGGER.info("[StationData] Loaded {} station(s) and {} line(s) from {}",
                        store.snapshot().stations.size(), store.snapshot().lines.size(), dir);
            } catch (Exception e) {
                LOGGER.error("[StationData] Failed to initialize server store: {}", e.toString());
            }
        });

        Registry.registerServerStoppingEvent(server -> {
            StationMtrBridge.detachServer();
            StationDataRuntime.detachServer();
            tickCounter = 0;
        });

        Registry.registerPlayerJoinEvent(player -> {
            final StationDataStore store = StationDataRuntime.serverStore();
            if (store != null) {
                StationDataNetwork.sendSnapshotToPlayer(player, store.snapshot());
            }
        });

        // Immediate deferred sync (for newly loaded dimensions) + lightweight 2-second safety net
        // in case an external mod mutates RailwayData.stations without calling DataCache.sync().
        Registry.registerTickEvent(server -> {
            tickCounter++;
            if (!StationMtrBridge.isApplyingToMtr()
                    && (StationMtrBridge.consumePendingReconcile() || tickCounter % 40 == 0)) {
                StationMtrBridge.reconcileAllLevels(server, false, true);
            }
        });
    }
}
