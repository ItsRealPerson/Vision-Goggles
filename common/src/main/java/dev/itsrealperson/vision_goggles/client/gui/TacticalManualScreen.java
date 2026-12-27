package dev.itsrealperson.vision_goggles.client.gui;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.itsrealperson.vision_core.client.gui.VisionGuiTheme;
import dev.itsrealperson.vision_goggles.client.GogglesRenderLayer;
import dev.itsrealperson.vision_goggles.item.TacticalFlashlightItem;
import dev.itsrealperson.vision_goggles.item.VisionGogglesItem;
import dev.itsrealperson.vision_goggles.recipe.StationBlueprints;
import dev.itsrealperson.vision_goggles.registry.ModItems;
import dev.itsrealperson.vision_goggles.util.FlashlightMode;
import dev.itsrealperson.vision_goggles.util.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Supplier;

/**
 * Interactive 2-column Tactical Field Manual styled in classic 3D-beveled Minecraft gunmetal
 * ({@link VisionGuiTheme}) with live 3D player preview and real client-side recipe inspection.
 */
public class TacticalManualScreen extends Screen {

    private static final int GUI_W = 384;
    private static final int GUI_H = 236;

    private static final int TAB_GOGGLES = 0;
    private static final int TAB_MODULES = 1;
    private static final int TAB_FLASHLIGHT = 2;
    private static final int TAB_STATION = 3;
    private static final int TAB_TACTICS = 4;

    private static final int LEFT_COL_W = 132;
    private static final int RIGHT_COL_W = 232;
    private static final int ROW_H = 22;

    private enum PreviewKind {
        NONE,
        PLAYER_GOGGLES,
        PLAYER_FLASHLIGHT,
        ITEM_PEDESTAL
    }

    private record Entry(
            Supplier<Item> icon,
            @Nullable Supplier<Item> recipeTarget,
            String titleKey,
            String descKey,
            @Nullable String notesKey,
            PreviewKind preview,
            @Nullable FlashlightMode beamMode
    ) {
        Entry(Supplier<Item> icon,
              @Nullable Supplier<Item> recipeTarget,
              String titleKey,
              String descKey,
              @Nullable String notesKey,
              PreviewKind preview) {
            this(icon, recipeTarget, titleKey, descKey, notesKey, preview, null);
        }
    }

    private record DetailView(
            ItemStack displayStack,
            @Nullable Item recipeTarget,
            Component title,
            Component description,
            @Nullable Component notes,
            PreviewKind preview,
            @Nullable FlashlightMode beamMode
    ) {}

    private record SlotHitbox(int x, int y, int size, ItemStack stack, boolean clickable) {}

    private static final List<Entry> GOGGLES_ENTRIES = List.of(
            new Entry(ModItems.NIGHT_VISION_GOGGLES, ModItems.NIGHT_VISION_GOGGLES,
                    "gui.vision_goggles.manual.goggles.nvg.title", "gui.vision_goggles.manual.goggles.nvg.desc", null, PreviewKind.PLAYER_GOGGLES),
            new Entry(ModItems.THERMAL_GOGGLES, ModItems.THERMAL_GOGGLES,
                    "gui.vision_goggles.manual.goggles.thermal.title", "gui.vision_goggles.manual.goggles.thermal.desc", null, PreviewKind.PLAYER_GOGGLES),
            new Entry(ModItems.HYDRO_GOGGLES, ModItems.HYDRO_GOGGLES,
                    "gui.vision_goggles.manual.goggles.hydro.title", "gui.vision_goggles.manual.goggles.hydro.desc", null, PreviewKind.PLAYER_GOGGLES),
            new Entry(ModItems.BIOMETRIC_GOGGLES, ModItems.BIOMETRIC_GOGGLES,
                    "gui.vision_goggles.manual.goggles.bio.title", "gui.vision_goggles.manual.goggles.bio.desc", null, PreviewKind.PLAYER_GOGGLES),
            new Entry(ModItems.MODULAR_GOGGLES, ModItems.MODULAR_GOGGLES,
                    "gui.vision_goggles.manual.goggles.modular.title", "gui.vision_goggles.manual.goggles.modular.desc", null, PreviewKind.PLAYER_GOGGLES),
            new Entry(ModItems.PRO_MODULAR_GOGGLES, ModItems.PRO_MODULAR_GOGGLES,
                    "gui.vision_goggles.manual.goggles.pro.title", "gui.vision_goggles.manual.goggles.pro.desc", null, PreviewKind.PLAYER_GOGGLES)
    );

    private static final List<Entry> MODULE_ENTRIES = List.of(
            new Entry(ModItems.NVG_MODULE, ModItems.NVG_MODULE,
                    "gui.vision_goggles.manual.mod.nvg.title", "gui.vision_goggles.manual.mod.nvg.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.THERMAL_MODULE, ModItems.THERMAL_MODULE,
                    "gui.vision_goggles.manual.mod.thermal.title", "gui.vision_goggles.manual.mod.thermal.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.BIO_MODULE, ModItems.BIO_MODULE,
                    "gui.vision_goggles.manual.mod.bio.title", "gui.vision_goggles.manual.mod.bio.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.HYDRO_MODULE, ModItems.HYDRO_MODULE,
                    "gui.vision_goggles.manual.mod.hydro.title", "gui.vision_goggles.manual.mod.hydro.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.ZOOM_MODULE, ModItems.ZOOM_MODULE,
                    "gui.vision_goggles.manual.mod.zoom.title", "gui.vision_goggles.manual.mod.zoom.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.SONAR_MODULE, ModItems.SONAR_MODULE,
                    "gui.vision_goggles.manual.mod.sonar.title", "gui.vision_goggles.manual.mod.sonar.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.SOLAR_MODULE, ModItems.SOLAR_MODULE,
                    "gui.vision_goggles.manual.mod.solar.title", "gui.vision_goggles.manual.mod.solar.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.BATTERY_EXPANSION_MODULE, ModItems.BATTERY_EXPANSION_MODULE,
                    "gui.vision_goggles.manual.mod.battery.title", "gui.vision_goggles.manual.mod.battery.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.FLASHLIGHT_MODULE, ModItems.FLASHLIGHT_MODULE,
                    "gui.vision_goggles.manual.mod.flashlight.title", "gui.vision_goggles.manual.mod.flashlight.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.PROGRAMMABLE_MODULE, ModItems.PROGRAMMABLE_MODULE,
                    "gui.vision_goggles.manual.mod.lua.title", "gui.vision_goggles.manual.mod.lua.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.INSTALLATION_SCRIPT, ModItems.INSTALLATION_SCRIPT,
                    "gui.vision_goggles.manual.station.lua.title", "gui.vision_goggles.manual.station.lua.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.NVG_BATTERY, ModItems.NVG_BATTERY,
                    "gui.vision_goggles.manual.mod.nvg_battery.title", "gui.vision_goggles.manual.mod.nvg_battery.desc", null, PreviewKind.ITEM_PEDESTAL)
    );

    private static final List<Entry> FLASHLIGHT_ENTRIES = List.of(
            new Entry(ModItems.TACTICAL_FLASHLIGHT, ModItems.TACTICAL_FLASHLIGHT,
                    "gui.vision_goggles.manual.flash.item.title", "gui.vision_goggles.manual.flash.item.desc", null, PreviewKind.PLAYER_FLASHLIGHT),
            new Entry(ModItems.FLASHLIGHT_MODULE, ModItems.FLASHLIGHT_MODULE,
                    "gui.vision_goggles.manual.mod.flashlight.title", "gui.vision_goggles.manual.mod.flashlight.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.TACTICAL_FLASHLIGHT, null,
                    "gui.vision_goggles.manual.flash.focused.title", "gui.vision_goggles.manual.flash.focused.desc",
                    "gui.vision_goggles.manual.flash.focused.notes", PreviewKind.PLAYER_FLASHLIGHT, FlashlightMode.FOCUSED),
            new Entry(ModItems.TACTICAL_FLASHLIGHT, null,
                    "gui.vision_goggles.manual.flash.wide.title", "gui.vision_goggles.manual.flash.wide.desc",
                    "gui.vision_goggles.manual.flash.wide.notes", PreviewKind.PLAYER_FLASHLIGHT, FlashlightMode.WIDE),
            new Entry(ModItems.TACTICAL_FLASHLIGHT, null,
                    "gui.vision_goggles.manual.flash.close.title", "gui.vision_goggles.manual.flash.close.desc",
                    "gui.vision_goggles.manual.flash.close.notes", PreviewKind.PLAYER_FLASHLIGHT, FlashlightMode.CLOSE),
            new Entry(ModItems.TACTICAL_FLASHLIGHT, null,
                    "gui.vision_goggles.manual.flash.strobe.title", "gui.vision_goggles.manual.flash.strobe.desc",
                    "gui.vision_goggles.manual.flash.strobe.notes", PreviewKind.PLAYER_FLASHLIGHT, FlashlightMode.STROBE)
    );

    private static final List<Entry> STATION_ENTRIES = List.of(
            new Entry(ModItems.MODIFICATION_STATION, ModItems.MODIFICATION_STATION,
                    "gui.vision_goggles.manual.station.assemble.title", "gui.vision_goggles.manual.station.assemble.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.TACTICAL_PROCESSOR, null,
                    "gui.vision_goggles.manual.station.minigames.title", "gui.vision_goggles.manual.station.minigames.desc",
                    "gui.vision_goggles.manual.station.minigames.notes", PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.ELECTRICAL_PARTS, ModItems.ELECTRICAL_PARTS,
                    "gui.vision_goggles.manual.station.repair.title", "gui.vision_goggles.manual.station.repair.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.TACTICAL_FRAME, ModItems.TACTICAL_FRAME,
                    "gui.vision_goggles.manual.comp.frame.title", "gui.vision_goggles.manual.comp.frame.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.OPTICAL_LENS, ModItems.OPTICAL_LENS,
                    "gui.vision_goggles.manual.comp.lens.title", "gui.vision_goggles.manual.comp.lens.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.THERMAL_CORE, ModItems.THERMAL_CORE,
                    "gui.vision_goggles.manual.comp.thermal_core.title", "gui.vision_goggles.manual.comp.thermal_core.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.LIFESIGN_SENSOR, ModItems.LIFESIGN_SENSOR,
                    "gui.vision_goggles.manual.comp.lifesign.title", "gui.vision_goggles.manual.comp.lifesign.desc", null, PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.FLASHLIGHT_BODY, ModItems.FLASHLIGHT_BODY,
                    "gui.vision_goggles.manual.comp.flash_body.title", "gui.vision_goggles.manual.comp.flash_body.desc", null, PreviewKind.ITEM_PEDESTAL)
    );

    private static final List<Entry> TACTICS_ENTRIES = List.of(
            new Entry(() -> Items.COMPASS, null,
                    "gui.vision_goggles.manual.tactics.pings.title", "gui.vision_goggles.manual.tactics.pings.desc",
                    "gui.vision_goggles.manual.tactics.pings.notes", PreviewKind.ITEM_PEDESTAL),
            new Entry(() -> Items.BELL, null,
                    "gui.vision_goggles.manual.tactics.squads.title", "gui.vision_goggles.manual.tactics.squads.desc",
                    "gui.vision_goggles.manual.tactics.squads.notes", PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.MODULAR_GOGGLES, null,
                    "gui.vision_goggles.manual.tactics.radial.title", "gui.vision_goggles.manual.tactics.radial.desc",
                    "gui.vision_goggles.manual.tactics.radial.notes", PreviewKind.PLAYER_GOGGLES),
            new Entry(ModItems.PROGRAMMABLE_MODULE, null,
                    "gui.vision_goggles.manual.tactics.lua.title", "gui.vision_goggles.manual.tactics.lua.desc",
                    "gui.vision_goggles.manual.tactics.lua.notes", PreviewKind.ITEM_PEDESTAL),
            new Entry(ModItems.NVG_BATTERY, null,
                    "gui.vision_goggles.manual.station.controls.title", "gui.vision_goggles.manual.station.controls.desc",
                    "gui.vision_goggles.manual.tactics.controls.notes", PreviewKind.ITEM_PEDESTAL)
    );

    private int leftPos;
    private int topPos;

    private int activeTab = TAB_GOGGLES;
    private int selectedIndex = 0;
    private int listScroll = 0;
    private int descScroll = 0;

    private DetailView currentView;
    private final Deque<DetailView> history = new ArrayDeque<>();
    private final List<SlotHitbox> recipeSlots = new ArrayList<>();

    private static final Component FIELD_NOTES_HEADER = Component.translatable("gui.vision_goggles.manual.field_notes");
    private static final Component BEAM_TEST_TITLE = Component.translatable("gui.vision_goggles.manual.beam_test.title");
    private static final Component BEAM_TEST_ON = Component.translatable("gui.vision_goggles.manual.beam_test.on");
    private static final Component BEAM_TEST_OFF = Component.translatable("gui.vision_goggles.manual.beam_test.off");
    private static final Component BEAM_TEST_HINT = Component.translatable("gui.vision_goggles.manual.beam_test.hint");
    private static final String[] BEAM_DIST_LABELS = {"10m", "20m", "30m", "40m", "50m"};
    private static final String BEAM_STROBE_MARK = "24m";

    private float previewYaw = -22.0f;
    private boolean draggingPreview = false;
    private double lastDragX = 0.0;

    private boolean beamTestEnabled = true;
    private float beamAimAngle = 0.0f;
    private boolean beamBoxVisible = false;
    private int beamBoxX;
    private int beamBoxY;
    private int beamBoxW;
    private int beamBoxH;

    private ManualButton btnBack;
    private final List<TabButton> tabButtons = new ArrayList<>();

    public TacticalManualScreen() {
        super(Component.translatable("item.vision_goggles.tactical_manual"));
    }

    public static void open() {
        Minecraft.getInstance().setScreen(new TacticalManualScreen());
    }

    @Override
    protected void init() {
        this.leftPos = (this.width - GUI_W) / 2;
        this.topPos = (this.height - GUI_H) / 2;

        int x = this.leftPos;
        int y = this.topPos;

        this.tabButtons.clear();
        String[] tabKeys = {
                "gui.vision_goggles.manual.tab.goggles",
                "gui.vision_goggles.manual.tab.modules",
                "gui.vision_goggles.manual.tab.flashlight",
                "gui.vision_goggles.manual.tab.station",
                "gui.vision_goggles.manual.tab.tactics"
        };
        int tabW = 72;
        int tabGap = 2;
        for (int i = 0; i < tabKeys.length; i++) {
            final int tabIdx = i;
            TabButton tb = new TabButton(
                    x + 8 + i * (tabW + tabGap), y + 20, tabW, 15,
                    Component.translatable(tabKeys[i]),
                    b -> selectTab(tabIdx),
                    () -> this.activeTab == tabIdx
            );
            this.tabButtons.add(this.addRenderableWidget(tb));
        }

        // Compact close button in top-right header
        this.addRenderableWidget(new ManualButton(
                x + GUI_W - 22, y + 4, 14, 13,
                Component.literal("x"),
                b -> this.onClose()
        ));

        // Back button inside right detail header
        int rightColX = x + 144;
        this.btnBack = this.addRenderableWidget(new ManualButton(
                rightColX + 6, y + 42, 18, 13,
                Component.literal("\u2190"),
                b -> navigateBack()
        ));

        if (this.currentView == null) {
            selectEntry(0);
        } else {
            updateBackButton();
        }
    }

    private List<Entry> getTabEntries() {
        return switch (activeTab) {
            case TAB_MODULES -> MODULE_ENTRIES;
            case TAB_FLASHLIGHT -> FLASHLIGHT_ENTRIES;
            case TAB_STATION -> STATION_ENTRIES;
            case TAB_TACTICS -> TACTICS_ENTRIES;
            default -> GOGGLES_ENTRIES;
        };
    }

    private void selectTab(int tab) {
        if (this.activeTab == tab && this.history.isEmpty()) {
            return;
        }
        this.activeTab = tab;
        this.listScroll = 0;
        this.history.clear();
        selectEntry(0);
    }

    private void selectEntry(int index) {
        List<Entry> list = getTabEntries();
        if (list.isEmpty()) return;
        this.selectedIndex = Mth.clamp(index, 0, list.size() - 1);
        Entry e = list.get(this.selectedIndex);
        this.history.clear();
        this.descScroll = 0;
        this.beamTestEnabled = true;
        this.beamAimAngle = 0.0f;
        this.currentView = new DetailView(
                new ItemStack(e.icon().get()),
                e.recipeTarget() != null ? e.recipeTarget().get() : null,
                Component.translatable(e.titleKey()),
                Component.translatable(e.descKey()),
                e.notesKey() != null ? Component.translatable(e.notesKey()) : null,
                e.preview(),
                e.beamMode()
        );
        updateBackButton();
    }

    private void navigateToIngredient(ItemStack stack) {
        if (stack.isEmpty()) return;
        Item item = stack.getItem();
        if (!hasAnyRecipe(item)) return;

        if (this.currentView != null) {
            this.history.push(this.currentView);
        }
        this.descScroll = 0;

        PreviewKind kind = PreviewKind.ITEM_PEDESTAL;
        if (item instanceof VisionGogglesItem) {
            kind = PreviewKind.PLAYER_GOGGLES;
        } else if (item instanceof TacticalFlashlightItem) {
            kind = PreviewKind.PLAYER_FLASHLIGHT;
        }

        // Reuse manual entry description if this item exists in any tab
        Entry known = findEntryByItem(item);
        Component title = known != null ? Component.translatable(known.titleKey()) : stack.getHoverName();
        Component desc = known != null
                ? Component.translatable(known.descKey())
                : Component.translatable("gui.vision_goggles.manual.ingredient.desc", stack.getHoverName());

        this.currentView = new DetailView(
                new ItemStack(item),
                item,
                title,
                desc,
                null,
                kind,
                null
        );
        updateBackButton();
    }

    private void navigateBack() {
        if (!this.history.isEmpty()) {
            this.currentView = this.history.pop();
            this.descScroll = 0;
            updateBackButton();
        }
    }

    private void updateBackButton() {
        if (this.btnBack != null) {
            this.btnBack.visible = !this.history.isEmpty();
            this.btnBack.active = !this.history.isEmpty();
        }
    }

    @Nullable
    private Entry findEntryByItem(Item item) {
        for (List<Entry> list : List.of(GOGGLES_ENTRIES, MODULE_ENTRIES, FLASHLIGHT_ENTRIES, STATION_ENTRIES)) {
            for (Entry e : list) {
                if (e.recipeTarget() != null && e.recipeTarget().get() == item) {
                    return e;
                }
            }
        }
        return null;
    }

    @Nullable
    private StationBlueprints.Blueprint findBlueprint(Item item) {
        for (StationBlueprints.Blueprint bp : StationBlueprints.getAll()) {
            if (bp.result().get() == item) {
                return bp;
            }
        }
        return null;
    }

    @Nullable
    private CraftingRecipe findCraftingRecipe(Item item) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return null;
        var regAccess = mc.level.registryAccess();
        for (CraftingRecipe recipe : mc.level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING)) {
            ItemStack result = recipe.getResultItem(regAccess);
            if (!result.isEmpty() && result.is(item)) {
                return recipe;
            }
        }
        return null;
    }

    private boolean hasAnyRecipe(Item item) {
        return findBlueprint(item) != null || findCraftingRecipe(item) != null;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);

        int x = this.leftPos;
        int y = this.topPos;

        // Main 3D-beveled Minecraft gunmetal panel
        VisionGuiTheme.drawBeveledPanel(g, x, y, GUI_W, GUI_H);

        // Header title
        g.drawString(this.font, Component.translatable("item.vision_goggles.tactical_manual"),
                x + 10, y + 6, VisionGuiTheme.TEXT_PRIMARY, true);

        // Two-column layout
        int bodyY = y + 38;
        int bodyH = GUI_H - 46;
        int leftColX = x + 8;
        int rightColX = x + 144;

        renderIndexColumn(g, leftColX, bodyY, LEFT_COL_W, bodyH, mouseX, mouseY);
        renderDetailColumn(g, rightColX, bodyY, RIGHT_COL_W, bodyH, mouseX, mouseY, partialTick);

        super.render(g, mouseX, mouseY, partialTick);

        // Vanilla item tooltips on top of everything
        for (SlotHitbox hb : this.recipeSlots) {
            if (!hb.stack().isEmpty() && mouseX >= hb.x() && mouseX < hb.x() + hb.size()
                    && mouseY >= hb.y() && mouseY < hb.y() + hb.size()) {
                g.renderTooltip(this.font, hb.stack(), mouseX, mouseY);
                break;
            }
        }
    }

    private void renderIndexColumn(GuiGraphics g, int colX, int colY, int colW, int colH, int mouseX, int mouseY) {
        VisionGuiTheme.drawRecessedBox(g, colX, colY, colW, colH);

        List<Entry> entries = getTabEntries();
        int innerX = colX + 3;
        int innerY = colY + 3;
        int innerW = colW - 6;
        int innerH = colH - 6;

        int totalH = entries.size() * ROW_H;
        int maxScroll = Math.max(0, totalH - innerH);
        this.listScroll = Mth.clamp(this.listScroll, 0, maxScroll);
        boolean hasScroll = maxScroll > 0;
        int rowW = hasScroll ? innerW - 5 : innerW;

        g.enableScissor(innerX, innerY, innerX + innerW, innerY + innerH);
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            int ry = innerY + i * ROW_H - this.listScroll;
            if (ry + ROW_H < innerY || ry > innerY + innerH) continue;

            boolean isSelected = (i == this.selectedIndex) && this.history.isEmpty();
            boolean isHovered = mouseX >= innerX && mouseX < innerX + rowW
                    && mouseY >= Math.max(ry, innerY) && mouseY < Math.min(ry + ROW_H - 1, innerY + innerH);

            if (isSelected) {
                VisionGuiTheme.drawBeveledPanel(g, innerX, ry, rowW, ROW_H - 1,
                        VisionGuiTheme.BG_BUTTON_HOVER, VisionGuiTheme.BEVEL_LIGHT, VisionGuiTheme.BEVEL_SHADOW);
            } else if (isHovered) {
                g.fill(innerX, ry, innerX + rowW, ry + ROW_H - 1, VisionGuiTheme.BG_BUTTON);
            } else {
                g.fill(innerX, ry, innerX + rowW, ry + ROW_H - 1, VisionGuiTheme.BG_SLOT);
            }

            if (e.beamMode() != null) {
                renderBeamModeIcon(g, innerX + 4, ry + 3, e.beamMode());
            } else {
                g.renderItem(new ItemStack(e.icon().get()), innerX + 3, ry + 2);
            }

            String label = Component.translatable(e.titleKey()).getString();
            int maxTextW = rowW - 24;
            String clipped = this.font.plainSubstrByWidth(label, maxTextW);
            if (clipped.length() < label.length() && maxTextW > 12) {
                clipped = this.font.plainSubstrByWidth(label, maxTextW - 6) + "..";
            }
            int textColor = isSelected ? VisionGuiTheme.TEXT_PRIMARY : (isHovered ? VisionGuiTheme.TEXT_PRIMARY : VisionGuiTheme.TEXT_MUTED);
            g.drawString(this.font, clipped, innerX + 22, ry + 7, textColor, isSelected);
        }
        g.disableScissor();

        if (hasScroll) {
            int trackX = colX + colW - 6;
            int trackY = innerY;
            int trackH = innerH;
            g.fill(trackX, trackY, trackX + 3, trackY + trackH, VisionGuiTheme.BORDER_OUTER);
            int thumbH = Math.max(16, (int) ((float) innerH * innerH / totalH));
            int thumbY = trackY + (int) ((float) (trackH - thumbH) * this.listScroll / maxScroll);
            g.fill(trackX, thumbY, trackX + 3, thumbY + thumbH, VisionGuiTheme.BEVEL_LIGHT);
        }
    }

    private void renderBeamModeIcon(GuiGraphics g, int x, int y, FlashlightMode mode) {
        // 14x14 recessed pixel-art badge
        g.fill(x, y, x + 14, y + 14, VisionGuiTheme.BORDER_OUTER);
        g.fill(x + 1, y + 1, x + 13, y + 13, 0xFF10151C);

        int lensCol;
        switch (mode) {
            case FOCUSED -> {
                // Long, narrow piercing beam
                g.fill(x + 4, y + 6, x + 13, y + 8, 0xFFEBF4FF);
                g.fill(x + 7, y + 5, x + 13, y + 9, 0x66DCEBFF);
                g.fill(x + 10, y + 5, x + 13, y + 9, 0x44C8E0FF);
                g.fill(x + 4, y + 6, x + 11, y + 8, 0xFFFFFFFF);
                lensCol = 0xFFFFFFFF;
            }
            case WIDE -> {
                // Medium-reach, wide flood cone
                g.fill(x + 4, y + 6, x + 5, y + 8, 0xFFFFF8DC);
                g.fill(x + 5, y + 5, x + 6, y + 9, 0xDDFFF3C4);
                g.fill(x + 6, y + 4, x + 8, y + 10, 0xAAFFF0B8);
                g.fill(x + 8, y + 3, x + 10, y + 11, 0x77FFEBA8);
                g.fill(x + 10, y + 2, x + 12, y + 12, 0x44FFE699);
                // Brighter soft inner core
                g.fill(x + 5, y + 6, x + 9, y + 8, 0xEEFFFBE8);
                g.fill(x + 9, y + 5, x + 11, y + 9, 0x66FFF8D8);
                lensCol = 0xFFFFF6D6;
            }
            case CLOSE -> {
                // Short, very wide, high-intensity close burst
                g.fill(x + 4, y + 5, x + 5, y + 9, 0xFFFFF4C8);
                g.fill(x + 5, y + 3, x + 6, y + 11, 0xEEFFEEB0);
                g.fill(x + 6, y + 2, x + 8, y + 12, 0xBBFFE89E);
                g.fill(x + 8, y + 2, x + 9, y + 12, 0x55FFE08A);
                // Intense bright core near emitter
                g.fill(x + 4, y + 6, x + 7, y + 8, 0xFFFFFFFF);
                g.fill(x + 5, y + 4, x + 7, y + 10, 0xCCFFF8DC);
                lensCol = 0xFFFFFFFF;
            }
            default -> { // STROBE
                float pulse;
                if (ModConfig.client.minigameFx == 0) {
                    float wave = 0.5f + 0.5f * Mth.sin((float) ((System.nanoTime() * 1e-9) * 3.0 * Math.PI));
                    pulse = 0.45f + 0.55f * wave;
                } else {
                    pulse = 0.28f + 0.72f * FlashlightMode.getStrobeFactor(System.nanoTime());
                }
                int aCore = Mth.clamp((int) (pulse * 255.0f), 40, 255);
                int aRay = Mth.clamp((int) (pulse * 210.0f), 30, 210);
                int aGlow = Mth.clamp((int) (pulse * 120.0f), 20, 120);
                int coreCol = (aCore << 24) | 0xFFFFFF;
                int rayCol = (aRay << 24) | 0xFFF2A6;
                int glowCol = (aGlow << 24) | 0xDCEBFF;

                // Central flash burst + radiating strobe rays
                g.fill(x + 4, y + 5, x + 7, y + 9, glowCol);
                g.fill(x + 4, y + 6, x + 9, y + 8, coreCol);
                g.fill(x + 9, y + 6, x + 12, y + 8, rayCol);
                // Upper & lower diagonal strobe rays
                g.fill(x + 6, y + 4, x + 8, y + 5, rayCol);
                g.fill(x + 8, y + 3, x + 10, y + 4, rayCol);
                g.fill(x + 10, y + 2, x + 12, y + 3, glowCol);
                g.fill(x + 6, y + 9, x + 8, y + 10, rayCol);
                g.fill(x + 8, y + 10, x + 10, y + 11, rayCol);
                g.fill(x + 10, y + 11, x + 12, y + 12, glowCol);
                lensCol = lerpRgb(0x3A414C, 0xFFF6C2, pulse);
            }
        }

        // Dark gunmetal emitter housing on the left
        g.fill(x + 1, y + 5, x + 4, y + 9, 0xFF3A414C);
        g.fill(x + 1, y + 5, x + 4, y + 6, 0xFF6B7482);
        g.fill(x + 3, y + 6, x + 4, y + 8, lensCol);
    }

    private void renderDetailColumn(GuiGraphics g, int colX, int colY, int colW, int colH, int mouseX, int mouseY, float partialTick) {
        VisionGuiTheme.drawRecessedBox(g, colX, colY, colW, colH);
        this.recipeSlots.clear();
        this.beamBoxVisible = false;
        if (this.currentView == null) return;

        int rx = colX + 6;
        int rw = colW - 12;

        // Detail header
        int titleX = this.history.isEmpty() ? rx : rx + 22;
        int maxTitleW = this.history.isEmpty() ? rw : rw - 22;
        String titleStr = this.currentView.title().getString();
        String clippedTitle = this.font.plainSubstrByWidth(titleStr, maxTitleW);
        if (clippedTitle.length() < titleStr.length()) {
            clippedTitle = this.font.plainSubstrByWidth(titleStr, maxTitleW - 6) + "..";
        }
        g.drawString(this.font, clippedTitle, titleX, colY + 7, VisionGuiTheme.TEXT_PRIMARY, true);

        // Neutral 1px divider
        g.fill(rx, colY + 19, rx + rw, colY + 20, VisionGuiTheme.BORDER_OUTER);
        g.fill(rx, colY + 20, rx + rw, colY + 21, VisionGuiTheme.BEVEL_LIGHT);

        // Upper zone: visual preview (left) + full multi-line description (right)
        int upperY = colY + 24;
        int prevW = 74;
        int prevH = 90;
        renderPreviewBox(g, rx, upperY, prevW, prevH, partialTick);

        int descX = rx + prevW + 6;
        int descW = rw - prevW - 6;
        int descH = prevH;
        renderDescriptionBox(g, descX, upperY, descW, descH);

        // Lower zone: real recipe viewer or tactical field notes
        int lowerY = colY + 118;
        int lowerH = colH - 122;
        g.fill(rx, lowerY - 2, rx + rw, lowerY - 1, VisionGuiTheme.BORDER_OUTER);
        renderRecipeOrNotes(g, rx, lowerY + 1, rw, lowerH, mouseX, mouseY);
    }

    private void renderPreviewBox(GuiGraphics g, int px, int py, int pw, int ph, float partialTick) {
        VisionGuiTheme.drawBeveledPanel(g, px, py, pw, ph,
                VisionGuiTheme.BG_SLOT, VisionGuiTheme.BEVEL_SHADOW, VisionGuiTheme.BEVEL_LIGHT);

        if (this.currentView.preview() == PreviewKind.PLAYER_GOGGLES
                || this.currentView.preview() == PreviewKind.PLAYER_FLASHLIGHT) {
            if (!this.draggingPreview) {
                this.previewYaw = (this.previewYaw + partialTick * 0.55f) % 360.0f;
            }
            render3DPlayerPreview(g, px, py, pw, ph, this.currentView.preview(), this.currentView.displayStack());

            // Subtle scaled hint at bottom
            Component hint = Component.translatable("gui.vision_goggles.manual.drag_rotate");
            PoseStack pose = g.pose();
            pose.pushPose();
            float scale = 0.72f;
            pose.translate(px + pw / 2.0f, py + ph - 8, 200);
            pose.scale(scale, scale, 1.0f);
            g.drawCenteredString(this.font, hint, 0, 0, VisionGuiTheme.TEXT_MUTED);
            pose.popPose();
        } else {
            // Clean 2.5x item pedestal
            PoseStack pose = g.pose();
            pose.pushPose();
            pose.translate(px + pw / 2.0f - 20.0f, py + ph / 2.0f - 20.0f, 100);
            pose.scale(2.5f, 2.5f, 1.0f);
            g.renderItem(this.currentView.displayStack(), 0, 0);
            pose.popPose();
        }
    }

    private void render3DPlayerPreview(GuiGraphics g, int px, int py, int pw, int ph, PreviewKind kind, ItemStack stack) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;

        // Save player rotation & held item state
        float savedBody = player.yBodyRot;
        float savedBodyO = player.yBodyRotO;
        float savedY = player.getYRot();
        float savedYO = player.yRotO;
        float savedX = player.getXRot();
        float savedXO = player.xRotO;
        float savedHead = player.yHeadRot;
        float savedHeadO = player.yHeadRotO;

        int selectedSlot = player.getInventory().selected;
        ItemStack savedMainHand = player.getInventory().items.get(selectedSlot);
        boolean swappedHand = false;

        try {
            if (kind == PreviewKind.PLAYER_GOGGLES) {
                ItemStack gogglePreview = (stack.getItem() instanceof VisionGogglesItem)
                        ? stack
                        : new ItemStack(ModItems.MODULAR_GOGGLES.get());
                GogglesRenderLayer.beginPreview(gogglePreview, ItemStack.EMPTY);
            } else {
                ItemStack flashPreview = new ItemStack(ModItems.TACTICAL_FLASHLIGHT.get());
                GogglesRenderLayer.beginPreview(ItemStack.EMPTY, ItemStack.EMPTY);
                player.getInventory().items.set(selectedSlot, flashPreview);
                swappedHand = true;
            }

            float yaw = 180.0f + this.previewYaw;
            player.yBodyRot = yaw;
            player.yBodyRotO = yaw;
            player.setYRot(yaw);
            player.yRotO = yaw;
            player.yHeadRot = yaw;
            player.yHeadRotO = yaw;
            player.setXRot(0.0f);
            player.xRotO = 0.0f;

            Quaternionf poseQ = new Quaternionf().rotateZ((float) Math.PI);
            Quaternionf tiltQ = new Quaternionf().rotateX((float) Math.toRadians(-6.0f));
            poseQ.mul(tiltQ);

            g.enableScissor(px + 2, py + 2, px + pw - 2, py + ph - 11);
            int entityX = px + pw / 2;
            int entityY = py + ph - 13;
            int entityScale = (kind == PreviewKind.PLAYER_GOGGLES) ? 35 : 33;
            InventoryScreen.renderEntityInInventory(g, entityX, entityY, entityScale, poseQ, tiltQ, player);
            g.disableScissor();
        } finally {
            GogglesRenderLayer.endPreview();
            if (swappedHand) {
                player.getInventory().items.set(selectedSlot, savedMainHand);
            }
            player.yBodyRot = savedBody;
            player.yBodyRotO = savedBodyO;
            player.setYRot(savedY);
            player.yRotO = savedYO;
            player.setXRot(savedX);
            player.xRotO = savedXO;
            player.yHeadRot = savedHead;
            player.yHeadRotO = savedHeadO;
        }
    }

    private void renderDescriptionBox(GuiGraphics g, int dx, int dy, int dw, int dh) {
        List<FormattedCharSequence> lines = this.font.split(this.currentView.description(), dw - 5);
        List<FormattedCharSequence> noteLines = (this.currentView.beamMode() != null && this.currentView.notes() != null)
                ? this.font.split(this.currentView.notes(), dw - 5)
                : null;
        int lineH = 10;
        int notesGap = 4;
        int notesHeaderH = 10;
        int totalH = lines.size() * lineH;
        if (noteLines != null && !noteLines.isEmpty()) {
            totalH += notesGap + notesHeaderH + noteLines.size() * lineH;
        }
        int maxScroll = Math.max(0, totalH - dh);
        this.descScroll = Mth.clamp(this.descScroll, 0, maxScroll);

        g.enableScissor(dx, dy, dx + dw, dy + dh);
        int cursorY = dy - this.descScroll;
        for (int i = 0; i < lines.size(); i++) {
            if (cursorY + lineH >= dy && cursorY <= dy + dh) {
                g.drawString(this.font, lines.get(i), dx, cursorY, VisionGuiTheme.TEXT_PRIMARY, false);
            }
            cursorY += lineH;
        }
        if (noteLines != null && !noteLines.isEmpty()) {
            cursorY += notesGap;
            if (cursorY + notesHeaderH >= dy && cursorY <= dy + dh) {
                g.drawString(this.font, FIELD_NOTES_HEADER, dx, cursorY, VisionGuiTheme.TEXT_MUTED, false);
            }
            cursorY += notesHeaderH;
            for (int i = 0; i < noteLines.size(); i++) {
                if (cursorY + lineH >= dy && cursorY <= dy + dh) {
                    g.drawString(this.font, noteLines.get(i), dx, cursorY, VisionGuiTheme.TEXT_PRIMARY, false);
                }
                cursorY += lineH;
            }
        }
        g.disableScissor();

        if (maxScroll > 0) {
            int tx = dx + dw - 3;
            g.fill(tx, dy, tx + 2, dy + dh, VisionGuiTheme.BORDER_OUTER);
            int thumbH = Math.max(12, (int) ((float) dh * dh / totalH));
            int thumbY = dy + (int) ((float) (dh - thumbH) * this.descScroll / maxScroll);
            g.fill(tx, thumbY, tx + 2, thumbY + thumbH, VisionGuiTheme.BEVEL_LIGHT);
        }
    }

    private void renderRecipeOrNotes(GuiGraphics g, int x, int y, int w, int h, int mouseX, int mouseY) {
        if (this.currentView.beamMode() != null) {
            renderBeamPatternTest(g, x, y, w, h, this.currentView.beamMode(), mouseX, mouseY);
            return;
        }

        Item target = this.currentView.recipeTarget();
        StationBlueprints.Blueprint bp = target != null ? findBlueprint(target) : null;
        if (bp != null) {
            renderStationBlueprint(g, x, y, w, bp, mouseX, mouseY);
            return;
        }

        CraftingRecipe crafting = target != null ? findCraftingRecipe(target) : null;
        if (crafting != null) {
            renderCraftingGrid(g, x, y, w, crafting, mouseX, mouseY);
            return;
        }

        // Field notes fallback for Tactics / conceptual entries
        g.drawString(this.font, FIELD_NOTES_HEADER, x, y, VisionGuiTheme.TEXT_MUTED, false);
        Component notes = this.currentView.notes() != null
                ? this.currentView.notes()
                : Component.translatable("gui.vision_goggles.manual.no_recipe");
        List<FormattedCharSequence> lines = this.font.split(notes, w);
        int maxLines = Math.max(1, (h - 12) / 10);
        for (int i = 0; i < Math.min(maxLines, lines.size()); i++) {
            g.drawString(this.font, lines.get(i), x, y + 12 + i * 10, VisionGuiTheme.TEXT_PRIMARY, false);
        }
    }

    private void renderBeamPatternTest(GuiGraphics g, int x, int y, int w, int h, FlashlightMode mode, int mouseX, int mouseY) {
        // Header row: title + ON/OFF badge + subtle interaction hint
        g.drawString(this.font, BEAM_TEST_TITLE, x, y, VisionGuiTheme.TEXT_MUTED, false);
        int badgeX = x + this.font.width(BEAM_TEST_TITLE) + 5;
        Component statusComp = this.beamTestEnabled ? BEAM_TEST_ON : BEAM_TEST_OFF;
        int statusColor = this.beamTestEnabled ? VisionGuiTheme.ACCENT_OK : VisionGuiTheme.TEXT_DISABLED;
        g.drawString(this.font, statusComp, badgeX, y, statusColor, false);
        drawScaledRightHint(g, BEAM_TEST_HINT, x + w, y + 1);

        // Beveled inset test chamber (~214x58px)
        int bw = Math.min(214, w);
        int bh = Math.min(58, h - 10);
        int bx = x + (w - bw) / 2;
        int by = y + 10;
        this.beamBoxVisible = true;
        this.beamBoxX = bx;
        this.beamBoxY = by;
        this.beamBoxW = bw;
        this.beamBoxH = bh;

        VisionGuiTheme.drawRecessedBox(g, bx, by, bw, bh);

        int ix = bx + 2;
        int iy = by + 2;
        int iw = bw - 4;
        int ih = bh - 4;

        // Dark chamber floor
        g.fill(ix, iy, ix + iw, iy + ih, 0xFF0E1217);

        int emitX = ix + 8;
        int emitY = iy + ih / 2;
        float pxPerMeter = 3.5f;

        // Subtle horizontal grid
        g.fill(ix, emitY, ix + iw, emitY + 1, 0xFF171D26);
        if (emitY - 16 > iy) g.fill(ix, emitY - 16, ix + iw, emitY - 15, 0xFF131820);
        if (emitY + 16 < iy + ih) g.fill(ix, emitY + 16, ix + iw, emitY + 17, 0xFF131820);

        // Vertical distance grid lines at 10m..50m
        for (int i = 0; i < BEAM_DIST_LABELS.length; i++) {
            int meters = (i + 1) * 10;
            int gx = emitX + (int) (meters * pxPerMeter);
            if (gx < ix + iw - 2) {
                g.fill(gx, iy, gx + 1, iy + ih, 0xFF1A212B);
                g.fill(gx, iy + ih - 3, gx + 1, iy + ih, 0xFF3A4454);
            }
        }

        // Subtle 24m Creeper halt / disorientation threshold marker for Tactical Strobe
        if (mode == FlashlightMode.STROBE) {
            int sx24 = emitX + (int) (24.0f * pxPerMeter);
            for (int dy = iy + 1; dy < iy + ih - 8; dy += 5) {
                int segEnd = Math.min(dy + 3, iy + ih - 8);
                g.fill(sx24, dy, sx24 + 1, segEnd, 0x77E5B84B);
            }
            PoseStack pose = g.pose();
            pose.pushPose();
            pose.translate(sx24 + 2.0f, iy + 2.0f, 0.0f);
            pose.scale(0.62f, 0.62f, 1.0f);
            g.drawString(this.font, BEAM_STROBE_MARK, 0, 0, VisionGuiTheme.ACCENT_WARN, false);
            pose.popPose();
        }

        // Smooth cursor aiming inside the chamber
        boolean cursorInside = mouseX >= ix && mouseX < ix + iw && mouseY >= iy && mouseY < iy + ih;
        float targetAngle = 0.0f;
        if (cursorInside) {
            double dx = Math.max(12.0, mouseX - emitX);
            double dy = mouseY - emitY;
            targetAngle = Mth.clamp((float) Math.atan2(dy, dx), -0.38f, 0.38f);
        }
        this.beamAimAngle += (targetAngle - this.beamAimAngle) * 0.25f;
        float tanAim = (float) Math.tan(this.beamAimAngle);

        // Mode-specific beam geometry & color (zero heap allocations)
        float tanOuter;
        float tanInner;
        float outerAlpha;
        float coreAlpha;
        float hotAlpha;
        int beamR;
        int beamG;
        int beamB;
        float targetDistM;
        int targetOffY;
        switch (mode) {
            case FOCUSED -> {
                tanOuter = 0.16f;
                tanInner = 0.075f;
                outerAlpha = 0.34f;
                coreAlpha = 0.56f;
                hotAlpha = 0.45f;
                beamR = 236;
                beamG = 244;
                beamB = 255;
                targetDistM = 38.0f;
                targetOffY = -6;
            }
            case WIDE -> {
                tanOuter = 0.44f;
                tanInner = 0.23f;
                outerAlpha = 0.30f;
                coreAlpha = 0.42f;
                hotAlpha = 0.0f;
                beamR = 255;
                beamG = 246;
                beamB = 224;
                targetDistM = 24.0f;
                targetOffY = -8;
            }
            case CLOSE -> {
                tanOuter = 0.76f;
                tanInner = 0.44f;
                outerAlpha = 0.38f;
                coreAlpha = 0.54f;
                hotAlpha = 0.36f;
                beamR = 255;
                beamG = 242;
                beamB = 212;
                targetDistM = 13.0f;
                targetOffY = -7;
            }
            default -> { // STROBE
                tanOuter = 0.29f;
                tanInner = 0.14f;
                outerAlpha = 0.34f;
                coreAlpha = 0.54f;
                hotAlpha = 0.34f;
                beamR = 232;
                beamG = 245;
                beamB = 255;
                targetDistM = 21.0f;
                targetOffY = -6;
            }
        }

        // Real 10 Hz strobe pulse (soft reduced pulse if minigameFx == 0)
        float pulse = 1.0f;
        if (mode == FlashlightMode.STROBE) {
            if (ModConfig.client.minigameFx == 0) {
                float wave = 0.5f + 0.5f * Mth.sin((float) ((System.nanoTime() * 1e-9) * 3.0 * Math.PI));
                pulse = 0.35f + 0.45f * wave;
            } else {
                pulse = FlashlightMode.getStrobeFactor(System.nanoTime());
            }
        }

        int beamRgb = (beamR << 16) | (beamG << 8) | beamB;

        g.enableScissor(ix, iy, ix + iw, iy + ih);

        // Projected beam cone (2px vertical slices, clipped to chamber)
        if (this.beamTestEnabled && pulse > 0.01f) {
            float rangePx = mode.range * pxPerMeter;
            int maxPx = Math.min(iw - 8, (int) rangePx);
            for (int col = 0; col < maxPx; col += 2) {
                float reach = col + 1.5f;
                float distNorm = reach / rangePx;
                float atten = 1.0f - distNorm * distNorm;
                if (atten <= 0.01f) continue;

                float cy = emitY + tanAim * reach;
                float oh = Math.max(1.5f, (col + 2.0f) * tanOuter);
                float ihf = Math.max(1.0f, (col + 2.0f) * tanInner);

                int cx = emitX + col;
                int aOuter = Mth.clamp((int) (outerAlpha * atten * pulse * 255.0f), 0, 255);
                if (aOuter > 2) {
                    g.fill(cx, (int) (cy - oh), cx + 2, (int) (cy + oh), (aOuter << 24) | beamRgb);
                }
                int aCore = Mth.clamp((int) (coreAlpha * atten * pulse * 255.0f), 0, 255);
                if (aCore > 2) {
                    g.fill(cx, (int) (cy - ihf), cx + 2, (int) (cy + ihf), (aCore << 24) | beamRgb);
                }
                if (hotAlpha > 0.0f) {
                    float hh = Math.max(0.8f, ihf * 0.45f);
                    int aHot = Mth.clamp((int) (hotAlpha * atten * pulse * 255.0f), 0, 255);
                    if (aHot > 2) {
                        g.fill(cx, (int) (cy - hh), cx + 2, (int) (cy + hh), (aHot << 24) | 0xFFFFFF);
                    }
                }
            }
        }

        // Interactive test target block inside the chamber
        int tx = emitX + (int) (targetDistM * pxPerMeter) - 4;
        int ty = emitY + targetOffY - 4;
        float targetLit = 0.0f;
        if (this.beamTestEnabled && pulse > 0.01f && targetDistM <= mode.range) {
            float dxT = (tx + 4) - emitX;
            float beamCyT = emitY + tanAim * dxT;
            float offY = Math.abs((ty + 4) - beamCyT);
            float outerAtT = Math.max(2.0f, dxT * tanOuter);
            float innerAtT = Math.max(1.0f, dxT * tanInner);
            if (offY <= outerAtT + 4.0f) {
                float radial = offY <= innerAtT
                        ? 1.0f
                        : Mth.clamp(1.0f - (offY - innerAtT) / Math.max(1.0f, (outerAtT + 4.0f) - innerAtT), 0.0f, 1.0f);
                float distFactor = 1.0f - (targetDistM / mode.range) * (targetDistM / mode.range) * 0.55f;
                targetLit = Mth.clamp(radial * distFactor * pulse, 0.0f, 1.0f);
            }
        }

        int bodyCol = lerpRgb(0x2A303A, 0xA4B2C0, targetLit);
        int hiCol = lerpRgb(0x424B59, 0xE6EEF5, targetLit);
        int faceCol = lerpRgb(0x363E4B, beamRgb, targetLit);
        g.fill(tx, ty, tx + 8, ty + 8, VisionGuiTheme.BORDER_OUTER);
        g.fill(tx + 1, ty + 1, tx + 7, ty + 7, bodyCol);
        g.fill(tx + 1, ty + 1, tx + 7, ty + 2, hiCol);
        g.fill(tx + 1, ty + 1, tx + 3, ty + 7, faceCol);

        // Distance scale labels (10m..50m) along the bottom edge
        PoseStack pose = g.pose();
        for (int i = 0; i < BEAM_DIST_LABELS.length; i++) {
            int meters = (i + 1) * 10;
            int gx = emitX + (int) (meters * pxPerMeter);
            if (gx + 10 < ix + iw) {
                pose.pushPose();
                pose.translate(gx - 6.0f, iy + ih - 7.5f, 0.0f);
                pose.scale(0.62f, 0.62f, 1.0f);
                g.drawString(this.font, BEAM_DIST_LABELS[i], 0, 0, VisionGuiTheme.TEXT_DISABLED, false);
                pose.popPose();
            }
        }

        // Tactical emitter housing on the left edge
        int ex = ix + 2;
        int ey = emitY - 4;
        g.fill(ex, ey, ex + 6, ey + 8, VisionGuiTheme.BORDER_OUTER);
        g.fill(ex + 1, ey + 1, ex + 5, ey + 7, 0xFF3A414C);
        g.fill(ex + 1, ey + 1, ex + 5, ey + 2, 0xFF6B7482);
        int lensCol = this.beamTestEnabled ? lerpRgb(0x222831, beamRgb, Math.max(0.20f, pulse)) : 0xFF222831;
        g.fill(ex + 5, ey + 1, ex + 7, ey + 7, lensCol);

        g.disableScissor();
    }

    private static int lerpRgb(int c0, int c1, float t) {
        int r0 = (c0 >> 16) & 0xFF;
        int g0 = (c0 >> 8) & 0xFF;
        int b0 = c0 & 0xFF;
        int r1 = (c1 >> 16) & 0xFF;
        int g1 = (c1 >> 8) & 0xFF;
        int b1 = c1 & 0xFF;
        int r = r0 + (int) ((r1 - r0) * t);
        int g = g0 + (int) ((g1 - g0) * t);
        int b = b0 + (int) ((b1 - b0) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private void renderStationBlueprint(GuiGraphics g, int x, int y, int w, StationBlueprints.Blueprint bp, int mouseX, int mouseY) {
        g.drawString(this.font, Component.translatable("gui.vision_goggles.manual.recipe.station"),
                x, y, VisionGuiTheme.ACCENT_WARN, false);
        drawScaledRightHint(g, Component.translatable("gui.vision_goggles.manual.click_ingredient"), x + w, y + 1);

        List<StationBlueprints.IngredientReq> reqs = bp.ingredients();
        int count = reqs.size();
        int cols = count <= 4 ? count : 3;
        int rows = (count + cols - 1) / cols;
        int gridX = x + 4;
        int gridY = y + (rows == 1 ? 22 : 14);

        for (int i = 0; i < count; i++) {
            int c = i % cols;
            int r = i / cols;
            int sx = gridX + c * 20;
            int sy = gridY + r * 20;
            ItemStack reqStack = reqs.get(i).asStack();
            drawRecipeSlot(g, sx, sy, reqStack, true, mouseX, mouseY);
        }

        int arrowX = gridX + cols * 20 + 8;
        int outY = gridY + (rows == 1 ? 0 : 10);
        g.drawCenteredString(this.font, "\u2192", arrowX + 6, outY + 5, VisionGuiTheme.TEXT_MUTED);
        drawRecipeSlot(g, arrowX + 18, outY, bp.createDefaultResult(), false, mouseX, mouseY);
    }

    private void renderCraftingGrid(GuiGraphics g, int x, int y, int w, CraftingRecipe recipe, int mouseX, int mouseY) {
        g.drawString(this.font, Component.translatable("gui.vision_goggles.manual.recipe.crafting"),
                x, y, VisionGuiTheme.TEXT_MUTED, false);
        drawScaledRightHint(g, Component.translatable("gui.vision_goggles.manual.click_ingredient"), x + w, y + 1);

        int gridX = x + 6;
        int gridY = y + 10;

        ItemStack[] grid = new ItemStack[9];
        for (int i = 0; i < 9; i++) grid[i] = ItemStack.EMPTY;

        NonNullList<Ingredient> ings = recipe.getIngredients();
        int cycleTick = (int) (System.currentTimeMillis() / 1000L);

        if (recipe instanceof ShapedRecipe shaped) {
            int rw = shaped.getWidth();
            int rh = shaped.getHeight();
            for (int r = 0; r < rh && r < 3; r++) {
                for (int c = 0; c < rw && c < 3; c++) {
                    int idx = r * rw + c;
                    if (idx < ings.size()) {
                        grid[r * 3 + c] = pickIngredientStack(ings.get(idx), cycleTick);
                    }
                }
            }
        } else {
            for (int i = 0; i < Math.min(9, ings.size()); i++) {
                grid[i] = pickIngredientStack(ings.get(i), cycleTick);
            }
        }

        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 3; c++) {
                int sx = gridX + c * 18;
                int sy = gridY + r * 18;
                drawRecipeSlot(g, sx, sy, grid[r * 3 + c], true, mouseX, mouseY);
            }
        }

        int arrowX = gridX + 3 * 18 + 10;
        int outY = gridY + 18;
        g.drawCenteredString(this.font, "\u2192", arrowX + 6, outY + 5, VisionGuiTheme.TEXT_MUTED);

        Minecraft mc = Minecraft.getInstance();
        ItemStack result = mc.level != null ? recipe.getResultItem(mc.level.registryAccess()) : ItemStack.EMPTY;
        drawRecipeSlot(g, arrowX + 18, outY, result, false, mouseX, mouseY);
    }

    private static ItemStack pickIngredientStack(Ingredient ing, int cycleTick) {
        if (ing == null || ing.isEmpty()) return ItemStack.EMPTY;
        ItemStack[] items = ing.getItems();
        if (items.length == 0) return ItemStack.EMPTY;
        return items[Math.floorMod(cycleTick, items.length)];
    }

    private void drawRecipeSlot(GuiGraphics g, int sx, int sy, ItemStack stack, boolean allowClick, int mouseX, int mouseY) {
        VisionGuiTheme.drawBeveledPanel(g, sx, sy, 18, 18,
                VisionGuiTheme.BG_SLOT, VisionGuiTheme.BEVEL_SHADOW, VisionGuiTheme.BEVEL_LIGHT);
        if (!stack.isEmpty()) {
            g.renderItem(stack, sx + 1, sy + 1);
            g.renderItemDecorations(this.font, stack, sx + 1, sy + 1);
            boolean canNavigate = allowClick && hasAnyRecipe(stack.getItem());
            if (mouseX >= sx && mouseX < sx + 18 && mouseY >= sy && mouseY < sy + 18) {
                g.fill(sx + 1, sy + 1, sx + 17, sy + 17, 0x55FFFFFF);
            }
            this.recipeSlots.add(new SlotHitbox(sx, sy, 18, stack, canNavigate));
        }
    }

    private void drawScaledRightHint(GuiGraphics g, Component text, int rightX, int y) {
        float scale = 0.72f;
        int textW = this.font.width(text);
        PoseStack pose = g.pose();
        pose.pushPose();
        pose.translate(rightX - textW * scale, y, 0);
        pose.scale(scale, scale, 1.0f);
        g.drawString(this.font, text, 0, 0, VisionGuiTheme.TEXT_MUTED, false);
        pose.popPose();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            int bodyY = this.topPos + 38;
            int bodyH = GUI_H - 46;
            int leftColX = this.leftPos + 8;

            // Click on left index column
            if (mouseX >= leftColX + 3 && mouseX < leftColX + LEFT_COL_W - 3
                    && mouseY >= bodyY + 3 && mouseY < bodyY + bodyH - 3) {
                int idx = (int) ((mouseY - (bodyY + 3) + this.listScroll) / ROW_H);
                List<Entry> entries = getTabEntries();
                if (idx >= 0 && idx < entries.size()) {
                    selectEntry(idx);
                    return true;
                }
            }

            // Click inside 3D player preview box to start drag
            int prevX = this.leftPos + 144 + 6;
            int prevY = bodyY + 24;
            if (this.currentView != null
                    && (this.currentView.preview() == PreviewKind.PLAYER_GOGGLES
                    || this.currentView.preview() == PreviewKind.PLAYER_FLASHLIGHT)
                    && mouseX >= prevX && mouseX < prevX + 74
                    && mouseY >= prevY && mouseY < prevY + 90) {
                this.draggingPreview = true;
                this.lastDragX = mouseX;
                return true;
            }

            // Click inside Beam Pattern Test chamber to toggle test emitter ON/OFF
            if (this.beamBoxVisible
                    && mouseX >= this.beamBoxX && mouseX < this.beamBoxX + this.beamBoxW
                    && mouseY >= this.beamBoxY && mouseY < this.beamBoxY + this.beamBoxH) {
                this.beamTestEnabled = !this.beamTestEnabled;
                Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
                return true;
            }

            // Click on recipe ingredient slot to inspect its recipe
            for (SlotHitbox hb : this.recipeSlots) {
                if (hb.clickable() && mouseX >= hb.x() && mouseX < hb.x() + hb.size()
                        && mouseY >= hb.y() && mouseY < hb.y() + hb.size()) {
                    navigateToIngredient(hb.stack());
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.draggingPreview && button == 0) {
            double dx = mouseX - this.lastDragX;
            this.lastDragX = mouseX;
            this.previewYaw = (this.previewYaw + (float) dx * 1.4f) % 360.0f;
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && this.draggingPreview) {
            this.draggingPreview = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        int bodyY = this.topPos + 38;
        int bodyH = GUI_H - 46;
        int leftColX = this.leftPos + 8;
        int rightColX = this.leftPos + 144;

        if (mouseX >= leftColX && mouseX < leftColX + LEFT_COL_W
                && mouseY >= bodyY && mouseY < bodyY + bodyH) {
            this.listScroll -= (int) (delta * 16.0);
            return true;
        }

        if (mouseX >= rightColX && mouseX < rightColX + RIGHT_COL_W
                && mouseY >= bodyY + 24 && mouseY < bodyY + 116) {
            this.descScroll -= (int) (delta * 12.0);
            return true;
        }

        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static class ManualButton extends Button {
        ManualButton(int x, int y, int w, int h, Component msg, OnPress onPress) {
            super(x, y, w, h, msg, onPress, DEFAULT_NARRATION);
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            VisionGuiTheme.drawButton(g, getX(), getY(), getWidth(), getHeight(), this.isHoveredOrFocused(), this.active);
            int col = this.active ? VisionGuiTheme.TEXT_PRIMARY : VisionGuiTheme.TEXT_DISABLED;
            g.drawCenteredString(Minecraft.getInstance().font, this.getMessage(),
                    getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, col);
        }
    }

    private static class TabButton extends Button {
        private final java.util.function.BooleanSupplier isSelected;

        TabButton(int x, int y, int w, int h, Component msg, OnPress onPress, java.util.function.BooleanSupplier isSelected) {
            super(x, y, w, h, msg, onPress, DEFAULT_NARRATION);
            this.isSelected = isSelected;
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            boolean selected = this.isSelected.getAsBoolean();
            int fill = selected ? VisionGuiTheme.BG_PANEL
                    : (this.isHoveredOrFocused() ? VisionGuiTheme.BG_BUTTON_HOVER : VisionGuiTheme.BG_INSET);
            int hi = selected ? VisionGuiTheme.BEVEL_LIGHT : VisionGuiTheme.BEVEL_SHADOW;
            int sh = selected ? VisionGuiTheme.BG_PANEL : VisionGuiTheme.BEVEL_SHADOW;
            VisionGuiTheme.drawBeveledPanel(g, getX(), getY(), getWidth(), getHeight(), fill, hi, sh);
            int col = selected ? VisionGuiTheme.TEXT_PRIMARY : VisionGuiTheme.TEXT_MUTED;
            g.drawCenteredString(Minecraft.getInstance().font, this.getMessage(),
                    getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, col);
        }
    }
}
