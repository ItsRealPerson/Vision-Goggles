package dev.itsrealperson.vision_goggles.network;

import dev.architectury.networking.NetworkChannel;
import dev.itsrealperson.vision_goggles.Vision_goggles;
import net.minecraft.resources.ResourceLocation;

public class NetworkManager {
    public static final NetworkChannel INSTANCE = NetworkChannel.create(new ResourceLocation(Vision_goggles.MOD_ID, "main"));

    public static void register() {
        INSTANCE.register(EquipPacket.class, EquipPacket::encode, EquipPacket::new, EquipPacket::handle);
        INSTANCE.register(ToggleNVGPacket.class, ToggleNVGPacket::encode, ToggleNVGPacket::new, ToggleNVGPacket::handle);
        INSTANCE.register(BatteryPacket.class, BatteryPacket::encode, BatteryPacket::new, BatteryPacket::handle);
        INSTANCE.register(BatterySyncPacket.class, BatterySyncPacket::encode, BatterySyncPacket::new, BatterySyncPacket::handle);
        INSTANCE.register(ConfigSyncPacket.class, ConfigSyncPacket::encode, ConfigSyncPacket::new, ConfigSyncPacket::handle);
        INSTANCE.register(ConfigSavePacket.class, ConfigSavePacket::encode, ConfigSavePacket::new, ConfigSavePacket::handle);
        INSTANCE.register(ToggleSonarPacket.class, ToggleSonarPacket::encode, ToggleSonarPacket::new, ToggleSonarPacket::handle);
        INSTANCE.register(ToggleFlashlightPacket.class, ToggleFlashlightPacket::toBytes, ToggleFlashlightPacket::new, ToggleFlashlightPacket::handle);
        INSTANCE.register(SyncFlashlightPacket.class, SyncFlashlightPacket::encode, SyncFlashlightPacket::new, SyncFlashlightPacket::handle);
        INSTANCE.register(CycleFlashlightModePacket.class, CycleFlashlightModePacket::encode, CycleFlashlightModePacket::new, CycleFlashlightModePacket::handle);
        INSTANCE.register(OpenLuaScreenPacket.class, OpenLuaScreenPacket::encode, OpenLuaScreenPacket::new, OpenLuaScreenPacket::handle);
        INSTANCE.register(SelectVisionModePacket.class, SelectVisionModePacket::encode, SelectVisionModePacket::new, SelectVisionModePacket::handle);
        INSTANCE.register(AssembleBlueprintPacket.class, AssembleBlueprintPacket::encode, AssembleBlueprintPacket::new, AssembleBlueprintPacket::handle);
        INSTANCE.register(ModifyMinigamePacket.class, ModifyMinigamePacket::encode, ModifyMinigamePacket::new, ModifyMinigamePacket::handle);
        INSTANCE.register(SyncLuaScriptsPacket.class, SyncLuaScriptsPacket::encode, SyncLuaScriptsPacket::new, SyncLuaScriptsPacket::handle);
        INSTANCE.register(UploadLuaScriptPacket.class, UploadLuaScriptPacket::encode, UploadLuaScriptPacket::new, UploadLuaScriptPacket::handle);
        INSTANCE.register(TacticalPingPacket.class, TacticalPingPacket::encode, TacticalPingPacket::new, TacticalPingPacket::handle);
        INSTANCE.register(SyncTacticalPingPacket.class, SyncTacticalPingPacket::encode, SyncTacticalPingPacket::new, SyncTacticalPingPacket::handle);
    }
}
