package com.stationdata.fabric;

import com.stationdata.StationDataMod;
import net.fabricmc.api.ModInitializer;

public final class StationDataFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        StationDataMod.init();
    }
}
