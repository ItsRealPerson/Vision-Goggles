package dev.itsrealperson.vision_goggles.client.gui;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.itsrealperson.vision_goggles.api.AssemblyMinigameType;
import dev.itsrealperson.vision_goggles.block.entity.ModificationStationBlockEntity;
import dev.itsrealperson.vision_goggles.client.StationWorkAnimator;
import dev.itsrealperson.vision_goggles.client.gui.minigame.GoggleAssemblyMinigame;
import dev.itsrealperson.vision_goggles.client.gui.minigame.LensPolishMinigame;
import dev.itsrealperson.vision_goggles.client.gui.minigame.PcbDiagnosisMinigame;
import dev.itsrealperson.vision_goggles.client.gui.minigame.StationMinigame;
import dev.itsrealperson.vision_goggles.menu.ModificationStationMenu;
import dev.itsrealperson.vision_goggles.network.AssembleBlueprintPacket;
import dev.itsrealperson.vision_goggles.network.ModifyMinigamePacket;
import dev.itsrealperson.vision_goggles.network.NetworkManager;
import dev.itsrealperson.vision_goggles.recipe.ModifyScenario;
import dev.itsrealperson.vision_goggles.recipe.StationBlueprints;
import dev.itsrealperson.vision_goggles.util.ModConfig;
import dev.itsrealperson.vision_core.client.gui.VisionGuiTheme;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Left-docked tactical workbench UI that keeps the center 3D green cutting mat
 * and the player's first-person hands completely unobstructed while placing parts
 * step by step and assembling goggles.
 */
public class ModificationStationScreen extends AbstractContainerScreen<ModificationStationMenu> {

    private static final int GUI_W = 176;
    private static final int GUI_H = 188;
    private static final int PAGINATED_VISIBLE_BLUEPRINTS = 6;

    private enum BlueprintCategory {
        GOGGLES("gui.vision_goggles.tab.cat.goggles"),
        ORDNANCE("gui.vision_goggles.tab.cat.ordnance"),
        DRONES("gui.vision_goggles.tab.cat.drones"),
        CCTV("gui.vision_goggles.tab.cat.cctv");

        final String translationKey;

        BlueprintCategory(String translationKey) {
            this.translationKey = translationKey;
        }

        static BlueprintCategory fromType(AssemblyMinigameType type) {
            if (type == null) return GOGGLES;
            return switch (type) {
                case ORDNANCE -> ORDNANCE;
                case DRONE, DATALINK -> DRONES;
                case CAMERA, ANTENNA -> CCTV;
                case GOGGLES, FLASHLIGHT -> GOGGLES;
            };
        }
    }

    private Button btnAssembleTab;
    private Button btnModifyTab;
    private Button btnAssembleAction;
    private Button btnManualModify;
    private BlueprintCategory selectedCategory = BlueprintCategory.GOGGLES;
    private int blueprintOffset = 0;
    private StationMinigame activeMinigame = null;

    public ModificationStationScreen(ModificationStationMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.imageWidth = GUI_W;
        this.imageHeight = GUI_H;
        this.inventoryLabelX = 8;
        this.inventoryLabelY = 93;
    }

    @Override
    protected void init() {
        super.init();
        // Dock left so the center 3D table and both player hands stay completely visible
        this.leftPos = 6;
        this.topPos = Math.max(6, (this.height - this.imageHeight) / 2);

        StationWorkAnimator.setWorkbenchOpen(true, this.menu.getStationPos());

        int x = this.leftPos;
        int y = this.topPos;

        boolean hasCatTabs = hasCategoryTabs();
        this.btnAssembleTab = this.addRenderableWidget(
                new WorkstationButton(x + 6, y + 5, 76, 14, Component.translatable("gui.vision_goggles.tab.assemble"), b -> switchTab(ModificationStationMenu.TAB_ASSEMBLE), true)
        );
        this.btnModifyTab = this.addRenderableWidget(
                new WorkstationButton(x + 84, y + 5, 86, 14, Component.translatable("gui.vision_goggles.tab.modify"), b -> switchTab(ModificationStationMenu.TAB_MODIFY), true)
        );
        this.btnAssembleAction = this.addRenderableWidget(
                new WorkstationButton(x + 6, hasCatTabs ? (y + 80) : (y + 77), GUI_W - 12, hasCatTabs ? 12 : 14, Component.translatable("gui.vision_goggles.button.assemble"), b -> onAssembleButtonPressed(), false)
        );
        this.btnManualModify = this.addRenderableWidget(
                new WorkstationButton(x + 90, y + 27, 78, 12, Component.translatable("gui.vision_goggles.modify.manual.button"), b -> onManualModifyPressed(), false)
        );
        StationBlueprints.Blueprint active = getSelectedBlueprint(getStation());
        this.selectedCategory = BlueprintCategory.fromType(resolveBlueprintType(active));
        ensureActiveBlueprintVisible();
        updateButtonStates();
    }

    private static AssemblyMinigameType resolveBlueprintType(StationBlueprints.Blueprint bp) {
        if (bp == null) return AssemblyMinigameType.GOGGLES;
        if (bp.minigame() != null && bp.minigame().type() != null) {
            return bp.minigame().type();
        }
        GoggleAssemblyMinigame.BlueprintVisualProfile profile = GoggleAssemblyMinigame.getVisualProfile(bp.id());
        return (profile != null && profile.type() != null) ? profile.type() : AssemblyMinigameType.GOGGLES;
    }

    private static List<StationBlueprints.Blueprint> getBlueprintsForCategory(BlueprintCategory category) {
        List<StationBlueprints.Blueprint> all = StationBlueprints.getAll();
        List<StationBlueprints.Blueprint> filtered = new ArrayList<>();
        for (StationBlueprints.Blueprint bp : all) {
            if (BlueprintCategory.fromType(resolveBlueprintType(bp)) == category) {
                filtered.add(bp);
            }
        }
        return filtered;
    }

    private static List<BlueprintCategory> getAvailableCategories() {
        List<BlueprintCategory> out = new ArrayList<>(4);
        for (BlueprintCategory cat : BlueprintCategory.values()) {
            if (!getBlueprintsForCategory(cat).isEmpty()) {
                out.add(cat);
            }
        }
        return out;
    }

    private static boolean hasCategoryTabs() {
        return getAvailableCategories().size() > 1;
    }

    private List<StationBlueprints.Blueprint> getFilteredBlueprints() {
        if (!hasCategoryTabs()) {
            return StationBlueprints.getAll();
        }
        List<StationBlueprints.Blueprint> list = getBlueprintsForCategory(this.selectedCategory);
        if (list.isEmpty()) {
            List<BlueprintCategory> avail = getAvailableCategories();
            if (!avail.isEmpty()) {
                this.selectedCategory = avail.get(0);
                return getBlueprintsForCategory(this.selectedCategory);
            }
            return StationBlueprints.getAll();
        }
        return list;
    }

    private static boolean isBlueprintRackPaginated(int total) {
        return total > PAGINATED_VISIBLE_BLUEPRINTS;
    }

    private static int getVisibleBlueprintCount(int total) {
        return isBlueprintRackPaginated(total) ? PAGINATED_VISIBLE_BLUEPRINTS : total;
    }

    private static int getTotalPages(int total) {
        return Math.max(1, (total + PAGINATED_VISIBLE_BLUEPRINTS - 1) / PAGINATED_VISIBLE_BLUEPRINTS);
    }

    private static int getMaxBlueprintOffset(int total) {
        return isBlueprintRackPaginated(total) ? (getTotalPages(total) - 1) * PAGINATED_VISIBLE_BLUEPRINTS : 0;
    }

    private static int getBlueprintButtonWidth(boolean paginated) {
        return paginated ? 20 : 22;
    }

    private static int getBlueprintButtonX(int guiX, int visibleSlot, boolean paginated) {
        return paginated ? (guiX + 17 + visibleSlot * 21) : (guiX + 6 + visibleSlot * 24);
    }

    private int getRackBoxY(boolean hasCatTabs) {
        return hasCatTabs ? (this.topPos + 32) : (this.topPos + 23);
    }

    private int getIngredientStartY(boolean hasCatTabs) {
        return hasCatTabs ? (this.topPos + 53) : (this.topPos + 45);
    }

    private static int getIngredientRowStep(boolean hasCatTabs) {
        return hasCatTabs ? 13 : 15;
    }

    private static int getIngredientCardH(boolean hasCatTabs) {
        return hasCatTabs ? 12 : 14;
    }

    private void clampBlueprintOffset(int total) {
        int max = getMaxBlueprintOffset(total);
        if (this.blueprintOffset < 0) this.blueprintOffset = 0;
        if (this.blueprintOffset > max) this.blueprintOffset = max;
    }

    private void ensureActiveBlueprintVisible() {
        List<StationBlueprints.Blueprint> list = getFilteredBlueprints();
        if (!isBlueprintRackPaginated(list.size())) {
            this.blueprintOffset = 0;
            return;
        }
        StationBlueprints.Blueprint active = getSelectedBlueprint(getStation());
        int activeIdx = -1;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id().equals(active.id())) {
                activeIdx = i;
                break;
            }
        }
        if (activeIdx >= 0) {
            this.blueprintOffset = (activeIdx / PAGINATED_VISIBLE_BLUEPRINTS) * PAGINATED_VISIBLE_BLUEPRINTS;
        }
        clampBlueprintOffset(list.size());
    }

    @Override
    public void removed() {
        if (this.activeMinigame != null) {
            this.activeMinigame.cancel();
            this.activeMinigame = null;
        }
        super.removed();
        StationWorkAnimator.setWorkbenchOpen(false, null);
    }

    public boolean isModifyTabActive() {
        return this.menu.getCurrentTab() == ModificationStationMenu.TAB_MODIFY;
    }

    public boolean isMinigameActive() {
        return this.activeMinigame != null && this.activeMinigame.isActive();
    }

    public Rect2i getMinigameBounds() {
        if (!isMinigameActive()) {
            return new Rect2i(0, 0, 0, 0);
        }
        int mx = this.activeMinigame.getModalX(this.width);
        int my = this.activeMinigame.getModalY(this.height);
        return new Rect2i(mx, my, this.activeMinigame.getModalWidth(), this.activeMinigame.getModalHeight());
    }

    private ModificationStationBlockEntity getStation() {
        if (this.minecraft == null || this.minecraft.level == null) return null;
        BlockEntity be = this.minecraft.level.getBlockEntity(this.menu.getStationPos());
        return (be instanceof ModificationStationBlockEntity station) ? station : null;
    }

    private StationBlueprints.Blueprint getSelectedBlueprint(ModificationStationBlockEntity station) {
        String id = (station != null) ? station.getActiveBlueprintId() : "night_vision_goggles";
        StationBlueprints.Blueprint bp = StationBlueprints.byId(id);
        return (bp != null) ? bp : StationBlueprints.getAll().get(0);
    }

    private void switchTab(int tab) {
        if (this.minecraft != null && this.minecraft.gameMode != null) {
            this.minecraft.gameMode.handleInventoryButtonClick(this.menu.containerId, tab);
        }
    }

    private void onAssembleButtonPressed() {
        ModificationStationBlockEntity station = getStation();
        StationBlueprints.Blueprint bp = getSelectedBlueprint(station);
        List<ItemStack> staged = (station != null) ? station.getStagedItems() : Collections.emptyList();
        if (!StationBlueprints.areAllStaged(staged, bp) || (station != null && station.isAssembling())) {
            return;
        }
        if (ModConfig.shouldEnableCraftingMinigames()) {
            NetworkManager.INSTANCE.sendToServer(
                    new AssembleBlueprintPacket(this.menu.getStationPos(), AssembleBlueprintPacket.Action.START_MINIGAME, bp.id(), 0)
            );
            GoggleAssemblyMinigame minigame = new GoggleAssemblyMinigame();
            this.activeMinigame = minigame;
            minigame.start(bp, () -> triggerFinalizeAssembly(minigame.getRankByte()));
        } else {
            triggerFinalizeAssembly(ModificationStationBlockEntity.RANK_C);
        }
    }

    private void triggerFinalizeAssembly(byte rank) {
        ModificationStationBlockEntity station = getStation();
        StationBlueprints.Blueprint bp = getSelectedBlueprint(station);
        List<ItemStack> staged = (station != null) ? station.getStagedItems() : Collections.emptyList();
        if (!StationBlueprints.areAllStaged(staged, bp)) return;

        NetworkManager.INSTANCE.sendToServer(
                new AssembleBlueprintPacket(this.menu.getStationPos(), AssembleBlueprintPacket.Action.FINALIZE_ASSEMBLY, bp.id(), 0, rank)
        );
        StationWorkAnimator.startLocalWork(this.menu.getStationPos());
    }

    private ModifyScenario detectModifyScenario() {
        ItemStack slot0 = this.menu.getStationContainer().getItem(0);
        ItemStack slot1 = this.menu.getStationContainer().getItem(1);
        return ModifyScenario.detect(slot0, slot1, ModConfig.isLensRepairEnabled());
    }

    private void onManualModifyPressed() {
        if (this.menu.getCurrentTab() != ModificationStationMenu.TAB_MODIFY || isMinigameActive()) {
            return;
        }
        ModifyScenario scenario = detectModifyScenario();
        if (scenario != ModifyScenario.REPAIR_ELECTRICAL && scenario != ModifyScenario.REPAIR_LENS) {
            return;
        }
        NetworkManager.INSTANCE.sendToServer(
                new ModifyMinigamePacket(this.menu.getStationPos(), ModifyMinigamePacket.Action.START, (byte) 0)
        );
        long seed = this.menu.getStationPos().asLong()
                ^ ((this.minecraft != null && this.minecraft.level != null) ? this.minecraft.level.getGameTime() * 0x9E3779B97F4A7C15L : System.nanoTime());
        if (scenario == ModifyScenario.REPAIR_LENS) {
            LensPolishMinigame minigame = new LensPolishMinigame();
            this.activeMinigame = minigame;
            minigame.start(seed, () -> {
                byte rank = minigame.getRankByte();
                this.activeMinigame = null;
                NetworkManager.INSTANCE.sendToServer(
                        new ModifyMinigamePacket(this.menu.getStationPos(), ModifyMinigamePacket.Action.FINISH, rank)
                );
            });
        } else {
            PcbDiagnosisMinigame minigame = new PcbDiagnosisMinigame();
            this.activeMinigame = minigame;
            minigame.start(seed, () -> {
                byte rank = minigame.getRankByte();
                this.activeMinigame = null;
                NetworkManager.INSTANCE.sendToServer(
                        new ModifyMinigamePacket(this.menu.getStationPos(), ModifyMinigamePacket.Action.FINISH, rank)
                );
            });
        }
    }

    private void updateButtonStates() {
        boolean isAssemble = (this.menu.getCurrentTab() == ModificationStationMenu.TAB_ASSEMBLE);
        if (this.btnAssembleTab != null) this.btnAssembleTab.active = !isAssemble;
        if (this.btnModifyTab != null) this.btnModifyTab.active = isAssemble;
        if (this.btnAssembleAction != null) {
            this.btnAssembleAction.visible = isAssemble;
            if (isAssemble) {
                ModificationStationBlockEntity station = getStation();
                StationBlueprints.Blueprint bp = getSelectedBlueprint(station);
                List<ItemStack> staged = (station != null) ? station.getStagedItems() : Collections.emptyList();
                boolean ready = StationBlueprints.areAllStaged(staged, bp);
                this.btnAssembleAction.active = ready && (station == null || !station.isAssembling());
            } else {
                this.btnAssembleAction.active = false;
            }
        }
        if (this.btnManualModify != null) {
            this.btnManualModify.visible = !isAssemble;
            if (!isAssemble) {
                ModifyScenario scenario = detectModifyScenario();
                this.btnManualModify.active = (scenario == ModifyScenario.REPAIR_ELECTRICAL || scenario == ModifyScenario.REPAIR_LENS) && !isMinigameActive();
            } else {
                this.btnManualModify.active = false;
            }
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (isMinigameActive()) {
            if (this.activeMinigame instanceof GoggleAssemblyMinigame) {
                ModificationStationBlockEntity station = getStation();
                StationBlueprints.Blueprint bp = getSelectedBlueprint(station);
                List<ItemStack> staged = (station != null) ? station.getStagedItems() : Collections.emptyList();
                if (this.menu.getCurrentTab() != ModificationStationMenu.TAB_ASSEMBLE
                        || (station != null && station.isAssembling())
                        || !StationBlueprints.areAllStaged(staged, bp)) {
                    this.activeMinigame.cancel();
                    this.activeMinigame = null;
                }
            } else if (this.activeMinigame instanceof PcbDiagnosisMinigame) {
                if (this.menu.getCurrentTab() != ModificationStationMenu.TAB_MODIFY
                        || detectModifyScenario() != ModifyScenario.REPAIR_ELECTRICAL) {
                    this.activeMinigame.cancel();
                    this.activeMinigame = null;
                }
            } else if (this.activeMinigame instanceof LensPolishMinigame) {
                if (this.menu.getCurrentTab() != ModificationStationMenu.TAB_MODIFY
                        || detectModifyScenario() != ModifyScenario.REPAIR_LENS) {
                    this.activeMinigame.cancel();
                    this.activeMinigame = null;
                }
            }
        } else if (this.activeMinigame != null) {
            this.activeMinigame = null;
        }
        updateButtonStates();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (isMinigameActive()) {
            return this.activeMinigame.mouseClicked(mouseX, mouseY, button, this.width, this.height);
        }
        if (this.menu.getCurrentTab() == ModificationStationMenu.TAB_ASSEMBLE) {
            ModificationStationBlockEntity station = getStation();
            boolean busy = (station != null && station.isAssembling());

            List<BlueprintCategory> availCats = getAvailableCategories();
            boolean hasCatTabs = availCats.size() > 1;

            // 0. Category filter tabs (only shown when > 1 category has blueprints)
            if (button == 0 && !busy && hasCatTabs) {
                int catY = this.topPos + 20;
                int catH = 11;
                if (mouseY >= catY && mouseY < catY + catH) {
                    int totalW = GUI_W - 10;
                    for (int i = 0; i < availCats.size(); i++) {
                        int cx0 = this.leftPos + 5 + (i * totalW) / availCats.size();
                        int cx1 = this.leftPos + 5 + ((i + 1) * totalW) / availCats.size() - (i < availCats.size() - 1 ? 1 : 0);
                        if (mouseX >= cx0 && mouseX < cx1) {
                            BlueprintCategory clicked = availCats.get(i);
                            if (this.selectedCategory != clicked) {
                                this.selectedCategory = clicked;
                                this.blueprintOffset = 0;
                                List<ItemStack> staged = (station != null) ? station.getStagedItems() : Collections.emptyList();
                                List<StationBlueprints.Blueprint> catBps = getBlueprintsForCategory(clicked);
                                if (staged.isEmpty() && !catBps.isEmpty()) {
                                    NetworkManager.INSTANCE.sendToServer(
                                            new AssembleBlueprintPacket(this.menu.getStationPos(), AssembleBlueprintPacket.Action.SELECT_BLUEPRINT, catBps.get(0).id(), 0)
                                    );
                                }
                            }
                            return true;
                        }
                    }
                }
            }

            // 1. Blueprint selector row (paginated by ±6 with < / > arrows when > 6 blueprints)
            if (button == 0 && !busy) {
                List<StationBlueprints.Blueprint> filtered = getFilteredBlueprints();
                boolean paginated = isBlueprintRackPaginated(filtered.size());
                clampBlueprintOffset(filtered.size());
                int by = getRackBoxY(hasCatTabs) + 1;

                if (paginated) {
                    int maxOffset = getMaxBlueprintOffset(filtered.size());
                    if (mouseX >= this.leftPos + 6 && mouseX < this.leftPos + 16 && mouseY >= by && mouseY < by + 18) {
                        this.blueprintOffset = Math.max(0, this.blueprintOffset - PAGINATED_VISIBLE_BLUEPRINTS);
                        return true;
                    }
                    if (mouseX >= this.leftPos + 160 && mouseX < this.leftPos + 170 && mouseY >= by && mouseY < by + 18) {
                        this.blueprintOffset = Math.min(maxOffset, this.blueprintOffset + PAGINATED_VISIBLE_BLUEPRINTS);
                        return true;
                    }
                }

                int visible = getVisibleBlueprintCount(filtered.size());
                int btnW = getBlueprintButtonWidth(paginated);
                for (int slot = 0; slot < visible; slot++) {
                    int idx = this.blueprintOffset + slot;
                    if (idx >= filtered.size()) break;
                    int bx = getBlueprintButtonX(this.leftPos, slot, paginated);
                    if (mouseX >= bx && mouseX < bx + btnW && mouseY >= by && mouseY < by + 18) {
                        NetworkManager.INSTANCE.sendToServer(
                                new AssembleBlueprintPacket(this.menu.getStationPos(), AssembleBlueprintPacket.Action.SELECT_BLUEPRINT, filtered.get(idx).id(), idx)
                        );
                        return true;
                    }
                }
            }

            // 2. Step-by-step ingredient cards (Left-click = place 1 onto mat, Right-click = take 1 back)
            if ((button == 0 || button == 1) && !busy) {
                StationBlueprints.Blueprint bp = getSelectedBlueprint(station);
                List<StationBlueprints.IngredientReq> reqs = bp.ingredients();
                List<ItemStack> staged = (station != null) ? station.getStagedItems() : Collections.emptyList();
                int ingStartY = getIngredientStartY(hasCatTabs);
                int ingRowStep = getIngredientRowStep(hasCatTabs);
                int ingCardH = getIngredientCardH(hasCatTabs);
                for (int idx = 0; idx < reqs.size(); idx++) {
                    int col = idx % 3;
                    int row = idx / 3;
                    int ix = this.leftPos + 6 + col * 55;
                    int iy = ingStartY + row * ingRowStep;
                    if (mouseX >= ix && mouseX < ix + 53 && mouseY >= iy && mouseY < iy + ingCardH) {
                        StationBlueprints.IngredientReq req = reqs.get(idx);
                        int placed = StationBlueprints.countInList(staged, req.item().get());
                        int invHave = (this.minecraft != null && this.minecraft.player != null && this.minecraft.player.isCreative())
                                ? req.count()
                                : (this.minecraft != null && this.minecraft.player != null
                                        ? StationBlueprints.countAvailable(this.minecraft.player, this.menu.getStationContainer(), req.item().get())
                                        : 0);
                        boolean canAct = (button == 0) ? (placed < req.count() && invHave > 0) : (placed > 0);
                        if (canAct) {
                            AssembleBlueprintPacket.Action act = (button == 0)
                                    ? AssembleBlueprintPacket.Action.ADD_INGREDIENT
                                    : AssembleBlueprintPacket.Action.REMOVE_INGREDIENT;
                            NetworkManager.INSTANCE.sendToServer(
                                    new AssembleBlueprintPacket(this.menu.getStationPos(), act, bp.id(), idx)
                            );
                            StationWorkAnimator.triggerPlacePart((idx % 2) == 0);
                        }
                        return true;
                    }
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (isMinigameActive()) {
            return this.activeMinigame.mouseDragged(mouseX, mouseY, button, this.width, this.height);
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (isMinigameActive()) {
            return this.activeMinigame.mouseReleased(mouseX, mouseY, button, this.width, this.height);
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (isMinigameActive()) {
            return this.activeMinigame.keyPressed(keyCode, scanCode, modifiers);
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (isMinigameActive()) {
            return this.activeMinigame.keyReleased(keyCode, scanCode, modifiers);
        }
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (isMinigameActive()) {
            return true;
        }
        if (this.menu.getCurrentTab() == ModificationStationMenu.TAB_ASSEMBLE) {
            List<StationBlueprints.Blueprint> filtered = getFilteredBlueprints();
            int rackY = getRackBoxY(hasCategoryTabs());
            if (isBlueprintRackPaginated(filtered.size())
                    && mouseX >= this.leftPos + 5 && mouseX < this.leftPos + GUI_W - 5
                    && mouseY >= rackY && mouseY < rackY + 20) {
                this.blueprintOffset += (delta > 0 ? -1 : 1);
                clampBlueprintOffset(filtered.size());
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public void renderBackground(GuiGraphics guiGraphics) {
        // Intentionally do NOT darken the world center so the 3D cutting mat & hands stay bright and clear
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        updateButtonStates();
        if (isMinigameActive()) {
            super.render(guiGraphics, -1, -1, partialTick);
            this.activeMinigame.render(guiGraphics, this.font, mouseX, mouseY, this.width, this.height);
            return;
        }
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        renderExtraTooltips(guiGraphics, mouseX, mouseY);
        this.renderTooltip(guiGraphics, mouseX, mouseY);
    }

    @Override
    protected void renderLabels(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        guiGraphics.drawString(this.font, this.playerInventoryTitle, this.inventoryLabelX, this.inventoryLabelY, VisionGuiTheme.TEXT_MUTED, true);
    }

    @Override
    protected void renderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY) {
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        int x = this.leftPos;
        int y = this.topPos;

        // Industrial Gunmetal 3D-Beveled Minecraft Workstation Frame
        VisionGuiTheme.drawBeveledPanel(guiGraphics, x, y, GUI_W, GUI_H);
        // Subtle corner rivets
        guiGraphics.fill(x + 3, y + 3, x + 5, y + 5, 0xFF424852);
        guiGraphics.fill(x + GUI_W - 5, y + 3, x + GUI_W - 3, y + 5, 0xFF424852);
        guiGraphics.fill(x + 3, y + GUI_H - 5, x + 5, y + GUI_H - 3, 0xFF424852);
        guiGraphics.fill(x + GUI_W - 5, y + GUI_H - 5, x + GUI_W - 3, y + GUI_H - 3, 0xFF424852);

        if (this.menu.getCurrentTab() == ModificationStationMenu.TAB_ASSEMBLE) {
            renderAssembleTab(guiGraphics, x, y, mouseX, mouseY);
        } else {
            renderModifyTab(guiGraphics, x, y);
        }

        // Classic Recessed Minecraft Inventory & Hotbar Slots
        int invX = x + 7;
        int invY = y + 103;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                drawSlotBox(guiGraphics, invX + col * 18, invY + row * 18);
            }
        }
        for (int col = 0; col < 9; col++) {
            drawSlotBox(guiGraphics, invX + col * 18, invY + 58);
        }
    }

    private void renderAssembleTab(GuiGraphics guiGraphics, int x, int y, int mouseX, int mouseY) {
        if (this.minecraft == null || this.minecraft.player == null) return;
        ModificationStationBlockEntity station = getStation();
        StationBlueprints.Blueprint activeBp = getSelectedBlueprint(station);
        List<ItemStack> staged = (station != null) ? station.getStagedItems() : Collections.emptyList();

        List<BlueprintCategory> availCats = getAvailableCategories();
        boolean hasCatTabs = availCats.size() > 1;

        // 0. Compact Category Filter Tabs (only shown when > 1 category has loaded blueprints)
        if (hasCatTabs) {
            int catY = y + 20;
            int catH = 11;
            int totalW = GUI_W - 10;
            for (int i = 0; i < availCats.size(); i++) {
                BlueprintCategory cat = availCats.get(i);
                int cx0 = x + 5 + (i * totalW) / availCats.size();
                int cx1 = x + 5 + ((i + 1) * totalW) / availCats.size() - (i < availCats.size() - 1 ? 1 : 0);
                int cw = cx1 - cx0;
                boolean selected = (cat == this.selectedCategory);
                boolean hovered = mouseX >= cx0 && mouseX < cx1 && mouseY >= catY && mouseY < catY + catH;
                if (selected) {
                    drawBevelPanel(guiGraphics, cx0, catY, cw, catH, 0xFF3E4652, 0xFF7B8596, 0xFF1E2228, 0xFF0E1012);
                } else {
                    int body = hovered ? 0xFF2D333C : 0xFF20242B;
                    int light = hovered ? 0xFF4C5564 : 0xFF333942;
                    drawBevelPanel(guiGraphics, cx0, catY, cw, catH, body, light, 0xFF14171B, 0xFF0E1012);
                }
                int textCol = selected ? 0xFFFFFFFF : (hovered ? 0xFFDCE2EA : 0xFF9AA3B0);
                drawScaledCenteredText(guiGraphics, Component.translatable(cat.translationKey), cx0 + cw / 2, catY + catH / 2 + 1, cw - 4, 0.72f, textCol);
            }
        }

        // 1. Recessed Blueprint Rack (paginated by ±6 with < / > arrows and page indicator when > 6 blueprints)
        int rackY = getRackBoxY(hasCatTabs);
        drawRecessedBox(guiGraphics, x + 5, rackY, GUI_W - 10, 20, 0xFF1A1D22);
        List<StationBlueprints.Blueprint> filtered = getFilteredBlueprints();
        boolean paginated = isBlueprintRackPaginated(filtered.size());
        clampBlueprintOffset(filtered.size());
        int by = rackY + 1;

        if (paginated) {
            int maxOffset = getMaxBlueprintOffset(filtered.size());
            boolean canLeft = this.blueprintOffset > 0;
            boolean canRight = this.blueprintOffset < maxOffset;
            boolean hoverLeft = mouseX >= x + 6 && mouseX < x + 16 && mouseY >= by && mouseY < by + 18;
            boolean hoverRight = mouseX >= x + 160 && mouseX < x + 170 && mouseY >= by && mouseY < by + 18;

            drawPageArrowButton(guiGraphics, x + 6, by, 10, "<", canLeft, hoverLeft);
            drawPageArrowButton(guiGraphics, x + 160, by, 10, ">", canRight, hoverRight);

            int totalPages = getTotalPages(filtered.size());
            int currentPage = Math.min(totalPages, (this.blueprintOffset + PAGINATED_VISIBLE_BLUEPRINTS - 1) / PAGINATED_VISIBLE_BLUEPRINTS + 1);
            String pageStr = currentPage + "/" + totalPages;
            drawScaledCenteredText(guiGraphics, Component.literal(pageStr), x + 151, by + 9, 16, 0.68f, 0xFFB8C4D4);
        }

        int visible = getVisibleBlueprintCount(filtered.size());
        int btnW = getBlueprintButtonWidth(paginated);
        int itemOffX = paginated ? 2 : 3;
        for (int slot = 0; slot < visible; slot++) {
            int idx = this.blueprintOffset + slot;
            if (idx >= filtered.size()) break;
            StationBlueprints.Blueprint bp = filtered.get(idx);
            int bx = getBlueprintButtonX(x, slot, paginated);
            boolean selected = bp.id().equals(activeBp.id());
            boolean hovered = mouseX >= bx && mouseX < bx + btnW && mouseY >= by && mouseY < by + 18;
            if (selected) {
                // Classic Minecraft Stonecutter-style selected button bevel
                drawBevelPanel(guiGraphics, bx, by, btnW, 18, 0xFF434A54, 0xFF8A94A3, 0xFF23272E, 0xFF0E1012);
            } else {
                int body = hovered ? 0xFF333942 : 0xFF262A31;
                int light = hovered ? 0xFF5A6270 : 0xFF3F454F;
                drawBevelPanel(guiGraphics, bx, by, btnW, 18, body, light, 0xFF16181D, 0xFF0E1012);
            }
            ItemStack resultStack = bp.createDefaultResult();
            guiGraphics.renderItem(resultStack, bx + itemOffX, by + 1);
            if (bp.resultCount() > 1) {
                guiGraphics.renderItemDecorations(this.font, resultStack, bx + itemOffX, by + 1);
            }
        }

        // 2. Step-by-step Ingredient Cards (click to place onto mat, right-click to remove)
        List<StationBlueprints.IngredientReq> reqs = activeBp.ingredients();
        int ingStartY = getIngredientStartY(hasCatTabs);
        int ingRowStep = getIngredientRowStep(hasCatTabs);
        int ingCardH = getIngredientCardH(hasCatTabs);
        float ingItemScale = hasCatTabs ? 0.65f : 0.75f;
        int ingTextOffY = hasCatTabs ? 3 : 4;
        for (int idx = 0; idx < reqs.size(); idx++) {
            StationBlueprints.IngredientReq req = reqs.get(idx);
            int col = idx % 3;
            int row = idx / 3;
            int ix = x + 6 + col * 55;
            int iy = ingStartY + row * ingRowStep;

            int placed = StationBlueprints.countInList(staged, req.item().get());
            int invHave = this.minecraft.player.isCreative()
                    ? req.count()
                    : StationBlueprints.countAvailable(this.minecraft.player, this.menu.getStationContainer(), req.item().get());
            boolean done = placed >= req.count();
            boolean canAddMore = !done && invHave > 0;
            boolean hovered = mouseX >= ix && mouseX < ix + 53 && mouseY >= iy && mouseY < iy + ingCardH;

            int fill;
            if (done) {
                fill = hovered ? 0xFF28382B : 0xFF202C22;
            } else if (canAddMore) {
                fill = hovered ? 0xFF2B3038 : 0xFF1D2025;
            } else {
                fill = hovered ? 0xFF452323 : 0xFF381C1C;
            }
            drawRecessedBox(guiGraphics, ix, iy, 53, ingCardH, fill);

            guiGraphics.pose().pushPose();
            guiGraphics.pose().translate(ix + 2, iy + 1, 0);
            guiGraphics.pose().scale(ingItemScale, ingItemScale, 1.0f);
            guiGraphics.renderItem(req.asStack(), 0, 0);
            guiGraphics.pose().popPose();

            String label = placed + "/" + req.count();
            int textColor = done ? VisionGuiTheme.ACCENT_OK : (canAddMore ? VisionGuiTheme.TEXT_PRIMARY : VisionGuiTheme.ACCENT_DANGER);
            guiGraphics.pose().pushPose();
            guiGraphics.pose().translate(ix + 19, iy + ingTextOffY, 200);
            guiGraphics.pose().scale(0.72f, 0.72f, 1.0f);
            guiGraphics.drawString(this.font, label, 0, 0, textColor, true);
            guiGraphics.pose().popPose();
        }
    }

    private void renderModifyTab(GuiGraphics guiGraphics, int x, int y) {
        drawRecessedBox(guiGraphics, x + 6, y + 25, GUI_W - 12, 65, 0xFF1B1E23);

        // Station Slots at exact Menu coordinates (34, 42), (70, 42), (106, 42)
        drawSlotBox(guiGraphics, x + 33, y + 41);
        drawSlotBox(guiGraphics, x + 69, y + 41);
        drawSlotBox(guiGraphics, x + 105, y + 41);

        guiGraphics.drawCenteredString(this.font, "+", x + 60, y + 46, VisionGuiTheme.TEXT_MUTED);
        guiGraphics.drawCenteredString(this.font, "\u2192", x + 96, y + 46, VisionGuiTheme.TEXT_MUTED);

        guiGraphics.pose().pushPose();
        guiGraphics.pose().translate(x + 10, y + 66, 0);
        guiGraphics.pose().scale(0.68f, 0.68f, 1.0f);
        guiGraphics.drawString(this.font, Component.translatable("gui.vision_goggles.modify.hint1"), 0, 0, VisionGuiTheme.TEXT_PRIMARY, true);
        guiGraphics.drawString(this.font, Component.translatable("gui.vision_goggles.modify.hint2"), 0, 12, VisionGuiTheme.TEXT_MUTED, true);
        guiGraphics.pose().popPose();
    }

    private void renderExtraTooltips(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        if (this.menu.getCurrentTab() == ModificationStationMenu.TAB_MODIFY) {
            if (this.btnManualModify != null && this.btnManualModify.visible
                    && mouseX >= this.btnManualModify.getX()
                    && mouseX < this.btnManualModify.getX() + this.btnManualModify.getWidth()
                    && mouseY >= this.btnManualModify.getY()
                    && mouseY < this.btnManualModify.getY() + this.btnManualModify.getHeight()) {
                Component tip;
                if (this.btnManualModify.active) {
                    ModifyScenario scenario = detectModifyScenario();
                    tip = (scenario == ModifyScenario.REPAIR_LENS)
                            ? Component.translatable("gui.vision_goggles.modify.manual.tooltip_lens")
                            : Component.translatable("gui.vision_goggles.modify.manual.tooltip");
                } else {
                    tip = Component.translatable("gui.vision_goggles.modify.manual.tooltip_disabled");
                }
                guiGraphics.renderTooltip(this.font, tip, mouseX, mouseY);
            }
            return;
        }
        if (this.menu.getCurrentTab() != ModificationStationMenu.TAB_ASSEMBLE) return;
        boolean hasCatTabs = hasCategoryTabs();
        List<StationBlueprints.Blueprint> filtered = getFilteredBlueprints();
        boolean paginated = isBlueprintRackPaginated(filtered.size());
        clampBlueprintOffset(filtered.size());
        int visible = getVisibleBlueprintCount(filtered.size());
        int btnW = getBlueprintButtonWidth(paginated);
        int by = getRackBoxY(hasCatTabs) + 1;
        for (int slot = 0; slot < visible; slot++) {
            int idx = this.blueprintOffset + slot;
            if (idx >= filtered.size()) break;
            int bx = getBlueprintButtonX(this.leftPos, slot, paginated);
            if (mouseX >= bx && mouseX < bx + btnW && mouseY >= by && mouseY < by + 18) {
                guiGraphics.renderTooltip(this.font, filtered.get(idx).createDefaultResult(), mouseX, mouseY);
                return;
            }
        }
        ModificationStationBlockEntity station = getStation();
        StationBlueprints.Blueprint bp = getSelectedBlueprint(station);
        List<StationBlueprints.IngredientReq> reqs = bp.ingredients();
        int ingStartY = getIngredientStartY(hasCatTabs);
        int ingRowStep = getIngredientRowStep(hasCatTabs);
        int ingCardH = getIngredientCardH(hasCatTabs);
        for (int idx = 0; idx < reqs.size(); idx++) {
            int col = idx % 3;
            int row = idx / 3;
            int ix = this.leftPos + 6 + col * 55;
            int iy = ingStartY + row * ingRowStep;
            if (mouseX >= ix && mouseX < ix + 53 && mouseY >= iy && mouseY < iy + ingCardH) {
                java.util.List<Component> lines = new java.util.ArrayList<>(
                        getTooltipFromItem(this.minecraft, reqs.get(idx).asStack())
                );
                lines.add(Component.translatable("gui.vision_goggles.tooltip.stage_controls"));
                guiGraphics.renderTooltip(this.font, lines, java.util.Optional.empty(), mouseX, mouseY);
                return;
            }
        }
    }

    private void drawScaledCenteredText(GuiGraphics guiGraphics, Component text, int centerX, int centerY, int maxWidth, float maxScale, int color) {
        int textW = this.font.width(text);
        float scale = (textW > 0 && textW * maxScale > maxWidth)
                ? ((float) maxWidth / (float) textW)
                : maxScale;
        guiGraphics.pose().pushPose();
        guiGraphics.pose().translate(centerX, centerY - (4.0f * scale), 0);
        if (scale != 1.0f) {
            guiGraphics.pose().scale(scale, scale, 1.0f);
        }
        guiGraphics.drawCenteredString(this.font, text, 0, 0, color);
        guiGraphics.pose().popPose();
    }

    private void drawPageArrowButton(GuiGraphics guiGraphics, int bx, int by, int bw, String symbol, boolean enabled, boolean hovered) {
        if (enabled) {
            int body = hovered ? 0xFF3A414C : 0xFF282D35;
            int light = hovered ? 0xFF677182 : 0xFF474E5A;
            drawBevelPanel(guiGraphics, bx, by, bw, 18, body, light, 0xFF16181D, 0xFF0E1012);
            int textCol = hovered ? 0xFFFFFFFF : 0xFFD0D8E2;
            guiGraphics.drawCenteredString(this.font, symbol, bx + bw / 2, by + 5, textCol);
        } else {
            drawRecessedBox(guiGraphics, bx, by, bw, 18, 0xFF1D2025);
            guiGraphics.drawCenteredString(this.font, symbol, bx + bw / 2, by + 5, VisionGuiTheme.TEXT_DISABLED);
        }
    }

    private static void drawSlotBox(GuiGraphics guiGraphics, int x, int y) {
        VisionGuiTheme.drawBeveledPanel(guiGraphics, x, y, 18, 18, VisionGuiTheme.BG_SLOT, VisionGuiTheme.BEVEL_SHADOW, VisionGuiTheme.BEVEL_LIGHT);
    }

    private static void drawRecessedBox(GuiGraphics guiGraphics, int x, int y, int w, int h, int fill) {
        VisionGuiTheme.drawBeveledPanel(guiGraphics, x, y, w, h, fill, VisionGuiTheme.BEVEL_SHADOW, VisionGuiTheme.BEVEL_LIGHT);
    }

    private static void drawBevelPanel(GuiGraphics guiGraphics, int x, int y, int w, int h, int body, int light, int dark, int outline) {
        VisionGuiTheme.drawBeveledPanel(guiGraphics, x, y, w, h, body, light, dark);
    }
    private final class WorkstationButton extends Button {
        private final boolean isTab;

        private WorkstationButton(int x, int y, int w, int h, Component message, OnPress onPress, boolean isTab) {
            super(x, y, w, h, message, onPress, DEFAULT_NARRATION);
            this.isTab = isTab;
        }

        @Override
        protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
            int bx = this.getX();
            int by = this.getY();
            int bw = this.getWidth();
            int bh = this.getHeight();
            if (this.isTab) {
                // !this.active means this tab is currently selected
                boolean selected = !this.active;
                if (selected) {
                    drawBevelPanel(guiGraphics, bx, by, bw, bh, 0xFF3A404A, 0xFF6B7382, 0xFF1F2329, 0xFF0E1012);
                } else {
                    int body = this.isHovered() ? 0xFF2C313A : 0xFF22262D;
                    int light = this.isHovered() ? 0xFF474E5C : 0xFF343A44;
                    drawBevelPanel(guiGraphics, bx, by, bw, bh, body, light, 0xFF15181C, 0xFF0E1012);
                }
                int textCol = selected ? 0xFFFFFFFF : (this.isHovered() ? 0xFFE0E0E0 : 0xFFA0A0A0);
                drawScaledCenteredText(guiGraphics, this.getMessage(), bx + bw / 2, by + bh / 2, bw - 6, 1.0f, textCol);
            } else {
                if (this.active) {
                    int body = this.isHovered() ? VisionGuiTheme.BG_BUTTON_HOVER : VisionGuiTheme.BG_BUTTON;
                    int light = this.isHovered() ? VisionGuiTheme.ACCENT_OK : VisionGuiTheme.ACCENT_OK;
                    drawBevelPanel(guiGraphics, bx, by, bw, bh, body, light, 0xFF183825, 0xFF0E1012);
                    drawScaledCenteredText(guiGraphics, this.getMessage(), bx + bw / 2, by + bh / 2, bw - 6, 1.0f, VisionGuiTheme.TEXT_PRIMARY);
                } else {
                    drawRecessedBox(guiGraphics, bx, by, bw, bh, 0xFF1F2329);
                    drawScaledCenteredText(guiGraphics, this.getMessage(), bx + bw / 2, by + bh / 2, bw - 6, 1.0f, VisionGuiTheme.TEXT_DISABLED);
                }
            }
        }
    }
}
