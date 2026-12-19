package dev.itsrealperson.vision_core.cctv;

import dev.itsrealperson.vision_core.cctv.RemoteSceneCodec.EntityEntry;
import dev.itsrealperson.vision_core.cctv.RemoteSceneCodec.EntityFrame;
import dev.itsrealperson.vision_core.cctv.RemoteSceneCodec.Scene;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link RemoteSceneCodec}: 39×21×39 Deflater scene round-trip, entity snapshots,
 * equipment/animation fields, malformed payload rejection, and sky/daylight helpers.
 */
class RemoteSceneCodecTest {

    private static Scene sample() {
        Scene s = new Scene();
        s.originX = -1000;
        s.originY = 60;
        s.originZ = 2048;
        s.sizeX = RemoteSceneCodec.DEFAULT_SCENE_SIZE_X;
        s.sizeY = RemoteSceneCodec.DEFAULT_SCENE_SIZE_Y;
        s.sizeZ = RemoteSceneCodec.DEFAULT_SCENE_SIZE_Z;
        int total = s.sizeX * s.sizeY * s.sizeZ;
        s.palette = new int[]{0, 1, 9, 35, 8};
        s.cells = new short[total];
        s.light = new byte[total];
        Random r = new Random(7);
        for (int y = 0; y < s.sizeY; y++) {
            for (int z = 0; z < s.sizeZ; z++) {
                for (int x = 0; x < s.sizeX; x++) {
                    int i = s.index(x, y, z);
                    s.cells[i] = (short) (y < 8 ? 1 : (y == 8 ? 2 + r.nextInt(2) : 0));
                    s.light[i] = (byte) (y < 8 ? 0 : 0xF0);
                }
            }
        }
        s.grassColor = 0x79C05A;
        s.foliageColor = 0x59AE30;
        s.waterColor = 0x3F76E4;
        s.dayTime = 13000L;
        s.yaw = 135.0f;
        s.pitch = 12.5f;
        s.camX = -999.5;
        s.camY = 70.5;
        s.camZ = 2048.5;
        return s;
    }

    @Test
    void scene57x29x57RoundTripsAndStaysCompact() {
        Scene s = sample();
        assertEquals(57, s.sizeX);
        assertEquals(29, s.sizeY);
        assertEquals(57, s.sizeZ);

        byte[] data = RemoteSceneCodec.encodeScene(s);
        assertTrue(data.length > 0 && data.length < RemoteSceneCodec.MAX_COMPRESSED_BYTES,
                "compressed size " + data.length);

        Scene d = RemoteSceneCodec.decodeScene(data);
        assertNotNull(d);
        assertArrayEquals(s.palette, d.palette);
        assertArrayEquals(s.cells, d.cells);
        assertArrayEquals(s.light, d.light);
        assertEquals(s.originX, d.originX);
        assertEquals(s.originY, d.originY);
        assertEquals(s.originZ, d.originZ);
        assertEquals(s.sizeX, d.sizeX);
        assertEquals(s.sizeY, d.sizeY);
        assertEquals(s.sizeZ, d.sizeZ);
        assertEquals(s.grassColor, d.grassColor);
        assertEquals(s.foliageColor, d.foliageColor);
        assertEquals(s.waterColor, d.waterColor);
        assertEquals(s.dayTime, d.dayTime);
        assertEquals(s.yaw, d.yaw);
        assertEquals(s.pitch, d.pitch);
        assertEquals(s.camX, d.camX);
        assertEquals(s.camY, d.camY);
        assertEquals(s.camZ, d.camZ);
        assertEquals(s.contentHash(), d.contentHash());
    }

    @Test
    void contentHashIgnoresPoseAndTimeButDetectsBlockChanges() {
        Scene a = sample();
        Scene b = sample();
        b.dayTime = 1L;
        b.yaw = 0.0f;
        b.pitch = 0.0f;
        assertEquals(a.contentHash(), b.contentHash());
        b.cells[100] = 3;
        assertNotEquals(a.contentHash(), b.contentHash());

        Scene shifted = sample();
        shifted.originX += 12;
        assertNotEquals(a.contentHash(), shifted.contentHash());
    }

    @Test
    void malformedPayloadsAreRejected() {
        assertNull(RemoteSceneCodec.decodeScene(null));
        assertNull(RemoteSceneCodec.decodeScene(new byte[]{1, 2, 3}));
        Scene s = sample();
        s.cells[5] = 99; // out-of-range palette index
        assertNull(RemoteSceneCodec.decodeScene(RemoteSceneCodec.encodeScene(s)));
        assertNull(RemoteSceneCodec.decodeEntities(null));
        assertNull(RemoteSceneCodec.decodeEntities(new byte[3]));
    }

    @Test
    void entitiesAndLivingEquipmentRoundTrip() {
        byte[][] fullEquip = new byte[][]{
                new byte[]{1, 10, 20},
                new byte[]{2, 30},
                new byte[]{3, 40, 50, 60},
                RemoteSceneCodec.EMPTY_BYTES,
                new byte[]{5, 70},
                new byte[]{6, 80, 90}
        };
        EntityEntry armedPlayer = new EntityEntry(
                95, 10.5, 64.0, -3.25,
                90.0f, 12.5f, 95.0f,
                0.6f, 1.5f,
                true, false, true,
                111L, 222L,
                "OperatorOne", (byte) 0x7F,
                RemoteSceneCodec.EMPTY_BYTES,
                5, true, true, 0.75f,
                true, true, 3, 0.5f,
                7, true, true,
                fullEquip
        );
        EntityEntry droppedItem = new EntityEntry(
                52, 12.5, 64.25, -4.0,
                0.0f, 0.0f, 0.0f,
                0.25f, 0.25f,
                false, true,
                3L, 4L,
                "", new byte[]{1, 42, 3, 0}
        );
        EntityFrame frame = new EntityFrame(12000L, 12.0f, -5.0f, List.of(armedPlayer, droppedItem));
        byte[] encoded = RemoteSceneCodec.encodeEntities(frame);
        assertTrue(encoded.length > 0 && encoded.length < 300, "entity frame bytes=" + encoded.length);

        EntityFrame decoded = RemoteSceneCodec.decodeEntities(encoded);
        assertNotNull(decoded);
        assertEquals(12000L, decoded.dayTime());
        assertEquals(12.0f, decoded.camYaw());
        assertEquals(-5.0f, decoded.camPitch());
        assertEquals(2, decoded.entities().size());
        assertEquals(armedPlayer, decoded.entities().get(0));
        assertEquals(droppedItem, decoded.entities().get(1));
    }

    @Test
    void skyColorFollowsDaylight() {
        int noon = RemoteSceneCodec.skyColor(6000L);
        int midnight = RemoteSceneCodec.skyColor(18000L);
        assertTrue((noon & 0xFF) > (midnight & 0xFF) + 100);
        assertTrue(RemoteSceneCodec.daylight(6000L) > 0.9f);
        assertTrue(RemoteSceneCodec.daylight(18000L) < 0.1f);
    }
}
