package dev.itsrealperson.vision_goggles.util;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.architectury.platform.Platform;
import dev.itsrealperson.vision_goggles.Vision_goggles;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class ModConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static CommonConfig common = new CommonConfig();
    public static ClientConfig client = new ClientConfig();
    private static CommonConfig localCommonBackup = null;
    private static final java.util.Map<ResourceLocation, Float> BATTERY_MAP = new java.util.HashMap<>();

    public static class CommonConfig {
        // ── Battery durations (ticks) ─────────────────────────────────────
        public int nvgDurationTicks      = 6000;
        public int thermalDurationTicks  = 9000;
        public int hydroDurationTicks    = 6000;
        public int biometricDurationTicks = 4500;
        public int modularDurationTicks  = 6000;

        // ── Battery balance ───────────────────────────────────────────────
        /** Global multiplier applied to all active battery drain (1.0 = normal, 2.0 = double drain). */
        public float batteryDrainMultiplier    = 1.0f;
        /** Per-tick standby drain when modules are installed but mode is off. */
        public float batteryStandbyDrain       = 0.001f;
        /** Capacity multiplier applied by the Battery Expansion module. */
        public float batteryExpansionMultiplier = 1.5f;
        /** Per-tick charge rate of the Solar module. */
        public float solarChargeRate           = 1.5f;
        /** Extra battery items that can charge goggles. Format: "item_id|charge_fraction". */
        public List<String> extraBatteryItems  = new ArrayList<>(List.of("minecraft:iron_ingot|0.1", "minecraft:copper_ingot|0.25"));

        // ── Durability ────────────────────────────────────────────────────
        /** Max durability of goggles items. Default: 300. Requires server restart to affect existing items. */
        public int gogglesDurability    = 300;
        /** Fraction of incoming damage transferred to goggles (0.25 = 1/4). Range: 0.0–1.0. */
        public float damageTransferRatio = 0.25f;

        // ── NVG glare (flashlight blinding) ───────────────────────────────
        /** Max range in blocks at which a flashlight can blind NVG users. */
        public int nvgGlareMaxRange            = 25;
        /** Residual glare factor when the NVG user faces away from the light (0.0–1.0). */
        public float nvgGlareBackFactor        = 0.05f;
        /** Glare intensity for generic held-light items (non-mod flashlight). */
        public float nvgGenericLightIntensity  = 1.5f;

        // ── Flashlight ────────────────────────────────────────────────────
        /** Max simultaneous flashlights rendered per client. Range: 1–16. */
        public int maxSimultaneousFlashlights  = 16;

        // ── Modular Goggles Slots ─────────────────────────────────────────
        /** Max modules that can be installed in base Modular Goggles. Default: 2. */
        public int modularMaxModules = 2;
        /** Max modules that can be installed in Pro Modular Goggles. Default: 4. */
        public int proModularMaxModules = 4;

        // ── Security / Permissions ────────────────────────────────────────
        /** Required OP permission level for Lua/config admin actions (2..4). Default: 4. */
        public int luaAdminLevel = 4;
    }

    public static class ClientConfig {
        public int nvgColorTheme             = 0; // 0: Green, 1: White, 2: Cyan
        public boolean showCoordinates       = true;
        public boolean showSaturation        = true;
        public boolean showOxygenCounter     = true;
        public boolean showLowDurabilityWarning = true;
        public boolean acceptServerLuaScripts = true;
    }

    // ─── Serialization helpers ────────────────────────────────────────────────

    /** Serializes the current CommonConfig to JSON (used by ConfigSyncPacket). */
    public static String toCommonJson() {
        return GSON.toJson(common);
    }

    /** Replaces CommonConfig from a JSON string (no local backup; used by ConfigSavePacket). */
    public static void applyCommonJson(String jsonStr) {
        applyCommonJson(jsonStr, false);
    }

    /** Replaces CommonConfig from a JSON string, optionally backing up localCommonBackup for multiplayer sync. */
    public static void applyCommonJson(String jsonStr, boolean allowBackup) {
        if (jsonStr == null || jsonStr.isEmpty()) return;
        try {
            com.google.gson.JsonElement element = com.google.gson.JsonParser.parseString(jsonStr);
            if (element == null || !element.isJsonObject()) return;
            com.google.gson.JsonObject json = element.getAsJsonObject();

            if (allowBackup && localCommonBackup == null && common != null) {
                localCommonBackup = GSON.fromJson(GSON.toJson(common), CommonConfig.class);
            }

            CommonConfig updated = new CommonConfig();

            if (json.has("nvgDurationTicks") && !json.get("nvgDurationTicks").isJsonNull())
                updated.nvgDurationTicks = Math.max(20, Math.min(720000, json.get("nvgDurationTicks").getAsInt()));
            if (json.has("thermalDurationTicks") && !json.get("thermalDurationTicks").isJsonNull())
                updated.thermalDurationTicks = Math.max(20, Math.min(720000, json.get("thermalDurationTicks").getAsInt()));
            if (json.has("hydroDurationTicks") && !json.get("hydroDurationTicks").isJsonNull())
                updated.hydroDurationTicks = Math.max(20, Math.min(720000, json.get("hydroDurationTicks").getAsInt()));
            if (json.has("biometricDurationTicks") && !json.get("biometricDurationTicks").isJsonNull())
                updated.biometricDurationTicks = Math.max(20, Math.min(720000, json.get("biometricDurationTicks").getAsInt()));
            if (json.has("modularDurationTicks") && !json.get("modularDurationTicks").isJsonNull())
                updated.modularDurationTicks = Math.max(20, Math.min(720000, json.get("modularDurationTicks").getAsInt()));

            if (json.has("batteryDrainMultiplier") && !json.get("batteryDrainMultiplier").isJsonNull())
                updated.batteryDrainMultiplier = Math.max(0.1f, Math.min(100.0f, json.get("batteryDrainMultiplier").getAsFloat()));
            if (json.has("batteryStandbyDrain") && !json.get("batteryStandbyDrain").isJsonNull())
                updated.batteryStandbyDrain = Math.max(0.0f, Math.min(10.0f, json.get("batteryStandbyDrain").getAsFloat()));
            if (json.has("batteryExpansionMultiplier") && !json.get("batteryExpansionMultiplier").isJsonNull())
                updated.batteryExpansionMultiplier = Math.max(1.0f, Math.min(20.0f, json.get("batteryExpansionMultiplier").getAsFloat()));
            if (json.has("solarChargeRate") && !json.get("solarChargeRate").isJsonNull())
                updated.solarChargeRate = Math.max(0.1f, Math.min(100.0f, json.get("solarChargeRate").getAsFloat()));

            if (json.has("extraBatteryItems") && !json.get("extraBatteryItems").isJsonNull() && json.get("extraBatteryItems").isJsonArray()) {
                List<String> items = new ArrayList<>();
                for (com.google.gson.JsonElement item : json.getAsJsonArray("extraBatteryItems")) {
                    if (item != null && !item.isJsonNull()) {
                        items.add(item.getAsString());
                    }
                }
                updated.extraBatteryItems = items;
            }

            if (json.has("gogglesDurability") && !json.get("gogglesDurability").isJsonNull())
                updated.gogglesDurability = Math.max(1, Math.min(100000, json.get("gogglesDurability").getAsInt()));
            if (json.has("damageTransferRatio") && !json.get("damageTransferRatio").isJsonNull())
                updated.damageTransferRatio = Math.max(0.0f, Math.min(1.0f, json.get("damageTransferRatio").getAsFloat()));

            if (json.has("nvgGlareMaxRange") && !json.get("nvgGlareMaxRange").isJsonNull())
                updated.nvgGlareMaxRange = Math.max(1, Math.min(256, json.get("nvgGlareMaxRange").getAsInt()));
            if (json.has("nvgGlareBackFactor") && !json.get("nvgGlareBackFactor").isJsonNull())
                updated.nvgGlareBackFactor = Math.max(0.0f, Math.min(1.0f, json.get("nvgGlareBackFactor").getAsFloat()));
            if (json.has("nvgGenericLightIntensity") && !json.get("nvgGenericLightIntensity").isJsonNull())
                updated.nvgGenericLightIntensity = Math.max(0.0f, Math.min(20.0f, json.get("nvgGenericLightIntensity").getAsFloat()));

            if (json.has("maxSimultaneousFlashlights") && !json.get("maxSimultaneousFlashlights").isJsonNull())
                updated.maxSimultaneousFlashlights = Math.max(1, Math.min(16, json.get("maxSimultaneousFlashlights").getAsInt()));

            if (json.has("modularMaxModules") && !json.get("modularMaxModules").isJsonNull()) {
                updated.modularMaxModules = clampSlots(json.get("modularMaxModules").getAsInt());
                if (dev.itsrealperson.vision_goggles.item.ModularGogglesItem.getCustomModularMax() > 0) {
                    dev.itsrealperson.vision_goggles.item.ModularGogglesItem.setCustomModularMax(updated.modularMaxModules);
                }
            }
            if (json.has("proModularMaxModules") && !json.get("proModularMaxModules").isJsonNull()) {
                updated.proModularMaxModules = clampSlots(json.get("proModularMaxModules").getAsInt());
                if (dev.itsrealperson.vision_goggles.item.ModularGogglesItem.getCustomProMax() > 0) {
                    dev.itsrealperson.vision_goggles.item.ModularGogglesItem.setCustomProMax(updated.proModularMaxModules);
                }
            }
            if (json.has("luaAdminLevel") && !json.get("luaAdminLevel").isJsonNull()) {
                updated.luaAdminLevel = Math.max(2, Math.min(4, json.get("luaAdminLevel").getAsInt()));
            }

            common = updated;
            updateBatteryMap();
        } catch (Exception e) {
            Vision_goggles.LOGGER.error("[Vision Goggles] Failed to apply synced config: {}", e.getMessage(), e);
        }
    }

    /** Restores the backed-up local CommonConfig when disconnecting from a multiplayer server. */
    public static void restoreLocalCommonConfig() {
        if (localCommonBackup != null) {
            common = localCommonBackup;
            localCommonBackup = null;
            updateBatteryMap();
            Vision_goggles.LOGGER.info("[Vision Goggles] Restored local common config after server disconnect.");
        }
    }

    // ─── Load / Save ─────────────────────────────────────────────────────────

    public static void load() {
        loadCommon();
        loadClient();
        updateBatteryMap();
    }

    private static <T> T loadConfig(String filename, Class<T> clazz, T fallback) {
        File configFile = Platform.getConfigFolder().resolve(filename).toFile();
        if (configFile.exists()) {
            try (FileReader reader = new FileReader(configFile)) {
                T loaded = GSON.fromJson(reader, clazz);
                return loaded != null ? loaded : fallback;
            } catch (IOException e) {
                Vision_goggles.LOGGER.error("[Vision Goggles] Failed to load config file '{}'", filename, e);
            }
        } else {
            saveConfig(filename, fallback);
        }
        return fallback;
    }

    private static void saveConfig(String filename, Object configObj) {
        File configFile = Platform.getConfigFolder().resolve(filename).toFile();
        try (FileWriter writer = new FileWriter(configFile)) {
            GSON.toJson(configObj, writer);
        } catch (IOException e) {
            Vision_goggles.LOGGER.error("[Vision Goggles] Failed to save config file '{}'", filename, e);
        }
    }

    private static void loadCommon() {
        common = loadConfig("vision_goggles-common.json", CommonConfig.class, common);
    }

    private static void loadClient() {
        client = loadConfig("vision_goggles-client.json", ClientConfig.class, client);
    }

    public static void saveCommon() { saveConfig("vision_goggles-common.json", common); }
    public static void saveClient() { saveConfig("vision_goggles-client.json", client); }
    public static void save() { saveCommon(); saveClient(); }

    // ─── Battery duration getters ─────────────────────────────────────────────
    public static int getNvgDuration()        { return common.nvgDurationTicks; }
    public static int getThermalDuration()    { return common.thermalDurationTicks; }
    public static int getHydroDuration()      { return common.hydroDurationTicks; }
    public static int getBiometricDuration()  { return common.biometricDurationTicks; }
    public static int getModularDuration()    { return common.modularDurationTicks; }

    // ─── Battery balance getters ──────────────────────────────────────────────
    public static float getBatteryDrainMultiplier()     { return Math.max(0.1f, common.batteryDrainMultiplier); }
    public static float getBatteryStandbyDrain()        { return Math.max(0.0f, common.batteryStandbyDrain); }
    public static float getBatteryExpansionMultiplier() { return Math.max(1.0f, common.batteryExpansionMultiplier); }
    public static float getSolarChargeRate()            { return Math.max(0.1f, common.solarChargeRate); }
    public static List<String> getExtraBatteryItems()   { return common.extraBatteryItems; }

    // ─── Durability getters ───────────────────────────────────────────────────
    public static int getGogglesDurability()    { return Math.max(1, common.gogglesDurability); }
    public static float getDamageTransferRatio() { return Math.max(0.0f, Math.min(1.0f, common.damageTransferRatio)); }

    // ─── NVG glare getters ────────────────────────────────────────────────────
    public static int getNvgGlareMaxRange()           { return Math.max(1, common.nvgGlareMaxRange); }
    public static float getNvgGlareBackFactor()       { return Math.max(0.0f, Math.min(1.0f, common.nvgGlareBackFactor)); }
    public static float getNvgGenericLightIntensity() { return Math.max(0.0f, common.nvgGenericLightIntensity); }

    // ─── Flashlight getter ────────────────────────────────────────────────────
    public static int getMaxFlashlights() { return Math.max(1, Math.min(16, common.maxSimultaneousFlashlights)); }

    // ─── Slot capacity getters ────────────────────────────────────────────────
    public static final int MIN_SLOTS = 1;
    public static final int MAX_SLOTS = 16;

    public static int clampSlots(int count) {
        return Math.max(MIN_SLOTS, Math.min(MAX_SLOTS, count));
    }

    public static int getModularMaxModules()    { return clampSlots(common.modularMaxModules); }
    public static int getProModularMaxModules() { return clampSlots(common.proModularMaxModules); }

    // ─── Security / permission getters ────────────────────────────────────────
    public static int getLuaAdminLevel() { return Math.max(2, Math.min(4, common.luaAdminLevel)); }

    // ─── Client getters ───────────────────────────────────────────────────────
    public static int getNvgColorTheme()             { return client.nvgColorTheme; }
    public static boolean shouldShowCoordinates()    { return client.showCoordinates; }
    public static boolean shouldShowSaturation()     { return client.showSaturation; }
    public static boolean shouldShowOxygen()         { return client.showOxygenCounter; }
    public static boolean shouldShowDurabilityWarning() { return client.showLowDurabilityWarning; }
    public static boolean shouldAcceptServerLuaScripts() { return client.acceptServerLuaScripts; }

    // ─── Battery map ─────────────────────────────────────────────────────────
    public static void updateBatteryMap() {
        BATTERY_MAP.clear();
        for (String entry : common.extraBatteryItems) {
            try {
                String[] parts = entry.split("\\|");
                String idStr = parts[0].trim();
                float charge = 0.5f;
                if (parts.length > 1) {
                    float val = Float.parseFloat(parts[1].trim());
                    charge = (val > 1.0f) ? val / 100.0f : val;
                }
                ResourceLocation loc = idStr.contains(":") ? new ResourceLocation(idStr) : new ResourceLocation("minecraft", idStr);
                BATTERY_MAP.put(loc, charge);
            } catch (Exception e) {
                Vision_goggles.LOGGER.warn("[Vision Goggles] Failed to parse config entry '{}': {}", entry, e.getMessage());
            }
        }
    }

    public static float getBatteryCharge(ItemStack stack) {
        if (stack.isEmpty()) return 0.0f;
        if (stack.getItem() == dev.itsrealperson.vision_goggles.registry.ModItems.NVG_BATTERY.get()) return 0.5f;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (BATTERY_MAP.containsKey(id)) return BATTERY_MAP.get(id);
        return 0.0f;
    }
}
