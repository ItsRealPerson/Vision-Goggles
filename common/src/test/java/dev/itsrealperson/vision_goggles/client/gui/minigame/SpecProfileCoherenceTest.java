package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_goggles.api.AssemblyMinigameSpec;
import dev.itsrealperson.vision_goggles.api.AssemblyMinigameType;
import dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI;
import dev.itsrealperson.vision_goggles.block.entity.ModificationStationBlockEntity;
import dev.itsrealperson.vision_goggles.recipe.StationBlueprints;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SpecProfileCoherenceTest {

    private static final List<String> BUILTIN_IDS = List.of(
            "night_vision_goggles",
            "thermal_goggles",
            "hydro_goggles",
            "biometric_goggles",
            "modular_goggles",
            "pro_modular_goggles",
            "tactical_flashlight"
    );

    @Test
    void builtInBlueprintSpecsMatchVisualProfilesAndServerCalibrations() {
        var specs = StationBlueprints.getBuiltInSpecs();
        assertEquals(BUILTIN_IDS.size(), specs.size(), "Expected exactly 7 built-in blueprint specs");

        for (String id : BUILTIN_IDS) {
            AssemblyMinigameSpec spec = specs.get(id);
            assertNotNull(spec, "Built-in blueprint must declare an explicit AssemblyMinigameSpec: " + id);

            StationBlueprints.Blueprint syntheticBp = new StationBlueprints.Blueprint(
                    id, () -> null, "cat", List.of(), false, 1, spec);

            GoggleAssemblyMinigame.BlueprintVisualProfile profile = GoggleAssemblyMinigame.getVisualProfile(id);
            assertEquals(profile.type(), spec.type(),
                    "Spec type mismatch for blueprint " + id);
            assertEquals(profile.requiredCalibrations(), spec.requiredCalibrations(),
                    "Spec requiredCalibrations mismatch for blueprint " + id);
            assertEquals(profile.requiredCalibrations(), ModificationStationBlockEntity.resolveRequiredCalibrations(syntheticBp),
                    "Server resolveRequiredCalibrations mismatch for blueprint " + id);
        }
    }

    @Test
    void specOverloadInClientApiRegistersMatchingProfile() {
        String id = "test_ws0_spec_camera";
        AssemblyMinigameSpec spec = AssemblyMinigameSpec.of(AssemblyMinigameType.CAMERA, 2);
        VisionGogglesClientAPI.registerAssemblyMinigameProfile(id, spec, null, null, 0xFF38E4FF);

        GoggleAssemblyMinigame.BlueprintVisualProfile profile = GoggleAssemblyMinigame.getVisualProfile(id);
        assertEquals(AssemblyMinigameType.CAMERA, profile.type());
        assertEquals(2, profile.requiredCalibrations());
        assertEquals(0xFF38E4FF, profile.accentColor());
    }

    @Test
    void newEnumValuesAreAppendedAtEnd() {
        AssemblyMinigameType[] values = AssemblyMinigameType.values();
        assertEquals(AssemblyMinigameType.GOGGLES, values[0]);
        assertEquals(AssemblyMinigameType.FLASHLIGHT, values[1]);
        assertEquals(AssemblyMinigameType.DRONE, values[2]);
        assertEquals(AssemblyMinigameType.DATALINK, values[3]);
        assertEquals(AssemblyMinigameType.ORDNANCE, values[4]);
        assertEquals(AssemblyMinigameType.CAMERA, values[5]);
        assertEquals(AssemblyMinigameType.ANTENNA, values[6]);
    }
}
