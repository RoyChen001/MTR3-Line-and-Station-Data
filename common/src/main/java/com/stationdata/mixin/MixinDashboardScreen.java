package com.stationdata.mixin;

import com.stationdata.client.screen.DiagramEditorScreen;
import com.stationdata.client.screen.LineEditorScreen;
import com.stationdata.client.screen.StationEditorScreen;
import mtr.client.ClientData;
import mtr.data.AreaBase;
import mtr.data.Route;
import mtr.data.Station;
import mtr.screen.DashboardList;
import mtr.screen.DashboardScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts MTR's DashboardScreen:
 * <ul>
 *   <li>Takes over new station creation ({@code startEditingArea(Station, true)}) by opening
 *       {@link StationEditorScreen} directly in creation mode.</li>
 *   <li>Adds an "Edit Lines" entry button on the Routes tab opening {@link LineEditorScreen}.</li>
 * </ul>
 */
@Mixin(DashboardScreen.class)
public abstract class MixinDashboardScreen extends Screen {

    @Shadow(remap = false)
    @Final
    private Button buttonTabRoutes;

    @Shadow(remap = false)
    @Final
    private Button buttonTabDepots;

    @Shadow(remap = false)
    private Route editingRoute;

    @Shadow(remap = false)
    private AreaBase editingArea;

    @Shadow(remap = false)
    @Final
    private DashboardList dashboardList;

    @Unique
    private Button stationdata$buttonEditLines;

    @Unique
    private Button stationdata$buttonEditDiagrams;

    protected MixinDashboardScreen(Component title) {
        super(title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void stationdata$onInit(CallbackInfo ci) {
        final int btnY = Math.max(20, this.height - 40);
        this.stationdata$buttonEditLines = this.addRenderableWidget(
                Button.builder(Component.translatable("gui.stationdata.dashboard.edit_lines"), b ->
                        Minecraft.getInstance().setScreen(new LineEditorScreen((Screen) (Object) this)))
                        .bounds(0, btnY, 144, 20)
                        .build()
        );
        this.stationdata$buttonEditDiagrams = this.addRenderableWidget(
                Button.builder(Component.translatable("gui.stationdata.dashboard.edit_diagrams"), b ->
                        Minecraft.getInstance().setScreen(new DiagramEditorScreen((Screen) (Object) this)))
                        .bounds(0, btnY, 144, 20)
                        .build()
        );
        stationdata$updateEditLinesButton();
    }

    @Inject(method = "startEditingArea", at = @At("HEAD"), cancellable = true, remap = false)
    private void stationdata$onStartEditingArea(AreaBase editingArea, boolean isNew, CallbackInfo ci) {
        if (editingArea instanceof Station station) {
            ci.cancel();
            final int initialTab = isNew ? StationEditorScreen.TAB_BASIC : StationEditorScreen.TAB_AREAS;
            Minecraft.getInstance().setScreen(new StationEditorScreen(station, (DashboardScreen) (Object) this, isNew, initialTab));
        }
    }

    @Inject(method = "startEditingRoute", at = @At("HEAD"), cancellable = true, remap = false)
    private void stationdata$onStartEditingRoute(Route editingRoute, boolean isNew, CallbackInfo ci) {
        if (isNew) {
            ci.cancel();
            Minecraft.getInstance().setScreen(new LineEditorScreen((Screen) (Object) this, true));
        }
    }

    @Inject(method = "toggleButtons", at = @At("TAIL"), remap = false, require = 0)
    private void stationdata$onToggleButtons(CallbackInfo ci) {
        stationdata$updateEditLinesButton();
    }

    @Unique
    private void stationdata$updateEditLinesButton() {
        final boolean hasPerm = ClientData.hasPermission();
        final int btnY = Math.max(20, this.height - 40);
        boolean anyCustomShown = false;

        if (this.stationdata$buttonEditLines != null) {
            final boolean onRoutesTab = this.buttonTabRoutes != null && !this.buttonTabRoutes.active;
            final boolean showLines = onRoutesTab && this.editingRoute == null && hasPerm;
            this.stationdata$buttonEditLines.visible = showLines;
            this.stationdata$buttonEditLines.setPosition(0, btnY);
            if (showLines) anyCustomShown = true;
        }
        if (this.stationdata$buttonEditDiagrams != null) {
            final boolean onDepotsTab = this.buttonTabDepots != null && !this.buttonTabDepots.active;
            final boolean showDiagrams = onDepotsTab && this.editingArea == null && hasPerm;
            this.stationdata$buttonEditDiagrams.visible = showDiagrams;
            this.stationdata$buttonEditDiagrams.setPosition(0, btnY);
            if (showDiagrams) anyCustomShown = true;
        }
        if (anyCustomShown && this.dashboardList != null) {
            this.dashboardList.height = Math.max(40, this.height - 60);
        }
    }
}
