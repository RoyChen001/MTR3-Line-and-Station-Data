package com.stationdata.mixin;

import com.stationdata.client.screen.DiagramEditorScreen;
import mtr.data.Depot;
import mtr.data.NameColorDataBase;
import mtr.screen.EditDepotScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds a bottom entry button to MTR's {@link EditDepotScreen} that opens {@link DiagramEditorScreen}
 * bound to that depot so all managed depots created/updated from the diagram inherit its bounds.
 */
@Mixin(EditDepotScreen.class)
public abstract class MixinEditDepotScreen extends Screen {

    @Shadow(remap = false)
    @Final
    private int rightPanelsX;

    protected MixinEditDepotScreen(Component title) {
        super(title);
    }

    @Inject(method = "init", at = @At("TAIL"), require = 0)
    private void stationdata$onInit(CallbackInfo ci) {
        final NameColorDataBase raw = ((EditNameColorScreenBaseAccessor) this).stationdata$getData();
        if (!(raw instanceof Depot depot)) {
            return;
        }
        final int btnW = Math.max(96, this.width - this.rightPanelsX - 8);
        final int btnX = this.rightPanelsX + 4;
        final int btnY = Math.max(24, this.height - 24);
        this.addRenderableWidget(
                Button.builder(Component.translatable("gui.stationdata.dashboard.edit_diagrams"), b ->
                        Minecraft.getInstance().setScreen(new DiagramEditorScreen((Screen) (Object) this, "", depot.id)))
                        .bounds(btnX, btnY, btnW, 20)
                        .build()
        );
    }
}
