package dev.itsrealperson.vision_core.client.cctv;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link CoreFeedManager} source-level feed deduplication and LRU eviction.
 */
class CoreFeedManagerTest {

    @AfterEach
    void tearDown() {
        CoreFeedManager.clear();
    }

    @Test
    void manyScreensWatchingSameCameraShareSingleFeedWithoutEviction() {
        long cameraKey = 42L;
        for (int i = 0; i < 32; i++) {
            CoreFeedManager.touch(
                    1000L + i, cameraKey, new Vec3(i, 64, 0),
                    100L, CoreFeedManager.LARGE_WIDTH, CoreFeedManager.LARGE_HEIGHT, true
            );
        }
        assertEquals(1, CoreFeedManager.getActiveFeedCount());
        assertEquals(32, CoreFeedManager.getActiveWatcherCount());
    }

    @Test
    void releasingOneOfManyScreensKeepsSharedFeedAliveUntilLastLeaves() {
        long cam = 7L;
        CoreFeedManager.touch(1L, cam, Vec3.ZERO, 10L, CoreFeedManager.WIDTH, CoreFeedManager.HEIGHT, true);
        CoreFeedManager.touch(2L, cam, Vec3.ZERO, 10L, CoreFeedManager.LARGE_WIDTH, CoreFeedManager.LARGE_HEIGHT, true);
        assertEquals(1, CoreFeedManager.getActiveFeedCount());

        CoreFeedManager.release(1L);
        assertEquals(1, CoreFeedManager.getActiveFeedCount());
        assertEquals(1, CoreFeedManager.getActiveWatcherCount());

        CoreFeedManager.release(2L);
        assertEquals(0, CoreFeedManager.getActiveFeedCount());
        assertEquals(0, CoreFeedManager.getActiveWatcherCount());
    }

    @Test
    void distinctCamerasStillRespectMaxFeedsCap() {
        int totalCameras = CoreFeedManager.MAX_FEEDS + 4;
        for (int i = 0; i < totalCameras; i++) {
            CoreFeedManager.touch(
                    2000L + i, 5000L + i, Vec3.ZERO,
                    100L + i, CoreFeedManager.WIDTH, CoreFeedManager.HEIGHT, true
            );
        }
        assertEquals(CoreFeedManager.MAX_FEEDS, CoreFeedManager.getActiveFeedCount());
    }
}
