package com.stationdata.fabric;

import com.stationdata.StationDataClient;
import net.fabricmc.api.ClientModInitializer;

public final class StationDataFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        StationDataClient.init();
    }
}
