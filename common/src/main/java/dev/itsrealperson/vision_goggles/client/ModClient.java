package dev.itsrealperson.vision_goggles.client;

import dev.architectury.registry.client.level.entity.EntityModelLayerRegistry;
import dev.architectury.registry.client.rendering.BlockEntityRendererRegistry;
import dev.architectury.registry.menu.MenuRegistry;
import dev.itsrealperson.vision_goggles.client.gui.ModificationStationScreen;
import dev.itsrealperson.vision_goggles.client.renderer.ModificationStationRenderer;
import dev.itsrealperson.vision_goggles.registry.ModBlockEntities;
import dev.itsrealperson.vision_goggles.registry.ModMenus;

import dev.itsrealperson.vision_goggles.client.hud.DurabilityModule;
import dev.itsrealperson.vision_goggles.client.hud.GogglesStatusModule;

public class ModClient {
    private static boolean warnedShaderPackThisSession = false;

    public static void init() {
        BlockEntityRendererRegistry.register(ModBlockEntities.MODIFICATION_STATION_BE.get(), ModificationStationRenderer::new);
        MenuRegistry.registerScreenFactory(ModMenus.MODIFICATION_STATION_MENU.get(), ModificationStationScreen::new);
        ModKeyMappings.init();
        dev.itsrealperson.vision_core.api.VisionCoreClientAPI.registerNightVisionProvider(
                dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI::isNightVisionActive);
        VisionRenderer.init();
        ClientLuaUploadCommand.init();
        dev.architectury.event.events.client.ClientPlayerEvent.CLIENT_PLAYER_JOIN.register(player -> {
            if (!warnedShaderPackThisSession
                    && dev.itsrealperson.vision_goggles.util.ModConfig.shouldWarnShaderPackIncompatibility()
                    && dev.itsrealperson.vision_core.client.IrisCompat.isShaderPackInUse()) {
                warnedShaderPackThisSession = true;
                player.displayClientMessage(
                        net.minecraft.network.chat.Component.translatable("message.vision_goggles.shader_pack_warning")
                                .withStyle(net.minecraft.ChatFormatting.YELLOW),
                        false
                );
            }
        });
        dev.architectury.event.events.client.ClientPlayerEvent.CLIENT_PLAYER_QUIT.register(player -> {
            warnedShaderPackThisSession = false;
            dev.itsrealperson.vision_goggles.scripting.LuaModuleManager.restoreLocalScripts();
            dev.itsrealperson.vision_goggles.util.ModConfig.restoreLocalCommonConfig();
            ThermalEntityPainter.clearThermalCache();
            TacticalPingManager.clear();
        });

        dev.architectury.registry.ReloadListenerRegistry.register(
                net.minecraft.server.packs.PackType.CLIENT_RESOURCES,
                (net.minecraft.server.packs.resources.ResourceManagerReloadListener) resourceManager -> {
                    VisionShaderManager.clearCache();
                    ThermalEntityPainter.clearThermalCache();
                }
        );

        // Registrar módulos del HUD (El orden importa: los primeros se dibujan debajo)
        VisionHUDOverlay.registerModule(new DurabilityModule()); // Primero las grietas (fondo)
        VisionHUDOverlay.registerModule(new GogglesStatusModule()); // Batería y Modo (Encima)
        VisionHUDOverlay.registerModule(new dev.itsrealperson.vision_goggles.client.hud.SonarRadarModule());
        VisionHUDOverlay.registerModule(new dev.itsrealperson.vision_goggles.client.hud.ElytraModule());

        // Registrar ItemProperties para las gafas modulares
        dev.architectury.registry.item.ItemPropertiesRegistry.register(
            dev.itsrealperson.vision_goggles.registry.ModItems.MODULAR_GOGGLES.get(),
            new net.minecraft.resources.ResourceLocation(dev.itsrealperson.vision_goggles.Vision_goggles.MOD_ID, "mode"),
            (stack, level, entity, seed) -> {
                if (stack.hasTag() && stack.getTag().contains(dev.itsrealperson.vision_goggles.util.ModConstants.TAG_MODE)) {
                    return stack.getTag().getInt(dev.itsrealperson.vision_goggles.util.ModConstants.TAG_MODE);
                }
                return 0.0f;
            }
        );

        dev.architectury.registry.item.ItemPropertiesRegistry.register(
            dev.itsrealperson.vision_goggles.registry.ModItems.PRO_MODULAR_GOGGLES.get(),
            new net.minecraft.resources.ResourceLocation(dev.itsrealperson.vision_goggles.Vision_goggles.MOD_ID, "mode"),
            (stack, level, entity, seed) -> {
                if (stack.hasTag() && stack.getTag().contains(dev.itsrealperson.vision_goggles.util.ModConstants.TAG_MODE)) {
                    return stack.getTag().getInt(dev.itsrealperson.vision_goggles.util.ModConstants.TAG_MODE);
                }
                return 0.0f;
            }
        );

    }

    public static void handleConfigSync(String jsonPayload) {
        boolean allowBackup = !net.minecraft.client.Minecraft.getInstance().hasSingleplayerServer();
        dev.itsrealperson.vision_goggles.util.ModConfig.applyCommonJson(jsonPayload, allowBackup);
        dev.itsrealperson.vision_goggles.Vision_goggles.LOGGER.info("[Vision Goggles] Config synced from server.");
    }

}
