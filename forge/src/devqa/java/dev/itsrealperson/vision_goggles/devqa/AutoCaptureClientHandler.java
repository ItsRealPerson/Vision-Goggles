package dev.itsrealperson.vision_goggles.devqa;

import com.mojang.brigadier.CommandDispatcher;
import dev.itsrealperson.vision_goggles.Vision_goggles;
import dev.itsrealperson.vision_goggles.block.ModificationStationBlock;
import dev.itsrealperson.vision_goggles.block.entity.ModificationStationBlockEntity;
import dev.itsrealperson.vision_goggles.client.TacticalPingManager;
import dev.itsrealperson.vision_goggles.client.VisionRenderer;
import dev.itsrealperson.vision_goggles.client.gui.ModificationStationScreen;
import dev.itsrealperson.vision_goggles.client.gui.TacticalManualScreen;
import dev.itsrealperson.vision_goggles.client.gui.TacticalRadialScreen;
import dev.itsrealperson.vision_goggles.item.ModularGogglesItem;
import dev.itsrealperson.vision_goggles.item.TacticalFlashlightItem;
import dev.itsrealperson.vision_goggles.item.VisionGogglesItem;
import dev.itsrealperson.vision_goggles.recipe.StationBlueprints;
import dev.itsrealperson.vision_goggles.registry.ModBlocks;
import dev.itsrealperson.vision_goggles.registry.ModItems;
import dev.itsrealperson.vision_goggles.util.ModConstants;
import dev.itsrealperson.vision_goggles.util.VisionMode;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.animal.TropicalFish;
import net.minecraft.world.entity.animal.Turtle;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.GlowItemFrame;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

@Mod.EventBusSubscriber(modid = Vision_goggles.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class AutoCaptureClientHandler {

    private static final String WORLD_NAME = "vg_autocapture_world";
    private static final long HARD_TIMEOUT_MS = 180_000L;
    private static final int WALL_START_X = 20;
    private static final int WALL_Z = 4;
    private static final int WALL_COLS = 7;
    private static final int TANK_CENTER_X = -16;
    private static final int TANK_CENTER_Z = 0;

    private static final Map<String, Integer> ITEM_ORDER_OVERRIDES = Map.ofEntries(
            // 0: Goggles
            Map.entry("night_vision_goggles", 10),
            Map.entry("thermal_goggles", 11),
            Map.entry("hydro_goggles", 12),
            Map.entry("biometric_goggles", 13),
            Map.entry("modular_goggles", 14),
            Map.entry("pro_modular_goggles", 15),
            // 1: Flashlight / Station / Manual
            Map.entry("tactical_flashlight", 100),
            Map.entry("modification_station", 101),
            Map.entry("tactical_manual", 102),
            // 2: Modules
            Map.entry("nvg_module", 200),
            Map.entry("thermal_module", 201),
            Map.entry("hydro_module", 202),
            Map.entry("bio_module", 203),
            Map.entry("flashlight_module", 204),
            Map.entry("zoom_module", 205),
            Map.entry("solar_module", 206),
            Map.entry("sonar_module", 207),
            Map.entry("battery_expansion_module", 208),
            Map.entry("programmable_module", 209),
            // 3: Components / Battery / Scripts
            Map.entry("nvg_battery", 300),
            Map.entry("installation_script", 301),
            Map.entry("electrical_parts", 302),
            Map.entry("optical_lens", 303),
            Map.entry("tactical_frame", 304),
            Map.entry("flashlight_body", 305),
            Map.entry("tactical_processor", 306),
            Map.entry("thermal_core", 307),
            Map.entry("lifesign_sensor", 308)
    );

    private enum State {
        IDLE,
        LAUNCHING_WORLD,
        WAIT_WORLD_LOAD,
        BUILD_SCENE,
        SHOT_01_SETUP, SHOT_01_SNAP,
        SHOT_02_SETUP, SHOT_02_SNAP,
        SHOT_03_SETUP, SHOT_03_SNAP,
        SHOT_04_SETUP, SHOT_04_SNAP,
        SHOT_05_SETUP, SHOT_05_SNAP,
        SHOT_06_SETUP, SHOT_06_SNAP,
        SHOT_07_SETUP, SHOT_07_SNAP,
        SHOT_08_SETUP, SHOT_08_SNAP,
        SHOT_09_SETUP, SHOT_09_START_MINIGAME, SHOT_09_SNAP,
        SHOT_10_SETUP, SHOT_10_PING, SHOT_10_SNAP,
        SHOT_11_SETUP, SHOT_11_SNAP,
        SHOT_12_SETUP, SHOT_12_WAIT_PULSE, SHOT_12_SNAP,
        SHOT_13_SETUP, SHOT_13_OPEN_WHEEL, SHOT_13_SNAP,
        SHOT_14_SETUP, SHOT_14_SNAP,
        CLEANUP_AND_STOP,
        DONE
    }

    private static State state = State.IDLE;
    private static long startTimeMs = -1L;
    private static int waitTicks = 0;
    private static int sonarWaitGuard = 0;
    private static int baseY = -60;
    private static int wallCols = WALL_COLS;
    private static int wallRows = 1;
    private static int wallItemCount = 0;
    private static boolean manualMode = false;

    private AutoCaptureClientHandler() {}

    public static boolean isAutoCaptureEnabled() {
        return Boolean.getBoolean("vision_goggles.autoCapture");
    }

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("vgqa")
                .then(Commands.literal("info").executes(ctx -> {
                    ctx.getSource().sendSystemMessage(Component.literal(
                            "[VG-QA] autoCapture=" + isAutoCaptureEnabled() + " state=" + state));
                    return 1;
                }))
                .then(Commands.literal("capture").executes(ctx -> {
                    manualMode = true;
                    startTimeMs = System.currentTimeMillis();
                    state = State.BUILD_SCENE;
                    waitTicks = 0;
                    ctx.getSource().sendSystemMessage(Component.literal("[VG-QA] Starting manual capture sequence..."));
                    return 1;
                })));
    }

    @SubscribeEvent
    public static void onScreenOpen(ScreenEvent.Opening event) {
        if (!isAutoCaptureEnabled() && !manualMode) return;
        if (startTimeMs < 0L) {
            startTimeMs = System.currentTimeMillis();
        }
        Minecraft mc = Minecraft.getInstance();
        mc.options.pauseOnLostFocus = false;
        if (state != State.DONE && event.getScreen() instanceof PauseScreen) {
            event.setCanceled(true);
            return;
        }
        if (isAutoCaptureEnabled() && state == State.IDLE && event.getScreen() instanceof TitleScreen titleScreen) {
            state = State.LAUNCHING_WORLD;
            Vision_goggles.LOGGER.info("[VG-AutoCapture] TitleScreen opened — launching superflat world '{}'", WORLD_NAME);
            mc.execute(() -> launchOrCreateWorld(mc, titleScreen));
        }
    }

    private static void launchOrCreateWorld(Minecraft mc, TitleScreen screen) {
        try {
            if (mc.getLevelSource().levelExists(WORLD_NAME)) {
                Vision_goggles.LOGGER.info("[VG-AutoCapture] Loading existing world '{}'", WORLD_NAME);
                mc.createWorldOpenFlows().loadLevel(screen, WORLD_NAME);
            } else {
                Vision_goggles.LOGGER.info("[VG-AutoCapture] Creating fresh superflat world '{}'", WORLD_NAME);
                GameRules rules = new GameRules();
                rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
                rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
                rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
                rules.getRule(GameRules.RULE_ANNOUNCE_ADVANCEMENTS).set(false, null);

                LevelSettings settings = new LevelSettings(
                        WORLD_NAME,
                        GameType.CREATIVE,
                        false,
                        Difficulty.PEACEFUL,
                        true,
                        rules,
                        WorldDataConfiguration.DEFAULT
                );
                WorldOptions options = new WorldOptions(12345L, false, false);
                mc.createWorldOpenFlows().createFreshLevel(
                        WORLD_NAME,
                        settings,
                        options,
                        registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                                .getHolderOrThrow(WorldPresets.FLAT)
                                .value()
                                .createWorldDimensions()
                );
            }
            state = State.WAIT_WORLD_LOAD;
            waitTicks = 40;
        } catch (Throwable t) {
            Vision_goggles.LOGGER.error("[VG-AutoCapture] Failed to launch world", t);
            state = State.DONE;
            mc.stop();
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (!isAutoCaptureEnabled() && !manualMode) return;
        if (state == State.DONE) return;

        Minecraft mc = Minecraft.getInstance();
        mc.options.pauseOnLostFocus = false;
        mc.options.tutorialStep = TutorialSteps.NONE;
        if (mc.screen instanceof PauseScreen) {
            mc.setScreen(null);
        }
        if (state == State.SHOT_04_SNAP || state == State.SHOT_05_SNAP
                || state == State.SHOT_07_SNAP || state == State.SHOT_08_SNAP
                || state == State.SHOT_09_START_MINIGAME || state == State.SHOT_09_SNAP
                || state == State.SHOT_10_PING || state == State.SHOT_10_SNAP
                || state == State.SHOT_11_SETUP || state == State.SHOT_11_SNAP
                || state == State.SHOT_12_SETUP || state == State.SHOT_12_WAIT_PULSE || state == State.SHOT_12_SNAP
                || state == State.SHOT_13_SETUP || state == State.SHOT_13_OPEN_WHEEL || state == State.SHOT_13_SNAP
                || state == State.SHOT_14_SETUP || state == State.SHOT_14_SNAP) {
            mc.getToasts().clear();
            mc.gui.getChat().clearMessages(true);
        }
        if (startTimeMs < 0L) {
            startTimeMs = System.currentTimeMillis();
        }

        // Hard 90-second safety timeout so client never hangs
        if (!manualMode && (System.currentTimeMillis() - startTimeMs) > HARD_TIMEOUT_MS) {
            Vision_goggles.LOGGER.error("[VG-AutoCapture] HARD TIMEOUT (90s) exceeded in state {} — forcing mc.stop()", state);
            restoreClientOptions(mc);
            state = State.DONE;
            mc.stop();
            return;
        }

        if (waitTicks > 0) {
            waitTicks--;
            return;
        }

        if (state == State.IDLE || state == State.LAUNCHING_WORLD) {
            return;
        }

        if (state == State.WAIT_WORLD_LOAD) {
            if (mc.level != null && mc.player != null && mc.getSingleplayerServer() != null
                    && (mc.screen == null || mc.screen instanceof PauseScreen)) {
                mc.setScreen(null);
                state = State.BUILD_SCENE;
                waitTicks = 20;
            }
            return;
        }

        MinecraftServer server = mc.getSingleplayerServer();
        if (mc.level == null || mc.player == null || server == null) {
            return;
        }

        switch (state) {
            case BUILD_SCENE -> {
                server.execute(() -> buildShowcaseScene(server));
                state = State.SHOT_01_SETUP;
                waitTicks = 25;
            }
            case SHOT_01_SETUP -> {
                mc.setScreen(null);
                mc.options.hideGui = true;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    level.setDayTime(6000L);
                    ServerPlayer sp = getSingleplayer(server);
                    if (sp != null) {
                        clearPlayerGear(sp);
                        teleportAndLook(sp, 0.5, baseY + 1.2, -4.8, 0.0f, 12.0f);
                    }
                });
                state = State.SHOT_01_SNAP;
                waitTicks = 25;
            }
            case SHOT_01_SNAP -> {
                mc.setScreen(null);
                grabScreenshot(mc, "01_overview_showcase.png");
                state = State.SHOT_02_SETUP;
                waitTicks = 10;
            }
            case SHOT_02_SETUP -> {
                mc.setScreen(null);
                mc.options.hideGui = true;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    level.setDayTime(6000L);
                    ServerPlayer sp = getSingleplayer(server);
                    if (sp != null) {
                        teleportAndLook(sp, 0.5, baseY + 0.5, -1.65, 0.0f, 24.0f);
                    }
                });
                state = State.SHOT_02_SNAP;
                waitTicks = 20;
            }
            case SHOT_02_SNAP -> {
                mc.setScreen(null);
                grabScreenshot(mc, "02_station_closeup.png");
                state = State.SHOT_03_SETUP;
                waitTicks = 10;
            }
            case SHOT_03_SETUP -> {
                mc.setScreen(null);
                mc.options.hideGui = true;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    level.setDayTime(18000L);
                    ServerPlayer sp = getSingleplayer(server);
                    if (sp != null) {
                        clearPlayerGear(sp);
                        ItemStack fl = new ItemStack(ModItems.TACTICAL_FLASHLIGHT.get());
                        TacticalFlashlightItem.setBattery(fl, TacticalFlashlightItem.MAX_BATTERY);
                        fl.getOrCreateTag().putBoolean(ModConstants.TAG_FLASHLIGHT_ACTIVE, true);
                        fl.getOrCreateTag().putInt(ModConstants.TAG_FLASHLIGHT_MODE, 0);
                        sp.setItemInHand(InteractionHand.MAIN_HAND, fl);
                        sp.inventoryMenu.broadcastChanges();
                        teleportAndLook(sp, 0.5, baseY + 0.6, -3.5, 0.0f, 8.0f);
                    }
                });
                state = State.SHOT_03_SNAP;
                waitTicks = 25;
            }
            case SHOT_03_SNAP -> {
                mc.setScreen(null);
                grabScreenshot(mc, "03_night_flashlight_shadows.png");
                state = State.SHOT_04_SETUP;
                waitTicks = 10;
            }
            case SHOT_04_SETUP -> {
                mc.setScreen(null);
                mc.options.hideGui = false;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    level.setDayTime(18000L);
                    ServerPlayer sp = getSingleplayer(server);
                    if (sp != null) {
                        clearPlayerGear(sp);
                        ItemStack nvg = createActiveGoggles(ModItems.NIGHT_VISION_GOGGLES.get());
                        sp.setItemSlot(EquipmentSlot.HEAD, nvg);
                        sp.inventoryMenu.broadcastChanges();
                        teleportAndLook(sp, 0.5, baseY + 0.8, -3.8, 0.0f, 10.0f);
                    }
                });
                state = State.SHOT_04_SNAP;
                waitTicks = 32;
            }
            case SHOT_04_SNAP -> {
                mc.setScreen(null);
                grabScreenshot(mc, "04_nvg_firstperson.png");
                state = State.SHOT_05_SETUP;
                waitTicks = 10;
            }
            case SHOT_05_SETUP -> {
                mc.setScreen(null);
                mc.options.hideGui = false;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    level.setDayTime(18000L);
                    ServerPlayer sp = getSingleplayer(server);
                    if (sp != null) {
                        clearPlayerGear(sp);
                        ItemStack thermal = createActiveGoggles(ModItems.THERMAL_GOGGLES.get());
                        sp.setItemSlot(EquipmentSlot.HEAD, thermal);
                        sp.inventoryMenu.broadcastChanges();
                        teleportAndLook(sp, 0.5, baseY + 0.8, -3.8, 0.0f, 10.0f);
                    }
                });
                state = State.SHOT_05_SNAP;
                waitTicks = 32;
            }
            case SHOT_05_SNAP -> {
                mc.setScreen(null);
                grabScreenshot(mc, "05_thermal_firstperson.png");
                state = State.SHOT_06_SETUP;
                waitTicks = 10;
            }
            case SHOT_06_SETUP -> {
                mc.setScreen(null);
                mc.options.hideGui = true;
                mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    level.setDayTime(6000L);
                    ServerPlayer sp = getSingleplayer(server);
                    if (sp != null) {
                        clearPlayerGear(sp);
                        ItemStack pro = createLoadedProGoggles(true);
                        sp.setItemSlot(EquipmentSlot.HEAD, pro);
                        sp.inventoryMenu.broadcastChanges();
                        teleportAndLook(sp, 0.5, baseY + 0.2, -3.0, 25.0f, 4.0f);
                    }
                });
                state = State.SHOT_06_SNAP;
                waitTicks = 28;
            }
            case SHOT_06_SNAP -> {
                mc.setScreen(null);
                grabScreenshot(mc, "06_thirdperson_pro_goggles.png");
                state = State.SHOT_07_SETUP;
                waitTicks = 10;
            }
            case SHOT_07_SETUP -> {
                mc.options.hideGui = false;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                server.execute(() -> {
                    ServerPlayer sp = getSingleplayer(server);
                    if (sp != null) {
                        clearPlayerGear(sp);
                    }
                });
                mc.setScreen(new TacticalManualScreen());
                state = State.SHOT_07_SNAP;
                waitTicks = 15;
            }
            case SHOT_07_SNAP -> {
                grabScreenshot(mc, "07_tactical_manual_ui.png");
                state = State.SHOT_08_SETUP;
                waitTicks = 10;
            }
            case SHOT_08_SETUP -> {
                mc.setScreen(null);
                mc.options.hideGui = true;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                double fovDeg = mc.options.fov().get();
                double aspect = mc.getWindow().getWidth() / (double) Math.max(1, mc.getWindow().getHeight());
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    level.setDayTime(6000L);
                    ServerPlayer sp = getSingleplayer(server);
                    if (sp != null) {
                        clearPlayerGear(sp);
                        sp.getAbilities().mayfly = true;
                        sp.getAbilities().flying = true;
                        sp.onUpdateAbilities();

                        double totalWidth = wallCols + 2.0;
                        double totalHeight = wallRows + 2.0;
                        double tanHalfV = Math.tan(Math.toRadians(fovDeg / 2.0));
                        double tanHalfH = tanHalfV * aspect;
                        double margin = 1.12;
                        double distV = (totalHeight * 0.5) * margin / tanHalfV;
                        double distH = (totalWidth * 0.5) * margin / tanHalfH;
                        double dist = Math.max(distV, distH);

                        double centerX = WALL_START_X + wallCols * 0.5;
                        double centerY = baseY + (wallRows + 2) * 0.5;
                        double camZ = WALL_Z - dist;
                        teleportAndLook(sp, centerX, centerY - 1.62, camZ, 0.0f, 0.0f);
                    }
                });
                state = State.SHOT_08_SNAP;
                waitTicks = 25;
            }
            case SHOT_08_SNAP -> {
                mc.setScreen(null);
                grabScreenshot(mc, "08_all_items_wall.png");
                state = State.SHOT_09_SETUP;
                waitTicks = 10;
            }
            case SHOT_09_SETUP -> {
                mc.setScreen(null);
                mc.options.hideGui = false;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    level.setDayTime(6000L);
                    ServerPlayer sp = getSingleplayer(server);
                    if (sp != null) {
                        clearPlayerGear(sp);
                        teleportAndLook(sp, 0.5, baseY + 0.5, -1.65, 0.0f, 24.0f);
                        BlockPos stationPos = new BlockPos(0, baseY, 0);
                        if (level.getBlockEntity(stationPos) instanceof ModificationStationBlockEntity station) {
                            StationBlueprints.Blueprint bp = StationBlueprints.byId("night_vision_goggles");
                            if (bp != null && !StationBlueprints.areAllStaged(station.getStagedItems(), bp)) {
                                station.selectBlueprint(sp, bp.id());
                                for (int i = 0; i < bp.ingredients().size(); i++) {
                                    station.addIngredient(sp, i);
                                }
                            }
                            dev.architectury.registry.menu.MenuRegistry.openExtendedMenu(sp, station);
                        }
                    }
                });
                state = State.SHOT_09_START_MINIGAME;
                waitTicks = 18;
            }
            case SHOT_09_START_MINIGAME -> {
                mc.getToasts().clear();
                mc.gui.getChat().clearMessages(true);
                if (mc.screen instanceof ModificationStationScreen stationScreen) {
                    try {
                        java.lang.reflect.Method m = ModificationStationScreen.class.getDeclaredMethod("onAssembleButtonPressed");
                        m.setAccessible(true);
                        m.invoke(stationScreen);
                    } catch (Throwable t) {
                        Vision_goggles.LOGGER.error("[VG-AutoCapture] Failed to trigger assembly minigame", t);
                    }
                } else {
                    Vision_goggles.LOGGER.warn("[VG-AutoCapture] Expected ModificationStationScreen, got {}", mc.screen);
                }
                state = State.SHOT_09_SNAP;
                waitTicks = 16;
            }
            case SHOT_09_SNAP -> {
                mc.getToasts().clear();
                mc.gui.getChat().clearMessages(true);
                grabScreenshot(mc, "09_station_minigame_ui.png");
                if (mc.player != null) {
                    mc.player.closeContainer();
                }
                mc.setScreen(null);
                state = State.SHOT_10_SETUP;
                waitTicks = 12;
            }
            case SHOT_10_SETUP -> {
                mc.setScreen(null);
                mc.options.hideGui = false;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                TacticalPingManager.clear();
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    level.setDayTime(18000L);
                    ServerPlayer sp = getSingleplayer(server);
                    if (sp != null) {
                        sp.closeContainer();
                        clearPlayerGear(sp);
                        ItemStack bio = createActiveGoggles(ModItems.BIOMETRIC_GOGGLES.get());
                        sp.setItemSlot(EquipmentSlot.HEAD, bio);
                        sp.inventoryMenu.broadcastChanges();
                        sp.inventoryMenu.sendAllDataToRemote();
                        teleportAndLook(sp, 0.5, baseY + 0.8, -3.8, -14.0f, 10.0f);
                    }
                });
                state = State.SHOT_10_PING;
                waitTicks = 28;
            }
            case SHOT_10_PING -> {
                mc.setScreen(null);
                mc.getToasts().clear();
                mc.gui.getChat().clearMessages(true);
                var searchBox = new net.minecraft.world.phys.AABB(-6, baseY - 2, -4, 6, baseY + 6, 6);
                List<Villager> villagers = mc.level.getEntitiesOfClass(Villager.class, searchBox);
                if (!villagers.isEmpty()) {
                    Villager v = villagers.get(0);
                    TacticalPingManager.onPingReceived(
                            mc.player.getUUID(),
                            mc.player.getName().getString(),
                            v.getX(),
                            v.getY() + v.getBbHeight() * 0.65,
                            v.getZ(),
                            v.getId(),
                            v.getDisplayName().getString()
                    );
                } else {
                    TacticalPingManager.onPingReceived(
                            mc.player.getUUID(),
                            mc.player.getName().getString(),
                            3.2, baseY + 1.3, 0.5,
                            -1, "Villager"
                    );
                }
                state = State.SHOT_10_SNAP;
                waitTicks = 18;
            }
            case SHOT_10_SNAP -> {
                mc.setScreen(null);
                mc.getToasts().clear();
                mc.gui.getChat().clearMessages(true);
                grabScreenshot(mc, "10_tactical_ping_and_hud.png");
                TacticalPingManager.clear();
                state = State.SHOT_11_SETUP;
                waitTicks = 10;
            }
            case SHOT_11_SETUP -> {
                mc.setScreen(null);
                mc.options.hideGui = false;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                setOpticalZoom(false, 1.0f);
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    level.setDayTime(6000L);
                    ServerPlayer sp = getSingleplayer(server);
                    if (sp != null) {
                        clearPlayerGear(sp);
                        ItemStack hydro = createActiveGoggles(ModItems.HYDRO_GOGGLES.get());
                        sp.setItemSlot(EquipmentSlot.HEAD, hydro);
                        sp.inventoryMenu.broadcastChanges();
                        sp.inventoryMenu.sendAllDataToRemote();
                        sp.getAbilities().mayfly = true;
                        sp.getAbilities().flying = true;
                        sp.onUpdateAbilities();
                        teleportAndLook(sp, TANK_CENTER_X + 0.5, baseY + 0.6, TANK_CENTER_Z - 2.3, 0.0f, 6.0f);
                    }
                });
                state = State.SHOT_11_SNAP;
                waitTicks = 34;
            }
            case SHOT_11_SNAP -> {
                mc.setScreen(null);
                mc.getToasts().clear();
                mc.gui.getChat().clearMessages(true);
                grabScreenshot(mc, "11_hydro_underwater.png");
                state = State.SHOT_12_SETUP;
                waitTicks = 10;
            }
            case SHOT_12_SETUP -> {
                mc.setScreen(null);
                mc.options.hideGui = false;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                sonarWaitGuard = 0;
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    level.setDayTime(18000L);
                    // Spawn two targets directly behind the z=4 stone wall inside the 3.5x zoomed FOV
                    Villager sonarVillager = EntityType.VILLAGER.create(level);
                    if (sonarVillager != null) {
                        sonarVillager.moveTo(-0.5, baseY, 1.8, 0.0f, 0.0f);
                        sonarVillager.setNoAi(true);
                        sonarVillager.setInvulnerable(true);
                        level.addFreshEntity(sonarVillager);
                    }
                    Pig sonarPig = EntityType.PIG.create(level);
                    if (sonarPig != null) {
                        sonarPig.moveTo(1.5, baseY, 1.8, 0.0f, 0.0f);
                        sonarPig.setNoAi(true);
                        sonarPig.setInvulnerable(true);
                        level.addFreshEntity(sonarPig);
                    }
                    ServerPlayer sp = getSingleplayer(server);
                    if (sp != null) {
                        clearPlayerGear(sp);
                        ItemStack proZoomSonar = createProGogglesWithModules(
                                true,
                                VisionMode.NIGHT_VISION.getId(),
                                ModConstants.ID_NIGHT_VISION,
                                ModConstants.ID_ZOOM,
                                ModConstants.ID_SONAR
                        );
                        proZoomSonar.getOrCreateTag().putInt(ModConstants.TAG_SONAR_MODE, 0);
                        sp.setItemSlot(EquipmentSlot.HEAD, proZoomSonar);
                        sp.inventoryMenu.broadcastChanges();
                        sp.inventoryMenu.sendAllDataToRemote();
                        sp.getAbilities().mayfly = true;
                        sp.getAbilities().flying = true;
                        sp.onUpdateAbilities();
                        // Stand on the +Z side of the z=4 stone brick wall looking -Z through it
                        teleportAndLook(sp, 0.5, baseY + 0.3, 9.5, 180.0f, 3.0f);
                    }
                });
                state = State.SHOT_12_WAIT_PULSE;
                waitTicks = 30;
            }
            case SHOT_12_WAIT_PULSE -> {
                mc.setScreen(null);
                setOpticalZoom(true, 3.5f);
                sonarWaitGuard++;
                long sonarPhase = mc.level.getGameTime() % 200L;
                // Wait for SonarRadarModule's active pulse window (phase 8..22 -> bright [ECHO Xm] + expanding ring)
                if ((sonarPhase >= 8L && sonarPhase <= 22L && VisionRenderer.getCurrentZoomFactor() >= 3.2f)
                        || sonarWaitGuard > 220) {
                    setSonarPulseTimer(16);
                    state = State.SHOT_12_SNAP;
                    waitTicks = 1;
                }
            }
            case SHOT_12_SNAP -> {
                mc.setScreen(null);
                mc.getToasts().clear();
                mc.gui.getChat().clearMessages(true);
                grabScreenshot(mc, "12_optical_zoom_and_sonar.png");
                setOpticalZoom(false, 1.0f);
                state = State.SHOT_13_SETUP;
                waitTicks = 10;
            }
            case SHOT_13_SETUP -> {
                mc.setScreen(null);
                mc.options.hideGui = false;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                setOpticalZoom(false, 1.0f);
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    level.setDayTime(6000L);
                    ServerPlayer sp = getSingleplayer(server);
                    if (sp != null) {
                        clearPlayerGear(sp);
                        ItemStack fullWheelPro = createProGogglesWithModules(
                                false,
                                VisionMode.NIGHT_VISION.getId(),
                                ModConstants.ID_NIGHT_VISION,
                                ModConstants.ID_THERMAL,
                                ModConstants.ID_HYDRO,
                                ModConstants.ID_BIOMETRIC,
                                ModConstants.ID_ZOOM,
                                ModConstants.ID_SONAR,
                                ModConstants.ID_FLASHLIGHT
                        );
                        sp.setItemSlot(EquipmentSlot.HEAD, fullWheelPro);
                        sp.inventoryMenu.broadcastChanges();
                        sp.inventoryMenu.sendAllDataToRemote();
                        sp.getAbilities().mayfly = true;
                        sp.getAbilities().flying = true;
                        sp.onUpdateAbilities();
                        teleportAndLook(sp, 0.5, baseY + 0.8, -3.8, 0.0f, 10.0f);
                    }
                });
                state = State.SHOT_13_OPEN_WHEEL;
                waitTicks = 20;
            }
            case SHOT_13_OPEN_WHEEL -> {
                mc.getToasts().clear();
                mc.gui.getChat().clearMessages(true);
                mc.setScreen(new TacticalRadialScreen() {
                    @Override
                    public void tick() {
                        // Keep radial wheel open during automated screenshot capture without holding key
                    }

                    @Override
                    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
                        super.render(guiGraphics, this.width / 2, this.height / 2 - 48, partialTick);
                    }
                });
                state = State.SHOT_13_SNAP;
                waitTicks = 10;
            }
            case SHOT_13_SNAP -> {
                mc.getToasts().clear();
                mc.gui.getChat().clearMessages(true);
                grabScreenshot(mc, "13_radial_wheel.png");
                mc.setScreen(null);
                state = State.SHOT_14_SETUP;
                waitTicks = 10;
            }
            case SHOT_14_SETUP -> {
                mc.setScreen(null);
                mc.options.hideGui = false;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                setOpticalZoom(false, 1.0f);
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    level.setDayTime(18000L);
                    ServerPlayer sp = getSingleplayer(server);
                    if (sp != null) {
                        clearPlayerGear(sp);
                        ItemStack luaRadarPro = createProGogglesWithModules(
                                true,
                                VisionMode.NIGHT_VISION.getId(),
                                ModConstants.ID_NIGHT_VISION,
                                ModConstants.ID_SONAR,
                                "vision_goggles:radar_amenazas"
                        );
                        luaRadarPro.getOrCreateTag().putInt(ModConstants.TAG_SONAR_MODE, 0);
                        sp.setItemSlot(EquipmentSlot.HEAD, luaRadarPro);
                        sp.inventoryMenu.broadcastChanges();
                        sp.inventoryMenu.sendAllDataToRemote();
                        sp.getAbilities().mayfly = true;
                        sp.getAbilities().flying = true;
                        sp.onUpdateAbilities();
                        teleportAndLook(sp, 0.5, baseY + 0.8, -3.8, 0.0f, 10.0f);
                    }
                });
                state = State.SHOT_14_SNAP;
                waitTicks = 38;
            }
            case SHOT_14_SNAP -> {
                mc.setScreen(null);
                mc.getToasts().clear();
                mc.gui.getChat().clearMessages(true);
                grabScreenshot(mc, "14_lua_hud_radar.png");
                state = State.CLEANUP_AND_STOP;
                waitTicks = 8;
            }
            case CLEANUP_AND_STOP -> {
                restoreClientOptions(mc);
                state = State.DONE;
                Vision_goggles.LOGGER.info("[VG-AutoCapture] All 14 screenshots captured successfully ({} items in {}x{} wall).",
                        wallItemCount, wallCols, wallRows);
                if (!manualMode) {
                    mc.stop();
                } else {
                    manualMode = false;
                }
            }
            default -> {}
        }
    }

    private static void restoreClientOptions(Minecraft mc) {
        TacticalPingManager.clear();
        setOpticalZoom(false, 1.0f);
        mc.setScreen(null);
        mc.options.hideGui = false;
        mc.options.setCameraType(CameraType.FIRST_PERSON);
    }

    private static void setOpticalZoom(boolean locked, float zoomFactor) {
        try {
            var fLocked = VisionRenderer.class.getDeclaredField("zoomLocked");
            fLocked.setAccessible(true);
            fLocked.setBoolean(null, locked);

            var fActive = VisionRenderer.class.getDeclaredField("zoomActive");
            fActive.setAccessible(true);
            fActive.setBoolean(null, locked);

            var fTarget = VisionRenderer.class.getDeclaredField("targetZoomFactor");
            fTarget.setAccessible(true);
            fTarget.setFloat(null, zoomFactor);

            var fCurrent = VisionRenderer.class.getDeclaredField("currentZoomFactor");
            fCurrent.setAccessible(true);
            fCurrent.setFloat(null, zoomFactor);

            var fZoom = VisionRenderer.class.getDeclaredField("currentZoom");
            fZoom.setAccessible(true);
            fZoom.setFloat(null, 1.0f / Math.max(1.0f, zoomFactor));
        } catch (Throwable t) {
            Vision_goggles.LOGGER.error("[VG-AutoCapture] Failed to set optical zoom state", t);
        }
    }

    private static void setSonarPulseTimer(int ticks) {
        try {
            var fTimer = VisionRenderer.class.getDeclaredField("sonarPulseTimer");
            fTimer.setAccessible(true);
            fTimer.setInt(null, ticks);
        } catch (Throwable t) {
            Vision_goggles.LOGGER.error("[VG-AutoCapture] Failed to set sonarPulseTimer", t);
        }
    }

    private static ItemStack createProGogglesWithModules(boolean active, int modeId, String... moduleIds) {
        ModularGogglesItem proItem = (ModularGogglesItem) ModItems.PRO_MODULAR_GOGGLES.get();
        ItemStack pro = new ItemStack(proItem);
        CompoundTag nbt = pro.getOrCreateTag();
        ListTag modules = new ListTag();
        for (String id : moduleIds) {
            modules.add(StringTag.valueOf(id));
        }
        nbt.put(ModConstants.TAG_MODULES, modules);
        nbt.putFloat(ModConstants.TAG_BATTERY, (float) proItem.getBatteryCapacity(pro));
        nbt.putBoolean(ModConstants.TAG_ACTIVE, active);
        nbt.putInt(ModConstants.TAG_MODE, modeId);
        return pro;
    }

    private static void grabScreenshot(Minecraft mc, String filename) {
        File canonicalGameDir;
        try {
            canonicalGameDir = mc.gameDirectory.getCanonicalFile();
        } catch (java.io.IOException e) {
            canonicalGameDir = mc.gameDirectory.getAbsoluteFile();
        }
        File runBase = "autocapture".equalsIgnoreCase(canonicalGameDir.getName())
                ? canonicalGameDir.getParentFile()
                : canonicalGameDir;
        File dir = new File(runBase, "screenshots/autocapture");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        File outFile = new File(dir, filename);
        Vision_goggles.LOGGER.info("[VG-AutoCapture] Grabbing {}", outFile.getAbsolutePath());
        try (com.mojang.blaze3d.platform.NativeImage img = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            img.writeToFile(outFile);
            Vision_goggles.LOGGER.info("[VG-AutoCapture] Saved {} ({}x{})", filename, img.getWidth(), img.getHeight());
        } catch (java.io.IOException e) {
            Vision_goggles.LOGGER.error("[VG-AutoCapture] Failed to save {}", filename, e);
        }
    }

    private static ServerPlayer getSingleplayer(MinecraftServer server) {
        var players = server.getPlayerList().getPlayers();
        return players.isEmpty() ? null : players.get(0);
    }

    private static void clearPlayerGear(ServerPlayer sp) {
        sp.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        sp.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        sp.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
    }

    private static void teleportAndLook(ServerPlayer sp, double x, double y, double z, float yaw, float pitch) {
        sp.setDeltaMovement(0, 0, 0);
        sp.teleportTo(sp.serverLevel(), x, y, z, yaw, pitch);
        sp.setYHeadRot(yaw);
    }

    private static ItemStack createActiveGoggles(net.minecraft.world.item.Item item) {
        ItemStack stack = new ItemStack(item);
        if (item instanceof VisionGogglesItem vg) {
            stack.getOrCreateTag().putFloat(ModConstants.TAG_BATTERY, (float) vg.getBatteryCapacity(stack));
        }
        stack.getOrCreateTag().putBoolean(ModConstants.TAG_ACTIVE, true);
        return stack;
    }

    private static ItemStack createLoadedProGoggles(boolean active) {
        ModularGogglesItem proItem = (ModularGogglesItem) ModItems.PRO_MODULAR_GOGGLES.get();
        ItemStack pro = new ItemStack(proItem);
        proItem.installModule(pro, ModConstants.ID_SOLAR);
        proItem.installModule(pro, ModConstants.ID_FLASHLIGHT);
        proItem.installModule(pro, ModConstants.ID_ZOOM);
        proItem.installModule(pro, ModConstants.ID_PROGRAMMABLE);
        proItem.installModule(pro, ModConstants.ID_BATTERY_EXPANSION);
        pro.getOrCreateTag().putFloat(ModConstants.TAG_BATTERY, (float) proItem.getBatteryCapacity(pro));
        pro.getOrCreateTag().putBoolean(ModConstants.TAG_ACTIVE, active);
        return pro;
    }

    private static void buildShowcaseScene(MinecraftServer server) {
        ServerLevel level = server.overworld();
        level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
        level.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
        level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        level.getGameRules().getRule(GameRules.RULE_ANNOUNCE_ADVANCEMENTS).set(false, server);
        level.setDayTime(6000L);
        level.setWeatherParameters(100000, 0, false, false);

        baseY = level.getHeight(Heightmap.Types.WORLD_SURFACE, 0, 0);

        // Clear showcase volume & build polished deepslate / stone bricks platform
        for (int x = -7; x <= 7; x++) {
            for (int z = -7; z <= 7; z++) {
                boolean border = Math.abs(x) == 7 || Math.abs(z) == 7;
                level.setBlock(new BlockPos(x, baseY - 1, z),
                        (border ? Blocks.DEEPSLATE_BRICKS : Blocks.POLISHED_DEEPSLATE).defaultBlockState(), 3);
                for (int y = 0; y <= 6; y++) {
                    level.setBlock(new BlockPos(x, baseY + y, z), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }

        // Stone brick backdrop wall at z = 4 with architectural relief (pillars + ledges for dramatic flashlight shadows)
        for (int x = -5; x <= 5; x++) {
            for (int y = 0; y <= 4; y++) {
                level.setBlock(new BlockPos(x, baseY + y, 4),
                        (y == 0 || y == 4 ? Blocks.DEEPSLATE_BRICKS : Blocks.STONE_BRICKS).defaultBlockState(), 3);
            }
        }
        // Forward pillars & tactical crates/cover in front of wall to cast crisp real-time flashlight shadows
        for (int px : new int[]{-4, -1, 2, 5}) {
            for (int y = 0; y <= 4; y++) {
                level.setBlock(new BlockPos(px, baseY + y, 3), Blocks.POLISHED_DEEPSLATE.defaultBlockState(), 3);
            }
        }
        // Low tactical cover blocks at flanks (casts crisp shadows without blocking mobs/stands)
        level.setBlock(new BlockPos(-4, baseY, 1), Blocks.SMOOTH_STONE.defaultBlockState(), 3);
        level.setBlock(new BlockPos(-4, baseY + 1, 1), Blocks.IRON_BLOCK.defaultBlockState(), 3);
        level.setBlock(new BlockPos(4, baseY, 1), Blocks.SMOOTH_STONE.defaultBlockState(), 3);
        level.setBlock(new BlockPos(4, baseY + 1, 1), Blocks.BARREL.defaultBlockState(), 3);
        // Pedestals under the 3 Armor Stands
        level.setBlock(new BlockPos(-2, baseY - 1, 2), Blocks.CHISELED_DEEPSLATE.defaultBlockState(), 3);
        level.setBlock(new BlockPos(0, baseY - 1, 2), Blocks.CHISELED_DEEPSLATE.defaultBlockState(), 3);
        level.setBlock(new BlockPos(2, baseY - 1, 2), Blocks.CHISELED_DEEPSLATE.defaultBlockState(), 3);

        // Remove any previous showcase entities in area
        var box = new net.minecraft.world.phys.AABB(-8, baseY - 2, -8, 8, baseY + 8, 8);
        for (var e : level.getEntities(null, box)) {
            if (!(e instanceof ServerPlayer)) {
                e.discard();
            }
        }

        // Place Modification Station at (0, baseY, 0) facing NORTH with staged blueprint items
        BlockPos stationPos = new BlockPos(0, baseY, 0);
        level.setBlock(stationPos, ModBlocks.MODIFICATION_STATION.get().defaultBlockState()
                .setValue(ModificationStationBlock.FACING, Direction.NORTH), 3);
        if (level.getBlockEntity(stationPos) instanceof ModificationStationBlockEntity station) {
            ServerPlayer sp = getSingleplayer(server);
            if (sp != null) {
                StationBlueprints.Blueprint bp = StationBlueprints.byId("night_vision_goggles");
                if (bp != null) {
                    station.selectBlueprint(sp, bp.id());
                    for (int i = 0; i < bp.ingredients().size(); i++) {
                        station.addIngredient(sp, i);
                    }
                }
            }
        }

        // 3 Armor Stands with NVG, Thermal, and Pro Modular Goggles
        spawnShowcaseStand(level, -2.0, baseY, 2.5, new ItemStack(ModItems.NIGHT_VISION_GOGGLES.get()));
        spawnShowcaseStand(level, 0.5, baseY, 2.5, new ItemStack(ModItems.THERMAL_GOGGLES.get()));
        spawnShowcaseStand(level, 3.0, baseY, 2.5, createLoadedProGoggles(false));

        // Stationary Villager & Pig for Thermal FLIR targets
        Villager villager = EntityType.VILLAGER.create(level);
        if (villager != null) {
            villager.moveTo(3.2, baseY, 0.5, 180.0f, 0.0f);
            villager.setNoAi(true);
            villager.setInvulnerable(true);
            level.addFreshEntity(villager);
        }
        Pig pig = EntityType.PIG.create(level);
        if (pig != null) {
            pig.moveTo(-2.5, baseY, 0.5, 180.0f, 0.0f);
            pig.setNoAi(true);
            pig.setInvulnerable(true);
            level.addFreshEntity(pig);
        }

        // Clean stone floor behind z=4 wall for Shot 12 (sonar + optical zoom through stone wall)
        for (int x = -5; x <= 5; x++) {
            for (int z = 5; z <= 11; z++) {
                level.setBlock(new BlockPos(x, baseY - 1, z), Blocks.POLISHED_DEEPSLATE.defaultBlockState(), 3);
                for (int y = 0; y <= 5; y++) {
                    level.setBlock(new BlockPos(x, baseY + y, z), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }

        buildItemWall(level);
        buildUnderwaterTank(level);
    }

    private static void buildUnderwaterTank(ServerLevel level) {
        int minX = TANK_CENTER_X - 3;
        int maxX = TANK_CENTER_X + 3;
        int minZ = TANK_CENTER_Z - 3;
        int maxZ = TANK_CENTER_Z + 3;
        int minY = baseY;
        int maxY = baseY + 4;

        // Clear tank volume & discard any previous aquatic entities
        var tankBox = new net.minecraft.world.phys.AABB(
                minX - 2, baseY - 2, minZ - 2,
                maxX + 3, maxY + 3, maxZ + 3);
        for (var e : level.getEntities(null, tankBox)) {
            if (!(e instanceof ServerPlayer)) {
                e.discard();
            }
        }

        // Build 7x5x7 interior prismarine/deepslate water tank with outer casing
        for (int x = minX - 1; x <= maxX + 1; x++) {
            for (int z = minZ - 1; z <= maxZ + 1; z++) {
                boolean outerWall = (x == minX - 1 || x == maxX + 1 || z == minZ - 1 || z == maxZ + 1);
                // Floor at baseY - 1
                boolean floorLantern = !outerWall && (Math.abs(x - TANK_CENTER_X) == 2 && Math.abs(z - TANK_CENTER_Z) == 2);
                level.setBlock(new BlockPos(x, baseY - 1, z),
                        (floorLantern ? Blocks.SEA_LANTERN
                                : ((x + z) % 2 == 0 ? Blocks.PRISMARINE_BRICKS : Blocks.POLISHED_DEEPSLATE)).defaultBlockState(), 3);

                for (int y = minY; y <= maxY; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (outerWall) {
                        boolean wallLantern = (z == maxZ + 1 && y == minY + 2 && (x == TANK_CENTER_X - 2 || x == TANK_CENTER_X + 2));
                        level.setBlock(pos,
                                (wallLantern ? Blocks.SEA_LANTERN
                                        : (y == minY || y == maxY ? Blocks.DEEPSLATE_BRICKS : Blocks.DARK_PRISMARINE)).defaultBlockState(), 3);
                    } else {
                        level.setBlock(pos, Blocks.WATER.defaultBlockState(), 3);
                    }
                }
                // Clear air above tank
                level.setBlock(new BlockPos(x, maxY + 1, z), Blocks.AIR.defaultBlockState(), 3);
            }
        }

        // Place kelp & seagrass along the far flanks so underwater clarity & depth pop
        int[][] kelpCols = {
                {minX, maxZ}, {minX + 1, maxZ}, {maxX, maxZ}, {maxX - 1, maxZ},
                {minX, maxZ - 1}, {maxX, maxZ - 1}
        };
        for (int[] col : kelpCols) {
            level.setBlock(new BlockPos(col[0], minY, col[1]), Blocks.KELP_PLANT.defaultBlockState(), 3);
            level.setBlock(new BlockPos(col[0], minY + 1, col[1]), Blocks.KELP_PLANT.defaultBlockState(), 3);
            level.setBlock(new BlockPos(col[0], minY + 2, col[1]), Blocks.KELP.defaultBlockState(), 3);
        }
        level.setBlock(new BlockPos(TANK_CENTER_X - 2, minY, TANK_CENTER_Z + 2), Blocks.SEAGRASS.defaultBlockState(), 3);
        level.setBlock(new BlockPos(TANK_CENTER_X + 2, minY, TANK_CENTER_Z + 2), Blocks.SEAGRASS.defaultBlockState(), 3);
        level.setBlock(new BlockPos(TANK_CENTER_X, minY, TANK_CENTER_Z + 3), Blocks.SEAGRASS.defaultBlockState(), 3);

        // Spawn Turtle + 2 Tropical Fish suspended cleanly inside the tank
        Turtle turtle = EntityType.TURTLE.create(level);
        if (turtle != null) {
            turtle.moveTo(TANK_CENTER_X + 1.1, baseY + 1.5, TANK_CENTER_Z + 1.8, 155.0f, 0.0f);
            turtle.setNoAi(true);
            turtle.setNoGravity(true);
            turtle.setInvulnerable(true);
            level.addFreshEntity(turtle);
        }
        TropicalFish fish1 = EntityType.TROPICAL_FISH.create(level);
        if (fish1 != null) {
            fish1.moveTo(TANK_CENTER_X - 1.0, baseY + 2.2, TANK_CENTER_Z + 1.5, 130.0f, 0.0f);
            fish1.setNoAi(true);
            fish1.setNoGravity(true);
            fish1.setInvulnerable(true);
            level.addFreshEntity(fish1);
        }
        TropicalFish fish2 = EntityType.TROPICAL_FISH.create(level);
        if (fish2 != null) {
            fish2.moveTo(TANK_CENTER_X + 0.1, baseY + 2.4, TANK_CENTER_Z + 2.4, -140.0f, 0.0f);
            fish2.setNoAi(true);
            fish2.setNoGravity(true);
            fish2.setInvulnerable(true);
            level.addFreshEntity(fish2);
        }
    }

    private static List<Item> collectSortedModItems() {
        List<Map.Entry<ResourceLocation, Item>> entries = new ArrayList<>();
        for (var entry : ForgeRegistries.ITEMS.getEntries()) {
            ResourceLocation key = entry.getKey().location();
            if (Vision_goggles.MOD_ID.equals(key.getNamespace())) {
                entries.add(Map.entry(key, entry.getValue()));
            }
        }
        entries.sort(Comparator
                .comparingInt((Map.Entry<ResourceLocation, Item> e) -> getItemSortKey(e.getKey().getPath(), e.getValue()))
                .thenComparing(e -> e.getKey().getPath()));
        List<Item> sorted = new ArrayList<>(entries.size());
        for (var e : entries) {
            sorted.add(e.getValue());
        }
        return sorted;
    }

    private static int getItemSortKey(String path, Item item) {
        Integer explicit = ITEM_ORDER_OVERRIDES.get(path);
        if (explicit != null) {
            return explicit;
        }
        if (item instanceof VisionGogglesItem || path.contains("goggles")) {
            return 50;
        }
        if (item instanceof TacticalFlashlightItem || item instanceof BlockItem || path.contains("manual")) {
            return 150;
        }
        if (path.endsWith("_module")) {
            return 250;
        }
        return 350;
    }

    private static void buildItemWall(ServerLevel level) {
        List<Item> items = collectSortedModItems();
        wallItemCount = items.size();
        wallCols = Math.min(WALL_COLS, Math.max(1, wallItemCount));
        wallRows = Math.max(1, (int) Math.ceil(wallItemCount / (double) wallCols));

        int minX = WALL_START_X - 1;
        int maxX = WALL_START_X + wallCols;
        int minY = baseY;
        int maxY = baseY + wallRows + 1;

        // Clear volume & build clean floor in front of the wall
        for (int x = minX - 2; x <= maxX + 2; x++) {
            for (int z = WALL_Z - 10; z <= WALL_Z + 1; z++) {
                level.setBlock(new BlockPos(x, baseY - 1, z), Blocks.POLISHED_DEEPSLATE.defaultBlockState(), 3);
                for (int y = baseY; y <= maxY + 3; y++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }

        // Discard any previous entities (e.g. GlowItemFrames) in wall area
        var wallBox = new net.minecraft.world.phys.AABB(
                minX - 2, baseY - 1, WALL_Z - 10,
                maxX + 3, maxY + 4, WALL_Z + 2);
        for (var e : level.getEntities(null, wallBox)) {
            if (!(e instanceof ServerPlayer)) {
                e.discard();
            }
        }

        // Build backdrop wall: 1-block dark border (deepslate_tiles) + polished_deepslate inner grid
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                boolean border = (x == minX || x == maxX || y == minY || y == maxY);
                level.setBlock(new BlockPos(x, y, WALL_Z),
                        (border ? Blocks.DEEPSLATE_TILES : Blocks.POLISHED_DEEPSLATE).defaultBlockState(), 3);
            }
        }

        // Mount each registered item in a GlowItemFrame facing NORTH (-Z)
        // Looking SOUTH (+Z), left-to-right on screen is +X down to -X; top-to-bottom is +Y down to -Y.
        for (int i = 0; i < items.size(); i++) {
            int row = i / wallCols;
            int col = i % wallCols;
            int x = WALL_START_X + (wallCols - 1 - col);
            int y = baseY + 1 + (wallRows - 1 - row);

            BlockPos framePos = new BlockPos(x, y, WALL_Z - 1);
            GlowItemFrame frame = new GlowItemFrame(level, framePos, Direction.NORTH);
            frame.setItem(new ItemStack(items.get(i)), false);
            frame.setInvulnerable(true);
            frame.setSilent(true);
            level.addFreshEntity(frame);
        }

        Vision_goggles.LOGGER.info("[VG-AutoCapture] Mounted {} vision_goggles items on {}x{} wall at X=[{}..{}] Y=[{}..{}] Z={}",
                wallItemCount, wallCols, wallRows, minX, maxX, minY, maxY, WALL_Z);
    }

    private static void spawnShowcaseStand(ServerLevel level, double x, double y, double z, ItemStack helmet) {
        ArmorStand stand = new ArmorStand(level, x, y, z);
        stand.setYRot(180.0f);
        stand.setYHeadRot(180.0f);
        stand.setNoGravity(true);
        stand.setInvulnerable(true);
        stand.setItemSlot(EquipmentSlot.HEAD, helmet);
        level.addFreshEntity(stand);
    }
}
