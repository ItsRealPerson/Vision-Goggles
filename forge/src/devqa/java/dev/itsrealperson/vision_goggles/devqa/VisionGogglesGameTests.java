package dev.itsrealperson.vision_goggles.devqa;

import com.mojang.authlib.GameProfile;
import dev.itsrealperson.vision_goggles.Vision_goggles;
import dev.itsrealperson.vision_goggles.block.entity.ModificationStationBlockEntity;
import dev.itsrealperson.vision_goggles.item.ModularGogglesItem;
import dev.itsrealperson.vision_goggles.item.TacticalFlashlightItem;
import dev.itsrealperson.vision_goggles.item.VisionGogglesItem;
import dev.itsrealperson.vision_goggles.recipe.ModifyScenario;
import dev.itsrealperson.vision_goggles.recipe.StationBlueprints;
import dev.itsrealperson.vision_goggles.registry.ModBlocks;
import dev.itsrealperson.vision_goggles.registry.ModItems;
import dev.itsrealperson.vision_goggles.util.FlashlightMode;
import dev.itsrealperson.vision_goggles.util.ModConfig;
import dev.itsrealperson.vision_goggles.util.ModConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.RegisterGameTestsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@GameTestHolder(Vision_goggles.MOD_ID)
@PrefixGameTestTemplate(false)
@Mod.EventBusSubscriber(modid = Vision_goggles.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class VisionGogglesGameTests {

    private static final String TEMPLATE = "gametest/empty_5x5";

    private VisionGogglesGameTests() {}

    @SubscribeEvent
    public static void onRegisterGameTests(RegisterGameTestsEvent event) {
        event.register(VisionGogglesGameTests.class);
    }

    private static FakePlayer createFakePlayer(ServerLevel level, String name) {
        return new FakePlayer(level, new GameProfile(UUID.randomUUID(), name));
    }

    private static void stageBlueprintIngredients(ModificationStationBlockEntity station, ServerPlayer player, StationBlueprints.Blueprint bp) {
        station.selectBlueprint(player, bp.id());
        for (int i = 0; i < bp.ingredients().size(); i++) {
            StationBlueprints.IngredientReq req = bp.ingredients().get(i);
            Item item = req.item().get();
            for (int c = 0; c < req.count(); c++) {
                player.getInventory().add(new ItemStack(item, 1));
                station.addIngredient(player, i);
            }
        }
    }

    @GameTest(template = TEMPLATE)
    public static void allCraftingRecipesAndBlueprintsValid(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<CraftingRecipe> allCrafting = level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING);
        int modRecipeCount = 0;

        for (CraftingRecipe recipe : allCrafting) {
            if (!Vision_goggles.MOD_ID.equals(recipe.getId().getNamespace())) {
                continue;
            }
            modRecipeCount++;
            if (!recipe.isSpecial()) {
                ItemStack result = recipe.getResultItem(level.registryAccess());
                if (result.isEmpty()) {
                    helper.fail("Crafting recipe produced empty result: " + recipe.getId());
                    return;
                }
                if (recipe.getIngredients().isEmpty()) {
                    helper.fail("Crafting recipe has no ingredients: " + recipe.getId());
                    return;
                }
                for (Ingredient ing : recipe.getIngredients()) {
                    if (!ing.isEmpty() && ing.getItems().length == 0) {
                        helper.fail("Crafting recipe has unresolvable ingredient: " + recipe.getId());
                        return;
                    }
                }
            }
        }

        if (modRecipeCount == 0) {
            helper.fail("Expected at least 1 vision_goggles crafting recipe in RecipeManager");
            return;
        }

        List<StationBlueprints.Blueprint> blueprints = StationBlueprints.getAll();
        if (blueprints.isEmpty()) {
            helper.fail("StationBlueprints.getAll() returned empty list");
            return;
        }

        for (StationBlueprints.Blueprint bp : blueprints) {
            if (bp.id() == null || bp.id().isBlank()) {
                helper.fail("Blueprint has blank id");
                return;
            }
            ItemStack result = bp.createDefaultResult();
            if (result.isEmpty()) {
                helper.fail("Blueprint produced empty result: " + bp.id());
                return;
            }
            if (bp.ingredients() == null || bp.ingredients().isEmpty()) {
                helper.fail("Blueprint has no ingredients: " + bp.id());
                return;
            }
            for (StationBlueprints.IngredientReq req : bp.ingredients()) {
                if (req.count() <= 0 || req.asStack().isEmpty()) {
                    helper.fail("Blueprint " + bp.id() + " has invalid ingredient requirement");
                    return;
                }
            }
        }

        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void modificationStationPlacementAndHopperGuard(GameTestHelper helper) {
        BlockPos relPos = new BlockPos(2, 1, 2);
        helper.setBlock(relPos, ModBlocks.MODIFICATION_STATION.get().defaultBlockState());

        BlockState state = helper.getBlockState(relPos);
        BlockEntity be = helper.getBlockEntity(relPos);
        if (!(be instanceof ModificationStationBlockEntity station)) {
            helper.fail("Expected ModificationStationBlockEntity at " + relPos + ", got " + be);
            return;
        }

        VoxelShape shape = state.getShape(helper.getLevel(), helper.absolutePos(relPos));
        if (shape.isEmpty()) {
            helper.fail("ModificationStation VoxelShape must not be empty");
            return;
        }

        ItemStack probe = new ItemStack(ModItems.NIGHT_VISION_GOGGLES.get());
        if (station.canTakeItemThroughFace(2, probe, Direction.DOWN)) {
            helper.fail("Hopper guard failed: canTakeItemThroughFace(2, ...) must be false");
            return;
        }
        if (station.canPlaceItemThroughFace(2, probe, Direction.UP)) {
            helper.fail("Hopper guard failed: canPlaceItemThroughFace(2, ...) must be false");
            return;
        }

        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void modificationStationAssemblyAndRankValidation(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        FakePlayer player = createFakePlayer(level, "QA_Assembly");
        StationBlueprints.Blueprint nvgBp = StationBlueprints.byId("night_vision_goggles");
        if (nvgBp == null) {
            helper.fail("Missing night_vision_goggles blueprint");
            return;
        }

        VisionGogglesItem nvgItem = (VisionGogglesItem) ModItems.NIGHT_VISION_GOGGLES.get();
        float maxBat = (float) nvgItem.getBatteryCapacity();

        // 1) No minigame session -> must downgrade to Rank C (80%)
        BlockPos posA = new BlockPos(1, 1, 2);
        helper.setBlock(posA, ModBlocks.MODIFICATION_STATION.get().defaultBlockState());
        ModificationStationBlockEntity stationA = (ModificationStationBlockEntity) helper.getBlockEntity(posA);
        stageBlueprintIngredients(stationA, player, nvgBp);
        stationA.finalizeAssembly(player, ModificationStationBlockEntity.RANK_S);
        if (!stationA.isAssembling()) {
            helper.fail("Case A: station did not enter assembling state");
            return;
        }
        float batA = stationA.getAssemblingResult().getOrCreateTag().getFloat(ModConstants.TAG_BATTERY);
        if (Math.abs(batA - maxBat * 0.80f) > 1.0f) {
            helper.fail("Case A (no session): expected ~80% battery (" + (maxBat * 0.80f) + "), got " + batA);
            return;
        }

        // 2) Short session (0 ticks elapsed) -> must downgrade to Rank C (80%)
        BlockPos posB = new BlockPos(2, 1, 2);
        helper.setBlock(posB, ModBlocks.MODIFICATION_STATION.get().defaultBlockState());
        ModificationStationBlockEntity stationB = (ModificationStationBlockEntity) helper.getBlockEntity(posB);
        stageBlueprintIngredients(stationB, player, nvgBp);
        stationB.startMinigameSession(player);
        stationB.finalizeAssembly(player, ModificationStationBlockEntity.RANK_S);
        if (!stationB.isAssembling()) {
            helper.fail("Case B: station did not enter assembling state");
            return;
        }
        float batB = stationB.getAssemblingResult().getOrCreateTag().getFloat(ModConstants.TAG_BATTERY);
        if (Math.abs(batB - maxBat * 0.80f) > 1.0f) {
            helper.fail("Case B (short session): expected ~80% battery (" + (maxBat * 0.80f) + "), got " + batB);
            return;
        }

        // 3) Valid session duration (>= 120 ticks for 3 calibrations) -> Rank S (100%)
        BlockPos posC = new BlockPos(3, 1, 2);
        helper.setBlock(posC, ModBlocks.MODIFICATION_STATION.get().defaultBlockState());
        ModificationStationBlockEntity stationC = (ModificationStationBlockEntity) helper.getBlockEntity(posC);
        stageBlueprintIngredients(stationC, player, nvgBp);
        stationC.startMinigameSession(player);

        helper.runAfterDelay(125, () -> {
            stationC.finalizeAssembly(player, ModificationStationBlockEntity.RANK_S);
            if (!stationC.isAssembling()) {
                helper.fail("Case C: station did not enter assembling state");
                return;
            }
            float batC = stationC.getAssemblingResult().getOrCreateTag().getFloat(ModConstants.TAG_BATTERY);
            if (Math.abs(batC - maxBat * 1.00f) > 1.0f) {
                helper.fail("Case C (valid Rank S): expected 100% battery (" + maxBat + "), got " + batC);
                return;
            }
            helper.succeed();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 160)
    public static void modificationStationRepairAndTamperGuard(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        FakePlayer player = createFakePlayer(level, "QA_Repair");
        BlockPos pos = new BlockPos(2, 1, 2);
        helper.setBlock(pos, ModBlocks.MODIFICATION_STATION.get().defaultBlockState());
        ModificationStationBlockEntity station = (ModificationStationBlockEntity) helper.getBlockEntity(pos);

        // 1) Tactical Frame -> 100% full durability repair
        ItemStack damagedForFrame = new ItemStack(ModItems.NIGHT_VISION_GOGGLES.get());
        int maxDamage = damagedForFrame.getMaxDamage();
        damagedForFrame.setDamageValue(maxDamage - 10);
        station.setItem(0, damagedForFrame);
        station.setItem(1, new ItemStack(ModItems.TACTICAL_FRAME.get()));
        ItemStack frameOut = station.getItem(2);
        if (frameOut.isEmpty() || frameOut.getDamageValue() != 0) {
            helper.fail("Tactical Frame repair failed: expected damage 0, got " + (frameOut.isEmpty() ? "EMPTY" : frameOut.getDamageValue()));
            return;
        }

        // 2) REPAIR_LENS detection & output
        ItemStack damagedForLens = new ItemStack(ModItems.NIGHT_VISION_GOGGLES.get());
        damagedForLens.setDamageValue(maxDamage - 10);
        ItemStack lensMat = new ItemStack(ModItems.OPTICAL_LENS.get());
        if (ModifyScenario.detect(damagedForLens, lensMat, true) != ModifyScenario.REPAIR_LENS) {
            helper.fail("ModifyScenario.detect did not return REPAIR_LENS");
            return;
        }
        station.setItem(0, damagedForLens);
        station.setItem(1, lensMat);
        if (ModConfig.isLensRepairEnabled()) {
            ItemStack lensOut = station.getItem(2);
            int expectedLensRepair = Math.max(1, (int) (maxDamage * ModifyScenario.REPAIR_LENS.baseFraction()));
            int expectedLensDamage = Math.max(0, (maxDamage - 10) - expectedLensRepair);
            if (lensOut.isEmpty() || lensOut.getDamageValue() != expectedLensDamage) {
                helper.fail("REPAIR_LENS output mismatch: expected damage " + expectedLensDamage + ", got " + (lensOut.isEmpty() ? "EMPTY" : lensOut.getDamageValue()));
                return;
            }
        }

        // 3) REPAIR_ELECTRICAL + fingerprint tamper guard
        ItemStack damagedForElec = new ItemStack(ModItems.NIGHT_VISION_GOGGLES.get());
        damagedForElec.setDamageValue(maxDamage - 10);
        ItemStack elecMat = new ItemStack(ModItems.ELECTRICAL_PARTS.get());
        if (ModifyScenario.detect(damagedForElec, elecMat, true) != ModifyScenario.REPAIR_ELECTRICAL) {
            helper.fail("ModifyScenario.detect did not return REPAIR_ELECTRICAL");
            return;
        }
        station.setItem(0, damagedForElec);
        station.setItem(1, elecMat);
        int fpBefore = ModifyScenario.computeFingerprint(station.getItem(0), station.getItem(1));
        station.startModifySession(player);

        // Tamper with slot 0 damage value mid-session
        ItemStack tampered = damagedForElec.copy();
        tampered.setDamageValue(maxDamage - 5);
        int fpAfter = ModifyScenario.computeFingerprint(tampered, elecMat);
        if (fpBefore == fpAfter) {
            helper.fail("ModifyScenario.computeFingerprint did not change on slot tamper");
            return;
        }
        station.setItem(0, tampered);

        // Wait past minModifyTicks (80) and try to finish tampered session -> must reject (RANK_NONE)
        helper.runAfterDelay(85, () -> {
            station.finishModifySession(player, ModificationStationBlockEntity.RANK_S);
            if (station.getModifyRank() != ModificationStationBlockEntity.RANK_NONE) {
                helper.fail("Tamper guard failed: modifyRank should be RANK_NONE after slot tamper, got " + station.getModifyRank());
                return;
            }
            helper.succeed();
        });
    }

    @GameTest(template = TEMPLATE)
    public static void gogglesModulesUpgradeAndFlashlightEdgeCases(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        FakePlayer player = createFakePlayer(level, "QA_Gear");

        // 1) ModularGogglesItem module installation & edge cases
        ModularGogglesItem modularItem = (ModularGogglesItem) ModItems.MODULAR_GOGGLES.get();
        ItemStack modular = new ItemStack(modularItem);
        if (!modularItem.canInstallModule(modular, ModConstants.ID_NIGHT_VISION)) {
            helper.fail("Should allow installing NIGHT_VISION on empty ModularGoggles");
            return;
        }
        modularItem.installModule(modular, ModConstants.ID_NIGHT_VISION);
        modularItem.installModule(modular, ModConstants.ID_ZOOM);
        VisionGogglesItem.setSquadChannel(modular, 42);

        if (!modularItem.hasModule(modular, ModConstants.ID_NIGHT_VISION) || !modularItem.hasModule(modular, ModConstants.ID_ZOOM)) {
            helper.fail("Installed modules NVG/ZOOM not detected on ModularGoggles");
            return;
        }
        if (modularItem.canInstallModule(modular, ModConstants.ID_THERMAL)) {
            helper.fail("Should block incompatible THERMAL module when NIGHT_VISION is installed");
            return;
        }
        if (modularItem.canInstallModule(modular, "vital_info")) {
            helper.fail("Should block retired module id 'vital_info'");
            return;
        }
        if (modularItem.hasModule(modular, "vision_goggles:unknown_module_xyz")) {
            helper.fail("Unknown module id should return false from hasModule");
            return;
        }

        // 2) Upgrade Modular -> Pro Modular preserving NBT & auto-adding BATTERY_EXPANSION
        StationBlueprints.Blueprint proBp = StationBlueprints.byId("pro_modular_goggles");
        if (proBp == null) {
            helper.fail("Missing pro_modular_goggles blueprint");
            return;
        }
        List<ItemStack> staged = new ArrayList<>();
        staged.add(modular.copy());
        for (StationBlueprints.IngredientReq req : proBp.ingredients()) {
            Item item = req.item().get();
            if (item == ModItems.MODULAR_GOGGLES.get()) continue;
            staged.add(new ItemStack(item, req.count()));
        }
        ItemStack proResult = StationBlueprints.buildResultFromStaged(staged, proBp);
        if (!proResult.is(ModItems.PRO_MODULAR_GOGGLES.get())) {
            helper.fail("Pro upgrade did not return PRO_MODULAR_GOGGLES");
            return;
        }
        ModularGogglesItem proItem = (ModularGogglesItem) proResult.getItem();
        if (!proItem.hasModule(proResult, ModConstants.ID_NIGHT_VISION)
                || !proItem.hasModule(proResult, ModConstants.ID_ZOOM)
                || !proItem.hasBatteryExpansion(proResult)
                || VisionGogglesItem.getSquadChannel(proResult) != 42) {
            helper.fail("Pro upgrade failed to preserve NBT/modules/SquadChannel or add BATTERY_EXPANSION");
            return;
        }

        // 3) TacticalFlashlightItem 4 modes & battery 0 edge case
        FlashlightMode mode = FlashlightMode.FOCUSED;
        for (int expectedId = 0; expectedId < 4; expectedId++) {
            if (mode.id != expectedId) {
                helper.fail("FlashlightMode cycle mismatch at step " + expectedId + ": got " + mode);
                return;
            }
            mode = mode.next();
        }
        if (mode != FlashlightMode.FOCUSED) {
            helper.fail("FlashlightMode did not wrap around to FOCUSED after 4 modes");
            return;
        }

        ItemStack flashlight = new ItemStack(ModItems.TACTICAL_FLASHLIGHT.get());
        TacticalFlashlightItem.setBattery(flashlight, 0.0f);
        TacticalFlashlightItem.toggle(flashlight, player);
        if (TacticalFlashlightItem.isActive(flashlight)) {
            helper.fail("TacticalFlashlight must not activate when battery is 0");
            return;
        }

        TacticalFlashlightItem.setBattery(flashlight, 500.0f);
        TacticalFlashlightItem.toggle(flashlight, player);
        if (!TacticalFlashlightItem.isActive(flashlight)) {
            helper.fail("TacticalFlashlight failed to activate with battery > 0");
            return;
        }

        helper.succeed();
    }
}
