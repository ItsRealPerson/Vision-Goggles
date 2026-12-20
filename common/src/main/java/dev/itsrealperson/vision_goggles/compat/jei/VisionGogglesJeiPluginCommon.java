package dev.itsrealperson.vision_goggles.compat.jei;

import dev.itsrealperson.vision_goggles.Vision_goggles;
import dev.itsrealperson.vision_goggles.client.gui.ModificationStationScreen;
import dev.itsrealperson.vision_goggles.item.InstallationScriptItem;
import dev.itsrealperson.vision_goggles.item.ModularGogglesItem;
import dev.itsrealperson.vision_goggles.item.ProgrammableModuleItem;
import dev.itsrealperson.vision_goggles.recipe.StationBlueprints;
import dev.itsrealperson.vision_goggles.registry.ModBlocks;
import dev.itsrealperson.vision_goggles.registry.ModItems;
import dev.itsrealperson.vision_goggles.util.ModConstants;
import dev.itsrealperson.vision_goggles.util.VisionMode;
import mezz.jei.api.gui.handlers.IGuiClickableArea;
import mezz.jei.api.gui.handlers.IGuiContainerHandler;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

public class VisionGogglesJeiPluginCommon {
    public static final RecipeType<ModificationStationJeiRecipe> MODIFICATION_TYPE =
        RecipeType.create(Vision_goggles.MOD_ID, "modification_station", ModificationStationJeiRecipe.class);

    public static final RecipeType<StationBlueprints.Blueprint> ASSEMBLY_TYPE =
        RecipeType.create(Vision_goggles.MOD_ID, "station_assembly", StationBlueprints.Blueprint.class);

    public static void registerCategories(IRecipeCategoryRegistration registration) {
        registration.addRecipeCategories(
            new StationAssemblyCategory(registration.getJeiHelpers().getGuiHelper()),
            new ModificationStationRecipeCategory(registration.getJeiHelpers().getGuiHelper())
        );
    }

    public static void registerRecipes(IRecipeRegistration registration) {
        registration.addRecipes(ASSEMBLY_TYPE, StationBlueprints.getAll());
        registration.addRecipes(MODIFICATION_TYPE, generateRecipes());
    }

    public static void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        ItemStack stationStack = new ItemStack(ModBlocks.MODIFICATION_STATION.get());
        registration.addRecipeCatalyst(stationStack, ASSEMBLY_TYPE);
        registration.addRecipeCatalyst(stationStack, MODIFICATION_TYPE);
    }

    public static void registerGuiHandlers(IGuiHandlerRegistration registration) {
        // Expose JEI recipe click area only on Modify tab (never during minigame)
        // and exclude the entire overlay area while the assembly minigame modal is active
        // so JEI hides its item list/bookmarks and never overlaps or intercepts clicks/tooltips.
        registration.addGuiContainerHandler(ModificationStationScreen.class, new IGuiContainerHandler<>() {
            @Override
            public List<Rect2i> getGuiExtraAreas(ModificationStationScreen containerScreen) {
                if (containerScreen != null && containerScreen.isMinigameActive()) {
                    Rect2i bounds = containerScreen.getMinigameBounds();
                    return List.of(
                        new Rect2i(
                            Math.max(0, bounds.getX() - 8),
                            Math.max(0, bounds.getY() - 8),
                            bounds.getWidth() + 16,
                            bounds.getHeight() + 16
                        ),
                        new Rect2i(0, 0, containerScreen.width, containerScreen.height)
                    );
                }
                return java.util.Collections.emptyList();
            }

            @Override
            public java.util.Collection<IGuiClickableArea> getGuiClickableAreas(
                    ModificationStationScreen containerScreen,
                    double guiMouseX,
                    double guiMouseY
            ) {
                if (containerScreen != null && !containerScreen.isMinigameActive() && containerScreen.isModifyTabActive()) {
                    return java.util.List.of(
                        IGuiClickableArea.createBasic(88, 43, 16, 14, MODIFICATION_TYPE)
                    );
                }
                return java.util.Collections.emptyList();
            }
        });
    }

    public static List<ModificationStationJeiRecipe> generateRecipes() {
        List<ModificationStationJeiRecipe> recipes = new ArrayList<>();

        List<ItemStack> modularGogglesList = List.of(
            new ItemStack(ModItems.MODULAR_GOGGLES.get()),
            new ItemStack(ModItems.PRO_MODULAR_GOGGLES.get())
        );

        List<ModuleEntry> modules = List.of(
            new ModuleEntry(ModItems.NVG_MODULE.get(), VisionMode.NIGHT_VISION.getModuleLocation().toString()),
            new ModuleEntry(ModItems.THERMAL_MODULE.get(), VisionMode.THERMAL.getModuleLocation().toString()),
            new ModuleEntry(ModItems.HYDRO_MODULE.get(), VisionMode.HYDRO.getModuleLocation().toString()),
            new ModuleEntry(ModItems.BIO_MODULE.get(), VisionMode.BIOMETRIC.getModuleLocation().toString()),
            new ModuleEntry(ModItems.FLASHLIGHT_MODULE.get(), ModConstants.ID_FLASHLIGHT),
            new ModuleEntry(ModItems.ZOOM_MODULE.get(), ModConstants.ID_ZOOM),
            new ModuleEntry(ModItems.SONAR_MODULE.get(), ModConstants.ID_SONAR),
            new ModuleEntry(ModItems.SOLAR_MODULE.get(), ModConstants.ID_SOLAR),
            new ModuleEntry(ModItems.BATTERY_EXPANSION_MODULE.get(), ModConstants.ID_BATTERY_EXPANSION)
        );

        // 1. Module installations on Modular and Pro Modular Goggles
        for (ItemStack baseGoggles : modularGogglesList) {
            for (ModuleEntry mod : modules) {
                if (baseGoggles.getItem() instanceof ModularGogglesItem modular && modular.canInstallModule(baseGoggles, mod.id())) {
                    ItemStack result = baseGoggles.copy();
                    modular.installModule(result, mod.id());

                    recipes.add(new ModificationStationJeiRecipe(
                        List.of(baseGoggles.copy()),
                        List.of(new ItemStack(mod.item())),
                        result,
                        Component.translatable("jei.vision_goggles.install_module")
                    ));
                }
            }
        }

        // 2. Flashing script onto Programmable Module
        ItemStack blankChip = new ItemStack(ModItems.PROGRAMMABLE_MODULE.get());
        ItemStack exampleScript = InstallationScriptItem.create("threat_scanner", "Threat Scanner", "#FF3333");
        ItemStack programmedChip = ProgrammableModuleItem.createProgrammed(blankChip, "threat_scanner", "Threat Scanner", "#FF3333");

        recipes.add(new ModificationStationJeiRecipe(
            List.of(blankChip),
            List.of(exampleScript),
            programmedChip,
            Component.translatable("jei.vision_goggles.flash_firmware")
        ));

        // 3. Installing programmed script chip onto Goggles
        for (ItemStack baseGoggles : modularGogglesList) {
            ItemStack result = baseGoggles.copy();
            if (result.getItem() instanceof ModularGogglesItem modular) {
                modular.installModule(result, "threat_scanner");
                result.getOrCreateTag().putString("mod_name_threat_scanner", "Threat Scanner");
                result.getOrCreateTag().putString("mod_color_threat_scanner", "#FF3333");

                recipes.add(new ModificationStationJeiRecipe(
                    List.of(baseGoggles.copy()),
                    List.of(programmedChip.copy()),
                    result,
                    Component.translatable("jei.vision_goggles.install_script_module")
                ));
            }
        }

        // 4. Tactical Repair in Modification Station (no XP cost)
        List<ItemStack> allGoggles = List.of(
            new ItemStack(ModItems.NIGHT_VISION_GOGGLES.get()),
            new ItemStack(ModItems.THERMAL_GOGGLES.get()),
            new ItemStack(ModItems.HYDRO_GOGGLES.get()),
            new ItemStack(ModItems.BIOMETRIC_GOGGLES.get()),
            new ItemStack(ModItems.MODULAR_GOGGLES.get()),
            new ItemStack(ModItems.PRO_MODULAR_GOGGLES.get())
        );

        for (ItemStack g : allGoggles) {
            ItemStack damaged = g.copy();
            damaged.setDamageValue((int)(damaged.getMaxDamage() * 0.75f));
            ItemStack repairedFull = g.copy();
            repairedFull.setDamageValue(0);

            recipes.add(new ModificationStationJeiRecipe(
                List.of(damaged),
                List.of(new ItemStack(ModItems.TACTICAL_FRAME.get())),
                repairedFull,
                Component.translatable("jei.vision_goggles.overhaul_repair")
            ));

            ItemStack repairedPartial = g.copy();
            repairedPartial.setDamageValue((int)(damaged.getMaxDamage() * 0.40f));
            recipes.add(new ModificationStationJeiRecipe(
                List.of(damaged),
                List.of(new ItemStack(ModItems.ELECTRICAL_PARTS.get())),
                repairedPartial,
                Component.translatable("jei.vision_goggles.maintenance_repair")
            ));

            if (dev.itsrealperson.vision_goggles.util.ModConfig.isLensRepairEnabled()) {
                ItemStack repairedLens = g.copy();
                repairedLens.setDamageValue((int)(damaged.getMaxDamage() * 0.50f));
                recipes.add(new ModificationStationJeiRecipe(
                    List.of(damaged),
                    List.of(new ItemStack(ModItems.OPTICAL_LENS.get())),
                    repairedLens,
                    Component.translatable("jei.vision_goggles.lens_repair")
                ));
            }
        }

        // 5. Module Extraction in Modification Station (Empty Slot 1 extracts module)
        for (ModuleEntry mod : modules) {
            ItemStack gWithMod = new ItemStack(ModItems.MODULAR_GOGGLES.get());
            if (gWithMod.getItem() instanceof ModularGogglesItem modular) {
                modular.installModule(gWithMod, mod.id());
                recipes.add(new ModificationStationJeiRecipe(
                    List.of(gWithMod),
                    List.of(ItemStack.EMPTY),
                    new ItemStack(mod.item()),
                    Component.translatable("jei.vision_goggles.extract_module")
                ));
            }
        }

        return recipes;
    }

    public record ModuleEntry(Item item, String id) {}
}
