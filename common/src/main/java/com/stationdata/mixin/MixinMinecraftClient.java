package com.stationdata.mixin;

import com.stationdata.StationDataClient;
import com.stationdata.client.render.StationAreaWorldRenderer;
import com.stationdata.client.screen.StationEditorScreen;
import com.stationdata.core.StationDataRuntime;
import mtr.data.NameColorDataBase;
import mtr.data.Station;
import mtr.screen.DashboardScreen;
import mtr.screen.EditStationScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts MTR's {@link EditStationScreen} to open StationData's unified {@link StationEditorScreen},
 * and clears client-side snapshot state when leaving a world.
 */
@Mixin(Minecraft.class)
public abstract class MixinMinecraftClient {

    @ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
    private Screen stationdata$replaceEditStationScreen(Screen screen) {
        if (screen instanceof EditStationScreen editScreen) {
            if (StationDataClient.consumeVanillaBypass()) {
                return screen;
            }
            final EditNameColorScreenBaseAccessor accessor = (EditNameColorScreenBaseAccessor) editScreen;
            final NameColorDataBase data = accessor.stationdata$getData();
            if (data instanceof Station station) {
                final DashboardScreen dashboard = accessor.stationdata$getDashboardScreen();
                return new StationEditorScreen(station, dashboard);
            }
        }
        return screen;
    }

    @Inject(method = "clearLevel(Lnet/minecraft/client/gui/screens/Screen;)V", at = @At("HEAD"))
    private void stationdata$onClearLevel(Screen screen, CallbackInfo ci) {
        StationAreaWorldRenderer.clear();
        StationDataRuntime.resetClient();
    }
}
