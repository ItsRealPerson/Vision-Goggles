package dev.itsrealperson.vision_goggles.registry;

import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import dev.itsrealperson.vision_goggles.Vision_goggles;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;

public class ModSounds {
    public static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Vision_goggles.MOD_ID, Registries.SOUND_EVENT);

    public static final RegistrySupplier<SoundEvent> VISOR_ON = SOUNDS.register("visor_on",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "visor_on")));

    public static final RegistrySupplier<SoundEvent> VISOR_OFF = SOUNDS.register("visor_off",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "visor_off")));

    public static final RegistrySupplier<SoundEvent> BLIP = SOUNDS.register("blip",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "blip")));

    public static final RegistrySupplier<SoundEvent> SONAR = SOUNDS.register("sonar",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "sonar")));

    public static final RegistrySupplier<SoundEvent> FLASHLIGHT_SWITCH = SOUNDS.register("flashlight_switch",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "flashlight_switch")));

    public static final RegistrySupplier<SoundEvent> FLASHLIGHT_MODE = SOUNDS.register("flashlight_mode",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "flashlight_mode")));

    public static final RegistrySupplier<SoundEvent> MINIGAME_SNAP = SOUNDS.register("minigame.snap",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "minigame.snap")));

    public static final RegistrySupplier<SoundEvent> MINIGAME_SOLDER_SIZZLE = SOUNDS.register("minigame.solder_sizzle",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "minigame.solder_sizzle")));

    public static final RegistrySupplier<SoundEvent> MINIGAME_CALIBRATE_HIT = SOUNDS.register("minigame.calibrate_hit",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "minigame.calibrate_hit")));

    public static final RegistrySupplier<SoundEvent> MINIGAME_RANK_STAMP = SOUNDS.register("minigame.rank_stamp",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "minigame.rank_stamp")));

    public static final RegistrySupplier<SoundEvent> MINIGAME_COUNT_TICK = SOUNDS.register("minigame.count_tick",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "minigame.count_tick")));

    public static final RegistrySupplier<SoundEvent> MINIGAME_REVEAL_STING = SOUNDS.register("minigame.reveal_sting",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "minigame.reveal_sting")));

    public static final RegistrySupplier<SoundEvent> MINIGAME_POUR_TICK = SOUNDS.register("minigame.pour_tick",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "minigame.pour_tick")));

    public static final RegistrySupplier<SoundEvent> MINIGAME_ARC_SPARK = SOUNDS.register("minigame.arc_spark",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "minigame.arc_spark")));

    public static final RegistrySupplier<SoundEvent> MINIGAME_FUSE_CUT = SOUNDS.register("minigame.fuse_cut",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "minigame.fuse_cut")));

    public static final RegistrySupplier<SoundEvent> MINIGAME_FUSE_WRONG = SOUNDS.register("minigame.fuse_wrong",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "minigame.fuse_wrong")));

    public static final RegistrySupplier<SoundEvent> MINIGAME_SCAN_PING = SOUNDS.register("minigame.scan_ping",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "minigame.scan_ping")));

    public static final RegistrySupplier<SoundEvent> MINIGAME_POLISH_RUB = SOUNDS.register("minigame.polish_rub",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "minigame.polish_rub")));

    public static final RegistrySupplier<SoundEvent> MINIGAME_LOCK_ON = SOUNDS.register("minigame.lock_on",
            () -> SoundEvent.createVariableRangeEvent(new ResourceLocation(Vision_goggles.MOD_ID, "minigame.lock_on")));

    public static void register() {
        SOUNDS.register();
    }
}
