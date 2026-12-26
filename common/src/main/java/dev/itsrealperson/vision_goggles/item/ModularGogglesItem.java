package dev.itsrealperson.vision_goggles.item;

import dev.itsrealperson.vision_goggles.util.ModConstants;
import dev.itsrealperson.vision_goggles.util.ModConfig;
import dev.itsrealperson.vision_goggles.util.ModuleType;
import dev.itsrealperson.vision_goggles.util.VisionMode;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;

public class ModularGogglesItem extends VisionGogglesItem {

    private final int maxModules;

    public ModularGogglesItem() {
        this(2);
    }

    public ModularGogglesItem(int maxModules) {
        super(ModConfig::getModularDuration, VisionMode.NIGHT_VISION);
        this.maxModules = maxModules;
    }
    
    @Override
    public void serverTick(ItemStack stack, ServerPlayer player) {
        CompoundTag nbt = stack.getOrCreateTag();
        if (!nbt.contains(ModConstants.TAG_BATTERY)) {
            nbt.putFloat(ModConstants.TAG_BATTERY, (float) getBatteryCapacity(stack));
        }

        List<ModuleType> utils = getUtilityModules(stack);
        boolean warmingUpOrEquipping = isWarmingUpOrEquipping(player, stack);
        // Apply power-related effects from modules
        for (ModuleType util : utils) {
            if (warmingUpOrEquipping && util == ModuleType.SONAR) {
                continue;
            }
            util.tickPower(stack, player);
        }

        // Standby drain if any module is installed and active mode is OFF (skip while equipping goggles in hand)
        if (!nbt.getBoolean(ModConstants.TAG_ACTIVE) && !isEquippingGoggles(player)) {
            if (!getModes(stack).isEmpty() || !utils.isEmpty()) {
                float currentBattery = nbt.getFloat(ModConstants.TAG_BATTERY);
                if (currentBattery > 0) {
                    float newBattery = Math.max(0, currentBattery - ModConfig.getBatteryStandbyDrain());
                    nbt.putFloat(ModConstants.TAG_BATTERY, newBattery);
                    
                    // If battery just died, force sync to tracking clients so flashlights turn off
                    if (currentBattery > 0 && newBattery == 0) {
                        dev.itsrealperson.vision_goggles.network.NetworkManager.INSTANCE.sendToPlayers(
                            player.serverLevel().players(),
                            new dev.itsrealperson.vision_goggles.network.SyncFlashlightPacket(player.getId(), false)
                        );
                    }
                }
            }
        }
        
        super.serverTick(stack, player);
    }

    @Override
    public List<VisionMode> getSupportedModes() {
        return List.of();
    }

    public static VisionMode resolveHardwareVisionMode(String rawId) {
        if (rawId == null || rawId.isEmpty()) return null;
        VisionMode direct = VisionMode.byLocation(rawId);
        if (direct != null) return direct;
        String stripped = rawId.contains(":") ? rawId.substring(rawId.indexOf(':') + 1) : rawId;
        return switch (stripped.toLowerCase()) {
            case "nvg", "night_vision", "nvg_module", "night_vision_module" -> VisionMode.NIGHT_VISION;
            case "thermal", "thermal_module" -> VisionMode.THERMAL;
            case "hydro", "hydro_module" -> VisionMode.HYDRO;
            case "bio", "biometric", "bio_module", "biometric_module" -> VisionMode.BIOMETRIC;
            default -> null;
        };
    }

    public static boolean isRetiredModuleId(String rawId) {
        if (rawId == null || rawId.isEmpty()) return false;
        String stripped = rawId.contains(":") ? rawId.substring(rawId.indexOf(':') + 1) : rawId;
        return "vital_info".equalsIgnoreCase(stripped)
                || "environment".equalsIgnoreCase(stripped)
                || "vital_info_module".equalsIgnoreCase(stripped)
                || "environment_module".equalsIgnoreCase(stripped);
    }

    @Override
    public boolean hasModule(ItemStack stack, String moduleName) {
        if (moduleName == null || moduleName.isEmpty() || isRetiredModuleId(moduleName)) return false;
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(ModConstants.TAG_MODULES)) {
            ListTag modules = tag.getList(ModConstants.TAG_MODULES, Tag.TAG_STRING);
            String strippedReq = moduleName.contains(":") ? moduleName.split(":")[1] : moduleName;
            VisionMode reqVisionMode = resolveHardwareVisionMode(moduleName);

            for (int i = 0; i < modules.size(); i++) {
                String mod = modules.getString(i);
                if (isRetiredModuleId(mod)) {
                    continue;
                }
                if (reqVisionMode != null) {
                    // Hardware vision mode queries must match real vision hardware only (never Lua scripts like thermal_palette)
                    if (resolveHardwareVisionMode(mod) == reqVisionMode) {
                        return true;
                    }
                    continue;
                }

                if (mod.equalsIgnoreCase(moduleName)) return true;
                String strippedMod = mod.contains(":") ? mod.split(":")[1] : mod;
                if (strippedMod.equalsIgnoreCase(strippedReq)) return true;

                // Alias de tipeo: thread_scanner <-> threat_scanner
                if (("thread_scanner".equalsIgnoreCase(strippedReq) && "threat_scanner".equalsIgnoreCase(strippedMod)) ||
                    ("threat_scanner".equalsIgnoreCase(strippedReq) && "thread_scanner".equalsIgnoreCase(strippedMod))) {
                    return true;
                }

                if ("programmable".equalsIgnoreCase(moduleName) || "generic".equalsIgnoreCase(moduleName)) {
                    if (mod.equals(ModConstants.ID_PROGRAMMABLE) || (resolveHardwareVisionMode(mod) == null && ModuleType.byId(mod) == null)) {
                        return true;
                    }
                }

                // Check for ModuleType matches (handles both new ID and legacy name)
                ModuleType type = ModuleType.byId(mod);
                if (type != null) {
                    if (type.getId().equals(moduleName) || type.name().equals(moduleName)) return true;
                }
            }
        }
        return false;
    }

    public List<VisionMode> getModes(ItemStack stack) {
        List<VisionMode> modes = new ArrayList<>();
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(ModConstants.TAG_MODULES)) {
            ListTag modules = tag.getList(ModConstants.TAG_MODULES, Tag.TAG_STRING);
            for (int i = 0; i < modules.size(); i++) {
                String moduleLocation = modules.getString(i);
                VisionMode mode = VisionMode.byLocation(moduleLocation);
                if (mode != null) {
                    modes.add(mode);
                }
            }
        }
        return modes;
    }
    
    public boolean hasBatteryExpansion(ItemStack stack) {
        return getUtilityModules(stack).contains(ModuleType.BATTERY_EXPANSION);
    }

    @Override
    public int getBatteryCapacity() {
        return super.getBatteryCapacity(); 
    }
    
    public int getBatteryCapacity(ItemStack stack) {
        int base = super.getBatteryCapacity();
        if (hasBatteryExpansion(stack)) {
            return (int) (base * ModConfig.getBatteryExpansionMultiplier());
        }
        return base;
    }

    public static final int MIN_SLOTS = ModConfig.MIN_SLOTS;
    public static final int MAX_SLOTS = ModConfig.MAX_SLOTS;

    public static int customModularMax = -1;
    public static int customProMax = -1;

    public static int clampSlots(int max) {
        return ModConfig.clampSlots(max);
    }

    public static void setCustomModularMax(int max) { customModularMax = clampSlots(max); }
    public static void setCustomProMax(int max) { customProMax = clampSlots(max); }
    public static void resetCustomMaxes() {
        customModularMax = -1;
        customProMax = -1;
    }
    public static int getCustomModularMax() { return customModularMax; }
    public static int getCustomProMax() { return customProMax; }

    public int getMaxModules() {
        if (this instanceof ProModularGogglesItem) {
            if (customProMax > 0) return customProMax;
            return ModConfig.getProModularMaxModules();
        } else {
            if (customModularMax > 0) return customModularMax;
            return ModConfig.getModularMaxModules();
        }
    }

    public boolean canInstallModule(ItemStack stack, String moduleId) {
        if (isRetiredModuleId(moduleId) || hasModule(stack, moduleId)) return false;

        List<VisionMode> modes = getModes(stack);
        List<ModuleType> utils = getUtilityModules(stack);
        int maxTotal = getMaxModules();

        // Incompatibilities: Block Solar on Hydro, Solar/Battery on Bio, prevent incompatible sensors (NVG + Thermal)
        VisionMode newMode = VisionMode.byLocation(moduleId);
        ModuleType newUtil = ModuleType.byId(moduleId);

        if (newMode == VisionMode.THERMAL && modes.contains(VisionMode.NIGHT_VISION)) return false;
        if (newMode == VisionMode.NIGHT_VISION && modes.contains(VisionMode.THERMAL)) return false;

        if (newUtil == ModuleType.SOLAR && (modes.contains(VisionMode.HYDRO) || modes.contains(VisionMode.BIOMETRIC))) return false;
        if (newMode == VisionMode.HYDRO && utils.contains(ModuleType.SOLAR)) return false;
        if (newMode == VisionMode.BIOMETRIC && utils.contains(ModuleType.SOLAR)) return false;

        if (newUtil == ModuleType.BATTERY_EXPANSION && modes.contains(VisionMode.BIOMETRIC)) return false;
        if (newMode == VisionMode.BIOMETRIC && utils.contains(ModuleType.BATTERY_EXPANSION)) return false;

        // Specific check for Battery Expansion
        if (newUtil == ModuleType.BATTERY_EXPANSION) {
            if (utils.contains(ModuleType.BATTERY_EXPANSION)) return false;
            return true;
        }

        // Functional modules count (including custom programmed Lua modules)
        int customCount = 0;
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(ModConstants.TAG_MODULES)) {
            ListTag list = tag.getList(ModConstants.TAG_MODULES, Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) {
                String m = list.getString(i);
                if (isRetiredModuleId(m)) continue;
                if (VisionMode.byLocation(m) == null && ModuleType.byId(m) == null) {
                    customCount++;
                }
            }
        }
        int functionalCount = modes.size() + utils.size() + customCount;
        // Don't count Battery Expansion towards the limit if we are checking a functional module
        functionalCount -= utils.contains(ModuleType.BATTERY_EXPANSION) ? 1 : 0;

        return functionalCount < maxTotal;
    }

    public void installModule(ItemStack stack, String moduleId) {
        if (!canInstallModule(stack, moduleId)) return;

        CompoundTag nbt = stack.getOrCreateTag();
        ListTag modules = nbt.getList(ModConstants.TAG_MODULES, Tag.TAG_STRING);
        modules.add(StringTag.valueOf(moduleId));
        nbt.put(ModConstants.TAG_MODULES, modules);
    }

    public List<String> getModules(ItemStack stack) {
        List<String> list = new ArrayList<>();
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(ModConstants.TAG_MODULES)) {
            ListTag modules = tag.getList(ModConstants.TAG_MODULES, Tag.TAG_STRING);
            for (int i = 0; i < modules.size(); i++) {
                String m = modules.getString(i);
                if (!isRetiredModuleId(m)) {
                    list.add(m);
                }
            }
        }
        return list;
    }

    public int getMaxBattery(ItemStack stack) {
        return getBatteryCapacity(stack);
    }

    public boolean removeModule(ItemStack stack, String moduleId) {
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(ModConstants.TAG_MODULES)) {
            ListTag modules = tag.getList(ModConstants.TAG_MODULES, Tag.TAG_STRING);
            for (int i = 0; i < modules.size(); i++) {
                String modEntry = modules.getString(i);
                if (modEntry.equalsIgnoreCase(moduleId) ||
                    (modEntry.contains(":") && modEntry.split(":")[1].equalsIgnoreCase(moduleId)) ||
                    (moduleId.contains(":") && moduleId.split(":")[1].equalsIgnoreCase(modEntry))) {
                    modules.remove(i);
                    tag.remove("mod_name_" + moduleId);
                    tag.remove("mod_color_" + moduleId);

                    // 1. If removed module is a hardware VisionMode that matches active TAG_MODE or if getModules(goggles).isEmpty(), turn off goggles
                    VisionMode removedMode = resolveHardwareVisionMode(modEntry);

                    int currentModeId = tag.getInt(ModConstants.TAG_MODE);
                    if (getModules(stack).isEmpty() || (removedMode != null && removedMode.getId() == currentModeId)) {
                        tag.putBoolean(ModConstants.TAG_ACTIVE, false);
                        tag.putInt(ModConstants.TAG_MODE, -1);
                    }

                    // 2. Only reset flashlight tags if the removed item is actually the flashlight hardware module
                    String strippedEntry = modEntry.contains(":") ? modEntry.substring(modEntry.indexOf(':') + 1) : modEntry;
                    if (ModuleType.byId(modEntry) == ModuleType.FLASHLIGHT || "flashlight".equalsIgnoreCase(strippedEntry)) {
                        tag.putBoolean(ModConstants.TAG_FLASHLIGHT_ACTIVE, false);
                        tag.putBoolean(ModConstants.TAG_FLASHLIGHT_ON, false);
                        tag.putBoolean("is_on", false);
                    }

                    // 3. Clamp TAG_BATTERY so battery <= getMaxBattery(goggles)
                    if (tag.contains(ModConstants.TAG_BATTERY)) {
                        float currentBatt = tag.getFloat(ModConstants.TAG_BATTERY);
                        float maxBatt = (float) getMaxBattery(stack);
                        if (currentBatt > maxBatt) {
                            tag.putFloat(ModConstants.TAG_BATTERY, maxBatt);
                        }
                    }

                    return true;
                }
            }
        }
        return false;
    }

    public String getLastInstalledModule(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(ModConstants.TAG_MODULES)) {
            ListTag modules = tag.getList(ModConstants.TAG_MODULES, Tag.TAG_STRING);
            for (int i = modules.size() - 1; i >= 0; i--) {
                String mod = modules.getString(i);
                if (!isRetiredModuleId(mod)) {
                    return mod;
                }
            }
        }
        return null;
    }

    public static ItemStack createModuleItemFromId(String moduleId, @Nullable CompoundTag gogglesTag) {
        if (moduleId == null || moduleId.isEmpty() || isRetiredModuleId(moduleId)) return ItemStack.EMPTY;

        // 1. Vision Modes
        VisionMode mode = VisionMode.byLocation(moduleId);
        if (mode != null) {
            net.minecraft.world.item.Item item = switch (mode) {
                case NIGHT_VISION -> dev.itsrealperson.vision_goggles.registry.ModItems.NVG_MODULE.get();
                case THERMAL -> dev.itsrealperson.vision_goggles.registry.ModItems.THERMAL_MODULE.get();
                case HYDRO -> dev.itsrealperson.vision_goggles.registry.ModItems.HYDRO_MODULE.get();
                case BIOMETRIC -> dev.itsrealperson.vision_goggles.registry.ModItems.BIO_MODULE.get();
            };
            return new ItemStack(item);
        }

        // 2. Utility Modules
        ModuleType util = ModuleType.byId(moduleId);
        if (util != null) {
            net.minecraft.world.item.Item item = switch (util) {
                case BATTERY_EXPANSION -> dev.itsrealperson.vision_goggles.registry.ModItems.BATTERY_EXPANSION_MODULE.get();
                case ZOOM -> dev.itsrealperson.vision_goggles.registry.ModItems.ZOOM_MODULE.get();
                case SOLAR -> dev.itsrealperson.vision_goggles.registry.ModItems.SOLAR_MODULE.get();
                case SONAR -> dev.itsrealperson.vision_goggles.registry.ModItems.SONAR_MODULE.get();
                case FLASHLIGHT -> dev.itsrealperson.vision_goggles.registry.ModItems.FLASHLIGHT_MODULE.get();
            };
            return new ItemStack(item);
        }

        // 3. Programmable blank / generic
        if (ModConstants.ID_PROGRAMMABLE.equalsIgnoreCase(moduleId)) {
            return new ItemStack(dev.itsrealperson.vision_goggles.registry.ModItems.PROGRAMMABLE_MODULE.get());
        }

        // 3b. External addon module registered via VisionGogglesAPI
        net.minecraft.world.item.Item addonItem = dev.itsrealperson.vision_goggles.api.VisionGogglesAPI.getRegisteredAddonModuleItem(moduleId);
        if (addonItem != null) {
            return new ItemStack(addonItem);
        }

        // 4. Custom Lua script module
        ItemStack prog = new ItemStack(dev.itsrealperson.vision_goggles.registry.ModItems.PROGRAMMABLE_MODULE.get());
        String name = gogglesTag != null ? gogglesTag.getString("mod_name_" + moduleId) : null;
        String color = gogglesTag != null ? gogglesTag.getString("mod_color_" + moduleId) : null;
        return dev.itsrealperson.vision_goggles.item.ProgrammableModuleItem.createProgrammed(prog, moduleId, name, color);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltipComponents, TooltipFlag isAdvanced) {
        // Battery Info
        int max = getBatteryCapacity(stack);
        int current = max;
        if (stack.hasTag() && stack.getTag().contains(ModConstants.TAG_BATTERY)) {
            current = (int) stack.getTag().getFloat(ModConstants.TAG_BATTERY);
        }
        int percent = (int) (((float)current / (float)max) * 100);
        
        tooltipComponents.add(Component.translatable("tooltip.vision_goggles.battery_info", current, max)
                .append(Component.literal(" (" + percent + "%)"))
                .withStyle(ChatFormatting.GOLD));
        appendSquadChannelTooltip(stack, tooltipComponents);

        List<VisionMode> modes = getModes(stack);
        List<ModuleType> utils = getUtilityModules(stack);
        List<String> customModules = new ArrayList<>();
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(ModConstants.TAG_MODULES)) {
            ListTag list = tag.getList(ModConstants.TAG_MODULES, Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) {
                String m = list.getString(i);
                if (isRetiredModuleId(m)) continue;
                if (VisionMode.byLocation(m) == null && ModuleType.byId(m) == null) {
                    customModules.add(m);
                }
            }
        }

        if (!modes.isEmpty() || !utils.isEmpty() || !customModules.isEmpty()) {
            tooltipComponents.add(Component.translatable("tooltip.vision_goggles.installed_modules").withStyle(ChatFormatting.GRAY));
            for (VisionMode mode : modes) {
                String modeName = "nvg";
                if (mode == VisionMode.THERMAL) modeName = "thermal";
                else if (mode == VisionMode.HYDRO) modeName = "hydro";
                else if (mode == VisionMode.BIOMETRIC) modeName = "bio";
                tooltipComponents.add(Component.literal("- ").append(Component.translatable("item.vision_goggles." + modeName + "_module")).withStyle(ChatFormatting.AQUA));
            }
            for (ModuleType util : utils) {
                String utilName = util.getId().contains(":") ? util.getId().split(":")[1] : util.getId().toLowerCase();
                tooltipComponents.add(Component.literal("- ").append(Component.translatable("item.vision_goggles." + utilName + "_module")).withStyle(ChatFormatting.YELLOW));
            }
            for (String customId : customModules) {
                net.minecraft.world.item.Item addonItem = dev.itsrealperson.vision_goggles.api.VisionGogglesAPI.getRegisteredAddonModuleItem(customId);
                if (addonItem != null) {
                    tooltipComponents.add(Component.literal("- ").append(addonItem.getDescription()).withStyle(ChatFormatting.AQUA));
                    continue;
                }
                String name = tag != null && tag.contains("mod_name_" + customId) ? tag.getString("mod_name_" + customId) : customId;
                if (ModConstants.ID_PROGRAMMABLE.equals(customId)) {
                    name = Component.translatable("item.vision_goggles.programmable_module.blank").getString();
                }
                tooltipComponents.add(Component.literal("- " + name).withStyle(ChatFormatting.GREEN));
            }
        } else {
            tooltipComponents.add(Component.translatable("tooltip.vision_goggles.no_modules").withStyle(ChatFormatting.RED));
        }
    }

    public List<ModuleType> getUtilityModules(ItemStack stack) {
        List<ModuleType> utils = new ArrayList<>();
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(ModConstants.TAG_MODULES)) {
            ListTag modules = tag.getList(ModConstants.TAG_MODULES, Tag.TAG_STRING);
            for (int i = 0; i < modules.size(); i++) {
                String modStr = modules.getString(i);
                ModuleType type = ModuleType.byId(modStr);
                if (type != null) {
                    utils.add(type);
                }
            }
        }
        return utils;
    }
}