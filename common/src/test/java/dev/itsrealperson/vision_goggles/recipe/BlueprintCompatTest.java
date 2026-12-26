package dev.itsrealperson.vision_goggles.recipe;

import dev.itsrealperson.vision_goggles.api.AssemblyMinigameSpec;
import dev.itsrealperson.vision_goggles.api.AssemblyMinigameType;
import dev.itsrealperson.vision_goggles.api.AssemblyRank;
import dev.itsrealperson.vision_goggles.api.VisionGogglesAPI;
import net.minecraft.world.item.Item;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class BlueprintCompatTest {

    @Test
    void legacyFiveArgumentBlueprintConstructorExistsAndSetsDefaults() throws Exception {
        Constructor<StationBlueprints.Blueprint> ctor = StationBlueprints.Blueprint.class.getConstructor(
                String.class,
                Supplier.class,
                String.class,
                List.class,
                boolean.class
        );
        Supplier<Item> dummySupplier = () -> null;
        StationBlueprints.Blueprint bp = ctor.newInstance(
                "addon_legacy_item",
                dummySupplier,
                "gui.addon.cat",
                List.of(),
                false
        );

        assertEquals("addon_legacy_item", bp.id());
        assertEquals(1, bp.resultCount());
        assertNull(bp.minigame());
        assertFalse(bp.isProUpgrade());
    }

    @Test
    void sevenArgumentBlueprintClampsResultCountAndStoresSpec() {
        AssemblyMinigameSpec spec = AssemblyMinigameSpec.of(AssemblyMinigameType.ORDNANCE, 2);
        StationBlueprints.Blueprint bp = new StationBlueprints.Blueprint(
                "addon_ordnance_shell",
                () -> null,
                "gui.addon.ordnance",
                List.of(),
                false,
                0,
                spec
        );

        assertEquals(1, bp.resultCount(), "resultCount must clamp to >= 1");
        assertEquals(spec, bp.minigame());
        assertEquals(AssemblyMinigameType.ORDNANCE, bp.minigame().type());
        assertEquals(2, bp.minigame().requiredCalibrations());
        assertEquals(0, bp.minigame().minSessionTicks());
    }

    @Test
    void assemblyRankLetterAndRankHandlerRegistryWork() {
        assertEquals("C", AssemblyRank.letter(AssemblyRank.C));
        assertEquals("B", AssemblyRank.letter(AssemblyRank.B));
        assertEquals("A", AssemblyRank.letter(AssemblyRank.A));
        assertEquals("S", AssemblyRank.letter(AssemblyRank.S));

        String id = "compat_test_handler_bp";
        assertNull(VisionGogglesAPI.getAssemblyRankHandler(id));
        VisionGogglesAPI.registerAssemblyRankHandler(id, (p, stack, rank) -> {});
        assertNotNull(VisionGogglesAPI.getAssemblyRankHandler(id));

        // Latest registration wins
        var second = (dev.itsrealperson.vision_goggles.api.AssemblyRankHandler) (p, stack, rank) -> {};
        VisionGogglesAPI.registerAssemblyRankHandler(id, second);
        assertSame(second, VisionGogglesAPI.getAssemblyRankHandler(id));
    }
}
