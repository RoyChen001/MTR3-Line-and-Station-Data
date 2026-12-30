package com.stationdata.mixin;

import com.stationdata.core.StationMtrBridge;
import mtr.data.DataCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks MTR 3's {@link DataCache#sync()} so any server-side station addition, rename, corner drag,
 * or deletion triggers immediate real-time synchronization into StationData.
 */
@Mixin(value = DataCache.class, remap = false)
public abstract class MixinDataCache {

    @Inject(method = "sync()V", at = @At("TAIL"))
    private void stationdata$onSync(CallbackInfo ci) {
        final DataCache self = (DataCache) (Object) this;
        StationMtrBridge.applySidingAssignmentsToCache(self);
        StationMtrBridge.onDataCacheSynced(self);
    }
}
