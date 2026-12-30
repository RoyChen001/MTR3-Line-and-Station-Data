package com.stationdata.mixin;

import com.stationdata.core.StationMtrBridge;
import mtr.data.Depot;
import mtr.data.Siding;
import mtr.data.TrainServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

/**
 * Enforces explicit siding ownership for managed depots created by StationData diagrams,
 * preventing overlapping depots from stealing each other's sidings during dispatch or path generation.
 */
@Mixin(value = Depot.class, remap = false)
public abstract class MixinDepot {

    @Inject(method = "requestDeploy(JLmtr/data/TrainServer;)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void stationdata$onRequestDeploy(long sidingId, TrainServer train, CallbackInfo ci) {
        final long depotId = ((Depot) (Object) this).id;
        if (!StationMtrBridge.isSidingAllowedForDepot(depotId, sidingId)) {
            ci.cancel();
        }
    }

    @ModifyVariable(method = "generateMainRoute", at = @At("HEAD"), argsOnly = true, remap = false, require = 0)
    private Set<Siding> stationdata$filterSidingsForGenerate(Set<Siding> sidings) {
        final long depotId = ((Depot) (Object) this).id;
        return StationMtrBridge.filterSidingsForDepot(depotId, sidings);
    }
}
