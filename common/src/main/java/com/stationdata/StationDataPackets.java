package com.stationdata;

import net.minecraft.resources.ResourceLocation;

public interface StationDataPackets {
    ResourceLocation PACKET_SYNC_SNAPSHOT_S2C = new ResourceLocation(StationDataMod.MOD_ID, "sync_snapshot");
    ResourceLocation PACKET_SAVE_STATION_C2S = new ResourceLocation(StationDataMod.MOD_ID, "save_station");
    ResourceLocation PACKET_OPEN_EDITOR_S2C = new ResourceLocation(StationDataMod.MOD_ID, "open_editor");
}
