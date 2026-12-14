package dev.itsrealperson.vision_core.forge;

import dev.architectury.platform.forge.EventBuses;
import dev.itsrealperson.vision_core.VisionCore;
import dev.itsrealperson.vision_core.client.VisionCoreClient;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

/**
 * Forge entrypoint for Vision Core ({@value VisionCore#MOD_ID}).
 */
@Mod(VisionCore.MOD_ID)
public final class VisionCoreForge {
    public VisionCoreForge() {
        IEventBus modEventBus = FMLJavaModLoadingContext.get().getModEventBus();
        EventBuses.registerModEventBus(VisionCore.MOD_ID, modEventBus);
        modEventBus.addListener(this::onClientSetup);

        VisionCore.init();
    }

    private void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> VisionCoreClient::init));
    }
}
