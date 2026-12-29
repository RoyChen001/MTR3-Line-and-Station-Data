package com.stationdata.mixin;

import mtr.data.NameColorDataBase;
import mtr.screen.DashboardScreen;
import mtr.screen.EditNameColorScreenBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = EditNameColorScreenBase.class, remap = false)
public interface EditNameColorScreenBaseAccessor {
    @Accessor("data")
    NameColorDataBase stationdata$getData();

    @Accessor("dashboardScreen")
    DashboardScreen stationdata$getDashboardScreen();
}
