package com.stationdata.fabric;

import com.stationdata.StationDataClient;
import com.stationdata.client.render.StationAreaWorldRenderer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;

public final class StationDataFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        StationDataClient.init();
        WorldRenderEvents.AFTER_TRANSLUCENT.register(context ->
                StationAreaWorldRenderer.render(context.matrixStack(), context.camera().getPosition()));
    }
}
