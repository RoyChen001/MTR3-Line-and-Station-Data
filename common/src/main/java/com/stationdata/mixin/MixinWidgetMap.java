package com.stationdata.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.stationdata.core.StationDataRuntime;
import com.stationdata.data.StationArea;
import com.stationdata.data.StationRecord;
import mtr.data.AreaBase;
import mtr.data.Station;
import mtr.screen.WidgetMap;
import net.minecraft.util.Tuple;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Enhances MTR's {@link WidgetMap} so stations with composite multi-rectangle bounds (L/T-shaped)
 * render every individual sub-rectangle on the vanilla MTR Dashboard map instead of only their
 * enclosing AABB.
 *
 * <p>Uses {@code require = 0} on all redirects so minor MTR fork refactors can never prevent startup.
 */
@Mixin(WidgetMap.class)
public abstract class MixinWidgetMap {

    @Unique
    private Station stationdata$currentStation;

    @Shadow(remap = false)
    private void drawRectangleFromWorldCoords(BufferBuilder buffer, Tuple<Integer, Integer> corner1, Tuple<Integer, Integer> corner2, int color) {
        throw new AssertionError();
    }

    @Shadow(remap = false)
    private void drawOutlineFromWorldCoords(BufferBuilder buffer, Tuple<Integer, Integer> corner1, Tuple<Integer, Integer> corner2, int color) {
        throw new AssertionError();
    }

    @Redirect(
            method = "render(Lnet/minecraft/client/gui/GuiGraphics;IIF)V",
            at = @At(value = "INVOKE", target = "Lmtr/data/AreaBase;nonNullCorners(Lmtr/data/AreaBase;)Z", remap = false),
            require = 0
    )
    private boolean stationdata$captureRenderedArea(AreaBase area) {
        this.stationdata$currentStation = (area instanceof Station st) ? st : null;
        return AreaBase.nonNullCorners(area);
    }

    @Redirect(
            method = "render(Lnet/minecraft/client/gui/GuiGraphics;IIF)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lmtr/screen/WidgetMap;drawRectangleFromWorldCoords(Lcom/mojang/blaze3d/vertex/BufferBuilder;Lnet/minecraft/util/Tuple;Lnet/minecraft/util/Tuple;I)V",
                    remap = false
            ),
            require = 0
    )
    private void stationdata$drawMultiAreaFill(WidgetMap self, BufferBuilder buffer, Tuple<Integer, Integer> c1, Tuple<Integer, Integer> c2, int color) {
        final Station st = this.stationdata$currentStation;
        if (st != null && c1 == st.corner1 && c2 == st.corner2) {
            final StationRecord rec = StationDataRuntime.lookupStation(st.id);
            if (rec != null && rec.areas.size() > 1) {
                for (StationArea area : rec.areas) {
                    drawRectangleFromWorldCoords(buffer, new Tuple<>(area.minX, area.minZ), new Tuple<>(area.maxX, area.maxZ), color);
                }
                return;
            }
        }
        drawRectangleFromWorldCoords(buffer, c1, c2, color);
    }

    @Redirect(
            method = "render(Lnet/minecraft/client/gui/GuiGraphics;IIF)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lmtr/screen/WidgetMap;drawOutlineFromWorldCoords(Lcom/mojang/blaze3d/vertex/BufferBuilder;Lnet/minecraft/util/Tuple;Lnet/minecraft/util/Tuple;I)V",
                    remap = false
            ),
            require = 0
    )
    private void stationdata$drawMultiAreaOutline(WidgetMap self, BufferBuilder buffer, Tuple<Integer, Integer> c1, Tuple<Integer, Integer> c2, int color) {
        final Station st = this.stationdata$currentStation;
        if (st != null && c1 == st.corner1 && c2 == st.corner2) {
            final StationRecord rec = StationDataRuntime.lookupStation(st.id);
            if (rec != null && rec.areas.size() > 1) {
                for (StationArea area : rec.areas) {
                    drawOutlineFromWorldCoords(buffer, new Tuple<>(area.minX, area.minZ), new Tuple<>(area.maxX, area.maxZ), color);
                }
                return;
            }
        }
        drawOutlineFromWorldCoords(buffer, c1, c2, color);
    }
}
