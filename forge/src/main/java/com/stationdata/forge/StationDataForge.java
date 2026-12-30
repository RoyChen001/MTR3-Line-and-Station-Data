package com.stationdata.forge;

import com.stationdata.StationDataClient;
import com.stationdata.StationDataMod;
import com.stationdata.client.render.StationAreaWorldRenderer;
import dev.architectury.platform.forge.EventBuses;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;

@Mod(StationDataMod.MOD_ID)
public final class StationDataForge {
    public StationDataForge() {
        final IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        EventBuses.registerModEventBus(StationDataMod.MOD_ID, modBus);
        StationDataMod.init();
        if (FMLEnvironment.dist == Dist.CLIENT) {
            modBus.register(ClientSetupHandler.class);
        }
    }

    private static final class ClientSetupHandler {
        @SubscribeEvent
        public static void onClientSetup(FMLClientSetupEvent event) {
            StationDataClient.init();
            MinecraftForge.EVENT_BUS.addListener((RenderLevelStageEvent renderEvent) -> {
                if (renderEvent.getStage() == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
                    StationAreaWorldRenderer.render(
                            renderEvent.getPoseStack(),
                            renderEvent.getCamera().getPosition()
                    );
                }
            });
        }
    }
}
