package dev.itsrealperson.vision_goggles.devqa;

import com.mojang.brigadier.CommandDispatcher;
import dev.itsrealperson.vision_goggles.Vision_goggles;
import dev.itsrealperson.vision_goggles.block.ModificationStationBlock;
import dev.itsrealperson.vision_goggles.block.entity.ModificationStationBlockEntity;
import dev.itsrealperson.vision_goggles.client.gui.TacticalManualScreen;
import dev.itsrealperson.vision_goggles.item.ModularGogglesItem;
import dev.itsrealperson.vision_goggles.item.TacticalFlashlightItem;
import dev.itsrealperson.vision_goggles.item.VisionGogglesItem;
import dev.itsrealperson.vision_goggles.recipe.StationBlueprints;
import dev.itsrealperson.vision_goggles.registry.ModBlocks;
import dev.itsrealperson.vision_goggles.registry.ModItems;
import dev.itsrealperson.vision_goggles.util.ModConstants;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.npc.Villager;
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

import java.io.File;

@Mod.EventBusSubscriber(modid = Vision_goggles.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class AutoCaptureClientHandler {

    private static final String WORLD_NAME = "vg_autocapture_world";
    private static final long HARD_TIMEOUT_MS = 90_000L;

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
        CLEANUP_AND_STOP,
        DONE
    }

    private static State state = State.IDLE;
    private static long startTimeMs = -1L;
    private static int waitTicks = 0;
    private static int baseY = -60;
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
        if (state == State.SHOT_04_SNAP || state == State.SHOT_05_SNAP || state == State.SHOT_07_SNAP) {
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
                state = State.CLEANUP_AND_STOP;
                waitTicks = 8;
            }
            case CLEANUP_AND_STOP -> {
                restoreClientOptions(mc);
                state = State.DONE;
                Vision_goggles.LOGGER.info("[VG-AutoCapture] All 7 screenshots captured successfully.");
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
        mc.setScreen(null);
        mc.options.hideGui = false;
        mc.options.setCameraType(CameraType.FIRST_PERSON);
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
