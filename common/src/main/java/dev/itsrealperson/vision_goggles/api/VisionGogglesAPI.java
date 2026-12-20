package dev.itsrealperson.vision_goggles.api;

import dev.itsrealperson.vision_goggles.item.ModularGogglesItem;
import dev.itsrealperson.vision_goggles.item.TacticalFlashlightItem;
import dev.itsrealperson.vision_goggles.item.VisionGogglesItem;
import dev.itsrealperson.vision_goggles.recipe.StationBlueprints;
import dev.itsrealperson.vision_goggles.scripting.LuaModuleManager;
import dev.itsrealperson.vision_goggles.util.FlashlightMode;
import dev.itsrealperson.vision_goggles.util.ModConstants;
import dev.itsrealperson.vision_goggles.util.ModuleType;
import dev.itsrealperson.vision_goggles.util.PlatformMethods;
import dev.itsrealperson.vision_goggles.util.TeamCompatibility;
import dev.itsrealperson.vision_goggles.util.VisionMode;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiPredicate;

/**
 * Common/server-safe public API for Vision Goggles addons.
 *
 * <p><b>Side:</b> Common (safe to reference and invoke on both physical client and dedicated server).
 * This class never imports {@code net.minecraft.client.*}; use {@link VisionGogglesClientAPI} for
 * client-only rendering, shader, lighting, and HUD hooks.</p>
 *
 * <p><b>Thread safety:</b> Registration methods ({@link #registerAddonModule(Item, String)},
 * {@link #registerExternalLuaScript(String, String)}, {@link #registerLuaGlobalTable(String, Map)},
 * {@link #registerStationBlueprint(StationBlueprints.Blueprint)}) are thread-safe and may be called
 * during mod initialization. Query and mutation methods operating on {@link Player} or
 * {@link ItemStack} instances must be called on the owning game thread (server thread or client
 * tick/render thread).</p>
 *
 * <p><b>Stability &amp; Deprecation Policy:</b> Public API stable since {@code 2.0.0}. Any future
 * removal or breaking signature change will first be marked with
 * {@code @Deprecated(since = "<version>", forRemoval = true)} and retained for at least one minor
 * release cycle before removal.</p>
 *
 * @since 2.0.0
 */
public final class VisionGogglesAPI {
    /** Canonical mod identifier for Vision Goggles ({@value}). */
    public static final String MOD_ID = "vision_goggles";

    private static final Map<String, String> EXTERNAL_LUA_SCRIPTS = new ConcurrentHashMap<>();
    private static final Map<Item, String> ADDON_MODULE_ITEMS = new ConcurrentHashMap<>();
    private static final Map<String, Item> ADDON_MODULE_BY_ID = new ConcurrentHashMap<>();
    private static final Map<String, AssemblyRankHandler> ASSEMBLY_RANK_HANDLERS = new ConcurrentHashMap<>();
    private static final List<BiPredicate<ServerPlayer, ServerPlayer>> ALLY_PREDICATES = new CopyOnWriteArrayList<>();

    private VisionGogglesAPI() {
    }

    /**
     * Returns {@code true} if the player currently has any Vision Goggles equipped in the head slot
     * or a compatible Curios/Accessories slot.
     *
     * @param player player to inspect; may be {@code null}
     * @return {@code true} if valid Vision Goggles are equipped
     * @since 2.0.0
     */
    public static boolean hasEquippedGoggles(Player player) {
        return !getEquippedGoggles(player).isEmpty();
    }

    /**
     * Returns the equipped Vision Goggles stack (Curios/Accessories or {@link EquipmentSlot#HEAD}),
     * or {@link ItemStack#EMPTY} if none are equipped.
     *
     * @param player player to inspect; may be {@code null}
     * @return equipped goggles stack, or {@link ItemStack#EMPTY}
     * @since 2.0.0
     */
    public static ItemStack getEquippedGoggles(Player player) {
        if (player == null) {
            return ItemStack.EMPTY;
        }
        try {
            ItemStack helmet = PlatformMethods.getEquippedHelmet(player);
            if (!helmet.isEmpty() && helmet.getItem() instanceof VisionGogglesItem) {
                return helmet;
            }
        } catch (Throwable ignored) {
        }
        ItemStack headSlot = player.getItemBySlot(EquipmentSlot.HEAD);
        if (!headSlot.isEmpty() && headSlot.getItem() instanceof VisionGogglesItem) {
            return headSlot;
        }
        return ItemStack.EMPTY;
    }

    /**
     * Returns {@code true} if the given goggles stack is valid and currently switched ON in NBT.
     *
     * @param stack item stack to check; may be {@code null} or empty
     * @return {@code true} if the stack is a {@link VisionGogglesItem} with its active flag set
     * @since 2.0.0
     */
    public static boolean isGogglesActive(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof VisionGogglesItem)) {
            return false;
        }
        CompoundTag tag = stack.getTag();
        return tag != null && tag.getBoolean(ModConstants.TAG_ACTIVE);
    }

    /**
     * Returns {@code true} if the player has Vision Goggles equipped, switched on, and with
     * remaining battery greater than {@code 0}.
     *
     * @param player player to inspect; may be {@code null}
     * @return {@code true} if vision optics are actively powered
     * @since 2.0.0
     */
    public static boolean isVisionActive(Player player) {
        ItemStack goggles = getEquippedGoggles(player);
        if (goggles.isEmpty()) return false;
        CompoundTag tag = goggles.getTag();
        return tag != null && tag.getBoolean(ModConstants.TAG_ACTIVE) && getBattery(goggles) > 0;
    }

    /**
     * Returns the active {@link VisionMode} for the player, or {@code null} if vision is off.
     *
     * @param player player to inspect; may be {@code null}
     * @return active {@link VisionMode}, or {@code null}
     * @since 2.0.0
     */
    public static VisionMode getActiveVisionMode(Player player) {
        if (!isVisionActive(player)) return null;
        return VisionGogglesItem.getActiveVisionMode(getEquippedGoggles(player));
    }

    /**
     * Returns {@code true} if the given goggles stack has the specified hardware, addon, or Lua
     * module installed.
     *
     * @param stack    goggles stack to inspect; may be {@code null}
     * @param moduleId module identifier (namespaced or short); may be {@code null}
     * @return {@code true} if the module is installed on {@code stack}
     * @since 2.0.0
     */
    public static boolean hasModuleInstalled(ItemStack stack, String moduleId) {
        if (stack == null || stack.isEmpty() || moduleId == null || moduleId.isEmpty()) {
            return false;
        }
        if (stack.getItem() instanceof VisionGogglesItem goggles) {
            return goggles.hasModule(stack, moduleId);
        }
        return false;
    }

    /**
     * Returns {@code true} if the player's equipped goggles contain the given module ID
     * (including built-in utility modules on {@link ModularGogglesItem}).
     *
     * @param player   player to inspect; may be {@code null}
     * @param moduleId module identifier; may be {@code null}
     * @return {@code true} if the module is present on the equipped goggles
     * @since 2.0.0
     */
    public static boolean hasModule(Player player, String moduleId) {
        if (player == null || moduleId == null || moduleId.isEmpty()) return false;
        ItemStack goggles = getEquippedGoggles(player);
        if (goggles.isEmpty()) {
            return false;
        }
        if (hasModuleInstalled(goggles, moduleId)) {
            return true;
        }
        if (goggles.getItem() instanceof ModularGogglesItem modular) {
            ModuleType type = ModuleType.byId(moduleId);
            return type != null && modular.getUtilityModules(goggles).contains(type);
        }
        return false;
    }

    /**
     * Returns {@code true} if the given {@link ModularGogglesItem} stack has the specified
     * {@link ModuleType} installed.
     *
     * @param stack goggles stack to inspect; may be {@code null}
     * @param type  built-in module type; may be {@code null}
     * @return {@code true} if {@code type} is installed
     * @since 2.0.0
     */
    public static boolean hasModule(ItemStack stack, ModuleType type) {
        if (stack == null || stack.isEmpty() || type == null) return false;
        if (!(stack.getItem() instanceof ModularGogglesItem modular)) return false;
        return modular.getUtilityModules(stack).contains(type) || modular.getModules(stack).contains(type.getId());
    }

    /**
     * Attempts to install a module into a {@link ModularGogglesItem} stack (or a registered addon
     * module into any {@link VisionGogglesItem}) if compatible and capacity permits.
     *
     * @param stack    target goggles stack (mutated in place on success)
     * @param moduleId module identifier to install
     * @return {@code true} if the module was newly installed, {@code false} otherwise
     * @since 2.0.0
     */
    public static boolean installModule(ItemStack stack, String moduleId) {
        if (stack == null || stack.isEmpty() || moduleId == null || moduleId.isEmpty()) {
            return false;
        }
        if (stack.getItem() instanceof ModularGogglesItem modular) {
            if (!modular.canInstallModule(stack, moduleId)) {
                return false;
            }
            modular.installModule(stack, moduleId);
            return modular.hasModule(stack, moduleId);
        }
        if (stack.getItem() instanceof VisionGogglesItem goggles && isRegisteredAddonModule(moduleId)) {
            if (!goggles.canInstallAddonModule(stack, moduleId)) {
                return false;
            }
            goggles.installAddonModule(stack, moduleId);
            return goggles.hasModule(stack, moduleId);
        }
        return false;
    }

    /**
     * Registers an external addon module item so it can be installed into and extracted from
     * Vision Goggles in the Modification Station and displayed by its localized item name.
     *
     * <p>Thread-safe; call during common mod setup.</p>
     *
     * @param item     addon module item instance
     * @param moduleId canonical module identifier (e.g. {@code "my_addon:lidar"})
     * @since 2.0.0
     */
    public static void registerAddonModule(Item item, String moduleId) {
        if (item == null || moduleId == null || moduleId.isBlank()) {
            return;
        }
        String cleanId = moduleId.trim();
        ADDON_MODULE_ITEMS.put(item, cleanId);
        ADDON_MODULE_BY_ID.put(cleanId, item);
        if (cleanId.contains(":")) {
            ADDON_MODULE_BY_ID.putIfAbsent(cleanId.substring(cleanId.indexOf(':') + 1), item);
        }
    }

    /**
     * Looks up the registered addon module ID for an {@link Item}.
     *
     * @param item item to look up; may be {@code null}
     * @return registered module ID, or {@code null} if not registered
     * @since 2.0.0
     */
    public static String getRegisteredAddonModuleId(Item item) {
        return item == null ? null : ADDON_MODULE_ITEMS.get(item);
    }

    /**
     * Looks up the registered addon {@link Item} for a module ID (accepting either full
     * {@code namespace:path} or short {@code path} form).
     *
     * @param moduleId module identifier; may be {@code null}
     * @return registered {@link Item}, or {@code null} if not registered
     * @since 2.0.0
     */
    public static Item getRegisteredAddonModuleItem(String moduleId) {
        if (moduleId == null || moduleId.isBlank()) {
            return null;
        }
        Item direct = ADDON_MODULE_BY_ID.get(moduleId);
        if (direct != null) {
            return direct;
        }
        if (moduleId.contains(":")) {
            return ADDON_MODULE_BY_ID.get(moduleId.substring(moduleId.indexOf(':') + 1));
        }
        return null;
    }

    /**
     * Returns {@code true} if {@code moduleId} has been registered via
     * {@link #registerAddonModule(Item, String)}.
     *
     * @param moduleId module identifier; may be {@code null}
     * @return {@code true} if registered
     * @since 2.0.0
     */
    public static boolean isRegisteredAddonModule(String moduleId) {
        return getRegisteredAddonModuleItem(moduleId) != null;
    }

    /**
     * Returns {@code true} if the player has an active Tactical Flashlight (held or torso-mounted)
     * or an active Modular Flashlight module with remaining battery.
     *
     * @param player player to inspect; may be {@code null}
     * @return {@code true} if any flashlight source is active
     * @since 2.0.0
     */
    public static boolean isFlashlightActive(Player player) {
        if (player == null) return false;
        if (!TacticalFlashlightItem.getHeldActiveFlashlight(player).isEmpty()) {
            return true;
        }
        ItemStack goggles = getEquippedGoggles(player);
        if (!goggles.isEmpty() && goggles.getItem() instanceof ModularGogglesItem modular) {
            if (modular.getUtilityModules(goggles).contains(ModuleType.FLASHLIGHT)) {
                CompoundTag tag = goggles.getTag();
                return tag != null && tag.getBoolean(ModConstants.TAG_FLASHLIGHT_ACTIVE) && getBattery(goggles) > 0;
            }
        }
        return false;
    }

    /**
     * Returns the player's active {@link FlashlightMode}, or {@code null} if no flashlight is active.
     *
     * @param player player to inspect; may be {@code null}
     * @return active {@link FlashlightMode}, or {@code null}
     * @since 2.0.0
     */
    public static FlashlightMode getActiveFlashlightMode(Player player) {
        if (player == null) return null;
        ItemStack tactical = TacticalFlashlightItem.getHeldActiveFlashlight(player);
        if (!tactical.isEmpty()) {
            return FlashlightMode.byId(TacticalFlashlightItem.getMode(tactical));
        }
        ItemStack goggles = getEquippedGoggles(player);
        if (!goggles.isEmpty() && goggles.getItem() instanceof ModularGogglesItem modular) {
            if (modular.getUtilityModules(goggles).contains(ModuleType.FLASHLIGHT)) {
                CompoundTag tag = goggles.getTag();
                if (tag != null && tag.getBoolean(ModConstants.TAG_FLASHLIGHT_ACTIVE) && getBattery(goggles) > 0) {
                    return FlashlightMode.byId(tag.getInt(ModConstants.TAG_FLASHLIGHT_MODE));
                }
            }
        }
        return null;
    }

    /**
     * Returns the current battery charge stored on a goggles or tactical flashlight stack.
     * Defaults to {@link #getMaxBattery(ItemStack)} if no battery NBT tag is present yet.
     *
     * @param stack item stack to inspect; may be {@code null}
     * @return non-negative current battery charge
     * @since 2.0.0
     */
    public static int getBattery(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0;
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(ModConstants.TAG_BATTERY)) {
            return Math.max(0, Math.round(tag.getFloat(ModConstants.TAG_BATTERY)));
        }
        return getMaxBattery(stack);
    }

    /**
     * Returns the maximum battery capacity for a goggles or tactical flashlight stack.
     *
     * @param stack item stack to inspect; may be {@code null}
     * @return maximum battery capacity, or {@code 0} for unsupported items
     * @since 2.0.0
     */
    public static int getMaxBattery(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0;
        if (stack.getItem() instanceof VisionGogglesItem goggles) {
            return goggles.getBatteryCapacity(stack);
        }
        if (stack.getItem() instanceof TacticalFlashlightItem) {
            return Math.round(TacticalFlashlightItem.MAX_BATTERY);
        }
        return 0;
    }

    /**
     * Returns the normalized battery ratio in {@code [0.0, 1.0]}.
     *
     * @param stack item stack to inspect; may be {@code null}
     * @return normalized battery charge in {@code [0.0f, 1.0f]}
     * @since 2.0.0
     */
    public static float getBatteryRatio(ItemStack stack) {
        int max = getMaxBattery(stack);
        if (max <= 0) return 0.0f;
        return Math.max(0.0f, Math.min(1.0f, (float) getBattery(stack) / (float) max));
    }

    /**
     * Drains {@code amount} battery units from a goggles or tactical flashlight stack.
     *
     * @param stack  item stack to mutate on the owning game thread
     * @param amount positive battery units to subtract
     * @return {@code true} if any charge was drained, {@code false} if already empty or invalid
     * @since 2.0.0
     */
    public static boolean drainBattery(ItemStack stack, int amount) {
        if (stack == null || stack.isEmpty() || amount <= 0) return false;
        int max = getMaxBattery(stack);
        if (max <= 0) return false;
        CompoundTag tag = stack.getOrCreateTag();
        float current = tag.contains(ModConstants.TAG_BATTERY) ? tag.getFloat(ModConstants.TAG_BATTERY) : (float) max;
        if (current <= 0.0f) return false;
        tag.putFloat(ModConstants.TAG_BATTERY, Math.max(0.0f, current - amount));
        return true;
    }

    /**
     * Registers a custom 3D assembly blueprint in the Modification Station.
     *
     * @param blueprint blueprint definition to register
     * @since 2.0.0
     */
    public static void registerStationBlueprint(StationBlueprints.Blueprint blueprint) {
        StationBlueprints.registerBlueprint(blueprint);
    }

    /**
     * Registers a server-side {@link AssemblyRankHandler} invoked when the specified blueprint
     * finishes assembly in the Modification Station. If a handler is already registered for
     * {@code blueprintId}, the latest registration wins.
     *
     * <p>Thread-safe; call during common mod initialization.</p>
     *
     * @param blueprintId exact blueprint identifier
     * @param handler     rank handler callback (ignored if {@code null})
     * @since 2.1.0
     */
    public static void registerAssemblyRankHandler(String blueprintId, AssemblyRankHandler handler) {
        if (blueprintId == null || blueprintId.isBlank() || handler == null) {
            return;
        }
        ASSEMBLY_RANK_HANDLERS.put(blueprintId.trim(), handler);
    }

    /**
     * Looks up the registered {@link AssemblyRankHandler} for {@code blueprintId}, or {@code null}
     * if none is registered.
     *
     * @param blueprintId exact blueprint identifier
     * @return registered handler, or {@code null}
     * @since 2.1.0
     */
    public static AssemblyRankHandler getAssemblyRankHandler(String blueprintId) {
        if (blueprintId == null || blueprintId.isBlank()) {
            return null;
        }
        return ASSEMBLY_RANK_HANDLERS.get(blueprintId.trim());
    }

    /**
     * Registers an external Lua script provided by a satellite mod so {@link LuaModuleManager}
     * writes it to the config scripts directory and loads it on startup and reload.
     *
     * <p>Thread-safe; call during common mod initialization.</p>
     *
     * @param fileName  script file name (the {@code .lua} extension is appended if omitted)
     * @param luaSource non-blank Lua source code
     * @since 2.0.0
     */
    public static void registerExternalLuaScript(String fileName, String luaSource) {
        if (fileName == null || fileName.isBlank() || luaSource == null || luaSource.isBlank()) {
            return;
        }
        String cleanName = fileName.trim();
        if (!cleanName.toLowerCase().endsWith(".lua")) {
            cleanName = cleanName + ".lua";
        }
        EXTERNAL_LUA_SCRIPTS.put(cleanName, luaSource);
        LuaModuleManager.syncExternalScriptIfInitialized(cleanName, luaSource);
    }

    /**
     * Returns an unmodifiable view of all external Lua scripts registered by addons.
     *
     * @return unmodifiable map of script file name to Lua source
     * @since 2.0.0
     */
    public static Map<String, String> getRegisteredExternalLuaScripts() {
        return Collections.unmodifiableMap(EXTERNAL_LUA_SCRIPTS);
    }

    /**
     * Registers a global Lua table using standard Java types ({@link Map},
     * {@link java.util.function.Supplier}, {@link java.util.function.Function}) without exposing
     * relocated {@code org.luaj.vm2.*} classes across mod boundaries.
     *
     * <p>Thread-safe; call during mod initialization before Lua scripts execute.</p>
     *
     * @param tableName global Lua variable name to bind
     * @param members   map of member names to Java values/callbacks
     * @since 2.0.0
     */
    public static void registerLuaGlobalTable(String tableName, Map<String, Object> members) {
        dev.itsrealperson.vision_core.api.VisionCoreAPI.registerLuaGlobalTable(tableName, members);
    }

    /**
     * Registers a custom server-side ally predicate consulted by tactical features such as 3D
     * Tactical Pings when players are on Squad Channel {@code 0} (Auto/Team).
     *
     * <p>Predicates are evaluated in registration order before built-in team compatibility
     * (FTB Teams, OPAC, vanilla {@code /team}). If any registered predicate returns {@code true},
     * the two players are treated as allies; if none returns {@code true}, evaluation falls through
     * to the built-in team checks. {@code null} predicates are ignored.</p>
     *
     * <p>Thread-safe; may be called during common mod initialization.</p>
     *
     * @param predicate predicate returning {@code true} when two players should be treated as allies
     * @since 2.0.0
     */
    public static void registerAllyPredicate(BiPredicate<ServerPlayer, ServerPlayer> predicate) {
        if (predicate != null) {
            ALLY_PREDICATES.add(predicate);
        }
    }

    /**
     * Returns an unmodifiable view of all registered custom ally predicates.
     *
     * @return unmodifiable list of ally predicates
     * @since 2.0.0
     */
    public static List<BiPredicate<ServerPlayer, ServerPlayer>> getAllyPredicates() {
        return Collections.unmodifiableList(ALLY_PREDICATES);
    }

    /**
     * Returns {@code true} if {@code a} and {@code b} are allies according to registered ally
     * predicates, FTB Teams, OPAC, or vanilla {@code /team} scoreboard teams.
     *
     * @param a first player; may be {@code null}
     * @param b second player; may be {@code null}
     * @return {@code true} if allies
     * @since 2.0.0
     */
    public static boolean areAllies(ServerPlayer a, ServerPlayer b) {
        return TeamCompatibility.areAllies(a, b);
    }
}
