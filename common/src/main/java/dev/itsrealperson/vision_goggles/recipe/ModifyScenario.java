package dev.itsrealperson.vision_goggles.recipe;

import dev.itsrealperson.vision_goggles.item.VisionGogglesItem;
import dev.itsrealperson.vision_goggles.registry.ModItems;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * Pure, deterministic classification of interactive modification/repair scenarios
 * for the Modification Station's Modify tab. Shared identically by client and server.
 */
public enum ModifyScenario {
    NONE(0.0f, 0),
    REPAIR_ELECTRICAL(0.35f, 80),
    REPAIR_LENS(0.25f, 100);

    /** Sentinel rank indicating the fast path (no manual minigame bonus applied). */
    public static final byte RANK_NONE = -1;

    private final float baseFraction;
    private final int minModifyTicks;

    ModifyScenario(float baseFraction, int minModifyTicks) {
        this.baseFraction = baseFraction;
        this.minModifyTicks = minModifyTicks;
    }

    /** Base durability repair fraction used by the fast path and Rank C. */
    public float baseFraction() {
        return baseFraction;
    }

    /** Minimum server-side session duration in ticks required to accept a manual minigame rank. */
    public int minModifyTicks() {
        return minModifyTicks;
    }

    /**
     * Computes the durability repair fraction for a scenario and rank.
     * <ul>
     *   <li>{@link #RANK_NONE} (-1) or {@link #NONE}: returns {@link #baseFraction()}.</li>
     *   <li>Rank {@code 0..3} (C..S): returns {@code baseFraction() + 0.05f * rank}.</li>
     * </ul>
     */
    public static float repairFraction(@Nullable ModifyScenario scenario, byte rank) {
        if (scenario == null || scenario == NONE) {
            return 0.0f;
        }
        if (rank == RANK_NONE || rank < 0) {
            return scenario.baseFraction;
        }
        int clamped = Math.min(3, rank);
        return scenario.baseFraction + 0.05f * clamped;
    }

    /**
     * Pure static scenario detector shared by client UI and server session validation.
     */
    public static ModifyScenario detect(@Nullable ItemStack slot0, @Nullable ItemStack slot1, boolean lensRepairEnabled) {
        if (slot0 == null || slot1 == null || slot0.isEmpty() || slot1.isEmpty()) {
            return NONE;
        }
        Item electrical = resolveSupplier(ModItems.ELECTRICAL_PARTS);
        Item opticalLens = lensRepairEnabled ? resolveSupplier(ModItems.OPTICAL_LENS) : null;
        return detect(slot0, slot1, lensRepairEnabled, electrical, opticalLens);
    }

    /**
     * Pure static overload with explicit material item references (also used by headless unit tests).
     */
    public static ModifyScenario detect(
            @Nullable ItemStack slot0,
            @Nullable ItemStack slot1,
            boolean lensRepairEnabled,
            @Nullable Item electricalParts,
            @Nullable Item opticalLens) {
        if (slot0 == null || slot1 == null || slot0.isEmpty() || slot1.isEmpty()) {
            return NONE;
        }
        ItemStack goggles = null;
        ItemStack material = null;
        if (slot0.getItem() instanceof VisionGogglesItem) {
            goggles = slot0;
            material = slot1;
        } else if (slot1.getItem() instanceof VisionGogglesItem) {
            goggles = slot1;
            material = slot0;
        }
        if (goggles == null || !goggles.isDamaged()) {
            return NONE;
        }
        Item matItem = material.getItem();
        if (electricalParts != null && matItem == electricalParts) {
            return REPAIR_ELECTRICAL;
        }
        if (lensRepairEnabled && opticalLens != null && matItem == opticalLens) {
            return REPAIR_LENS;
        }
        return NONE;
    }

    /**
     * Pure boolean scenario classifier for headless tests without Minecraft registries.
     */
    public static ModifyScenario detectFlags(
            boolean hasDamagedGoggles,
            boolean hasElectricalParts,
            boolean hasOpticalLens,
            boolean lensRepairEnabled) {
        if (!hasDamagedGoggles) {
            return NONE;
        }
        if (hasElectricalParts) {
            return REPAIR_ELECTRICAL;
        }
        if (lensRepairEnabled && hasOpticalLens) {
            return REPAIR_LENS;
        }
        return NONE;
    }

    /**
     * Deterministic fingerprint of slots 0 and 1 covering (item, count, damageValue, tag).
     * Any change to either slot invalidates an active manual modify session or rank.
     */
    public static int computeFingerprint(@Nullable ItemStack s0, @Nullable ItemStack s1) {
        int h = 17;
        h = 31 * h + slotFingerprint(s0);
        h = 31 * h + slotFingerprint(s1);
        return h;
    }

    private static int slotFingerprint(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return 0;
        }
        int itemHash = System.identityHashCode(stack.getItem());
        int count = stack.getCount();
        int damage = stack.getDamageValue();
        CompoundTag tag = stack.getTag();
        int tagHash = (tag != null) ? tag.hashCode() : 0;
        return computeSlotFingerprint(itemHash, count, damage, tagHash);
    }

    /**
     * Pure deterministic hash of a single slot's (item, count, damageValue, tag).
     */
    public static int computeSlotFingerprint(int itemHash, int count, int damageValue, int tagHash) {
        int h = 1;
        h = 31 * h + itemHash;
        h = 31 * h + count;
        h = 31 * h + damageValue;
        h = 31 * h + tagHash;
        return h;
    }

    @Nullable
    private static Item resolveSupplier(dev.architectury.registry.registries.RegistrySupplier<Item> supplier) {
        try {
            return supplier != null ? supplier.get() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
