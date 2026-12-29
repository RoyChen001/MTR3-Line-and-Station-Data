package com.stationdata.mixin;

import com.stationdata.core.StationDataRuntime;
import com.stationdata.data.StationArea;
import com.stationdata.data.StationRecord;
import mtr.data.AreaBase;
import mtr.data.Station;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collections;
import java.util.List;

/**
 * Takes over MTR 3's station bounds containment and intersection checks so stations can have
 * exact, unlimited multi-rectangle shapes (L-shaped / T-shaped / irregular complexes).
 */
@Mixin(value = AreaBase.class, remap = false)
public abstract class MixinAreaBase {

    @Inject(method = "inArea(II)Z", at = @At("HEAD"), cancellable = true)
    private void stationdata$inArea(int posX, int posZ, CallbackInfoReturnable<Boolean> cir) {
        final Object self = this;
        if (!(self instanceof Station station)) {
            return;
        }
        final StationRecord rec = StationDataRuntime.lookupStation(station.id);
        if (rec != null && rec.hasCustomAreas()) {
            cir.setReturnValue(rec.containsPoint(posX, posZ));
        }
    }

    @Inject(method = "intersecting(Lmtr/data/AreaBase;)Z", at = @At("HEAD"), cancellable = true)
    private void stationdata$intersecting(AreaBase other, CallbackInfoReturnable<Boolean> cir) {
        if (other == null) {
            return;
        }
        final AreaBase self = (AreaBase) (Object) this;
        final StationRecord selfRec = (self instanceof Station st) ? StationDataRuntime.lookupStation(st.id) : null;
        final StationRecord otherRec = (other instanceof Station st) ? StationDataRuntime.lookupStation(st.id) : null;

        final boolean selfCustom = selfRec != null && selfRec.hasCustomAreas();
        final boolean otherCustom = otherRec != null && otherRec.hasCustomAreas();
        if (!selfCustom && !otherCustom) {
            return;
        }

        final List<StationArea> selfAreas = selfCustom ? selfRec.areas : fallbackAreaOf(self);
        final List<StationArea> otherAreas = otherCustom ? otherRec.areas : fallbackAreaOf(other);
        if (selfAreas.isEmpty() || otherAreas.isEmpty()) {
            cir.setReturnValue(false);
            return;
        }
        for (StationArea a : selfAreas) {
            for (StationArea b : otherAreas) {
                if (a.intersects(b)) {
                    cir.setReturnValue(true);
                    return;
                }
            }
        }
        cir.setReturnValue(false);
    }

    private static List<StationArea> fallbackAreaOf(AreaBase area) {
        if (area == null || !AreaBase.nonNullCorners(area)) {
            return Collections.emptyList();
        }
        return List.of(new StationArea(
                area.corner1.getA(), area.corner1.getB(),
                area.corner2.getA(), area.corner2.getB()));
    }
}
