package dev.itsrealperson.vision_goggles.client;

import dev.itsrealperson.vision_goggles.item.VisionGogglesItem;
import dev.itsrealperson.vision_goggles.network.NetworkManager;
import dev.itsrealperson.vision_goggles.network.TacticalPingPacket;
import dev.itsrealperson.vision_goggles.util.PlatformMethods;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages client-side 3D multiplayer tactical pings (up to 1 active ping per sender,
 * 10s duration with smooth 2s fade-out).
 */
@Environment(EnvType.CLIENT)
public final class TacticalPingManager {

    public static final long PING_DURATION_MS = 10_000L;
    public static final long FADE_OUT_MS = 2_000L;
    public static final double MAX_RAYCAST_RANGE = 128.0;

    private static final int COLOR_LOCATION_RGB = 0x44EEFF;
    private static final int COLOR_ENTITY_RGB = 0xFFAA33;

    private static final Map<UUID, ActivePing> ACTIVE_PINGS = new ConcurrentHashMap<>();

    private record ActivePing(UUID senderUuid, String senderName,
                              double x, double y, double z,
                              int targetEntityId, String targetLabel,
                              long createdAtMs) {
    }

    private TacticalPingManager() {
    }

    /**
     * Performs a 128m crosshair raycast (living entity or block) and sends a {@link TacticalPingPacket}
     * if the local player has Vision Goggles equipped.
     */
    public static void sendPingFromCrosshair(Minecraft mc) {
        if (mc == null || mc.player == null || mc.level == null) {
            return;
        }
        Player player = mc.player;
        ItemStack goggles = PlatformMethods.getEquippedHelmet(player);
        if (goggles.isEmpty() || !(goggles.getItem() instanceof VisionGogglesItem)) {
            return;
        }

        Vec3 eyePos = player.getEyePosition(1.0f);
        Vec3 look = player.getViewVector(1.0f);
        Vec3 endPos = eyePos.add(look.scale(MAX_RAYCAST_RANGE));
        double maxDist = MAX_RAYCAST_RANGE;

        BlockHitResult blockHit = mc.level.clip(new ClipContext(
                eyePos, endPos, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player
        ));
        if (blockHit.getType() == HitResult.Type.BLOCK) {
            maxDist = eyePos.distanceTo(blockHit.getLocation());
            endPos = blockHit.getLocation();
        }

        AABB searchBox = player.getBoundingBox().expandTowards(look.scale(maxDist)).inflate(1.2);
        EntityHitResult entityHit = ProjectileUtil.getEntityHitResult(
                player, eyePos, endPos, searchBox,
                e -> e != player && e.isAlive() && !e.isSpectator() && !e.isInvisible()
                        && e.isPickable() && e instanceof LivingEntity && !(e instanceof ArmorStand),
                maxDist * maxDist
        );

        if (entityHit != null && entityHit.getEntity() instanceof LivingEntity living) {
            double ex = living.getX();
            double ey = living.getY() + living.getBbHeight() * 0.65;
            double ez = living.getZ();
            NetworkManager.INSTANCE.sendToServer(new TacticalPingPacket(
                    ex, ey, ez, living.getId(), living.getDisplayName().getString()
            ));
        } else if (blockHit.getType() == HitResult.Type.BLOCK) {
            Vec3 loc = blockHit.getLocation();
            NetworkManager.INSTANCE.sendToServer(new TacticalPingPacket(
                    loc.x, loc.y, loc.z, -1, ""
            ));
        }
    }

    public static void onPingReceived(UUID senderUuid, String senderName,
                                      double x, double y, double z,
                                      int targetEntityId, String targetLabel) {
        if (senderUuid == null) {
            return;
        }
        ACTIVE_PINGS.put(senderUuid, new ActivePing(
                senderUuid,
                senderName != null ? senderName : "",
                x, y, z,
                targetEntityId,
                targetLabel != null ? targetLabel : "",
                System.currentTimeMillis()
        ));

        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getSoundManager() != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.75f, 0.28f));
        }
    }

    public static void clear() {
        ACTIVE_PINGS.clear();
    }

    public static float computePingAlpha(long ageMs) {
        if (ageMs < 0L) {
            return 1.0f;
        }
        if (ageMs >= PING_DURATION_MS) {
            return 0.0f;
        }
        long remaining = PING_DURATION_MS - ageMs;
        if (remaining < FADE_OUT_MS) {
            return Mth.clamp((float) remaining / (float) FADE_OUT_MS, 0.0f, 1.0f);
        }
        return 1.0f;
    }

    /**
     * Computes the Euclidean distance in meters (blocks) from the player's vertical body segment
     * {@code [playerFeetY, playerFeetY + playerHeight]} to the 3D ping position, avoiding eye-height
     * (+1.62m) and 3rd-person camera offset inflation on close/ground pings.
     */
    public static int computePingDistanceMeters(double playerX, double playerFeetY, double playerZ,
                                                double playerHeight,
                                                double pingX, double pingY, double pingZ) {
        double dx = pingX - playerX;
        double dz = pingZ - playerZ;
        double clampedY = Mth.clamp(pingY, playerFeetY, playerFeetY + Math.max(0.0, playerHeight));
        double dy = pingY - clampedY;
        return Math.max(0, (int) Math.round(Math.sqrt(dx * dx + dy * dy + dz * dz)));
    }

    public static void render(GuiGraphics gui, float partialTicks) {
        if (ACTIVE_PINGS.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            return;
        }
        ItemStack goggles = PlatformMethods.getEquippedHelmet(mc.player);
        if (goggles.isEmpty() || !(goggles.getItem() instanceof VisionGogglesItem)) {
            return;
        }

        long now = System.currentTimeMillis();
        Vec3 playerPos = mc.player.getPosition(partialTicks);
        double playerHeight = mc.player.getBbHeight();
        Iterator<Map.Entry<UUID, ActivePing>> it = ACTIVE_PINGS.entrySet().iterator();
        while (it.hasNext()) {
            ActivePing ping = it.next().getValue();
            long age = now - ping.createdAtMs();
            float alpha = computePingAlpha(age);
            if (alpha <= 0.01f) {
                it.remove();
                continue;
            }

            double px = ping.x();
            double py = ping.y();
            double pz = ping.z();
            if (ping.targetEntityId() >= 0) {
                Entity tracked = mc.level.getEntity(ping.targetEntityId());
                if (tracked != null && tracked.isAlive()) {
                    Vec3 pos = tracked.getPosition(partialTicks);
                    px = pos.x;
                    py = pos.y + tracked.getBbHeight() * 0.65;
                    pz = pos.z;
                }
            }

            float[] proj = VisionHUDOverlay.projectWorldToGui(mc, px, py, pz, partialTicks);
            if (proj == null || proj[3] < 0.5f) {
                continue;
            }

            int sx = Math.round(proj[0]);
            int sy = Math.round(proj[1]);
            int distMeters = computePingDistanceMeters(
                    playerPos.x, playerPos.y, playerPos.z, playerHeight,
                    px, py, pz
            );

            boolean isEntityPing = ping.targetEntityId() >= 0 || !ping.targetLabel().isEmpty();
            int baseRgb = isEntityPing ? COLOR_ENTITY_RGB : COLOR_LOCATION_RGB;
            int a = Mth.clamp(Math.round(alpha * 235.0f), 0, 255);
            int color = (a << 24) | baseRgb;
            int shadowColor = (Mth.clamp(Math.round(alpha * 150.0f), 0, 255) << 24);

            // Subtle initial pop-in expansion during first 350ms
            int radius = 6;
            if (age < 350L) {
                float t = 1.0f - (age / 350.0f);
                radius += Math.round(t * 4.0f);
            }

            drawDiamond(gui, sx, sy, radius, color, shadowColor);

            // Center dot
            gui.fill(sx - 1, sy - 1, sx + 1, sy + 1, color);

            // Labels: target/sender name above, distance below
            String topLabel = !ping.targetLabel().isEmpty() ? ping.targetLabel() : ping.senderName();
            String distText = distMeters + "m";
            float textScale = 0.70f;

            if (!topLabel.isEmpty()) {
                int labelW = Math.round(mc.font.width(topLabel) * textScale);
                VisionHUDOverlay.drawScaledText(gui, mc, topLabel, sx - labelW / 2, sy - radius - 9, textScale, color);
            }
            int distW = Math.round(mc.font.width(distText) * textScale);
            VisionHUDOverlay.drawScaledText(gui, mc, distText, sx - distW / 2, sy + radius + 3, textScale, color);
        }
    }

    private static void drawDiamond(GuiGraphics gui, int cx, int cy, int r, int color, int shadowColor) {
        for (int i = 0; i <= r; i++) {
            int j = r - i;
            // Outer 1px shadow offset +1,+1 for readability on bright terrain
            gui.fill(cx + i + 1, cy - j + 1, cx + i + 2, cy - j + 2, shadowColor);
            gui.fill(cx + i + 1, cy + j + 1, cx + i + 2, cy + j + 2, shadowColor);
            gui.fill(cx - i + 1, cy - j + 1, cx - i + 2, cy - j + 2, shadowColor);
            gui.fill(cx - i + 1, cy + j + 1, cx - i + 2, cy + j + 2, shadowColor);

            gui.fill(cx + i, cy - j, cx + i + 1, cy - j + 1, color);
            gui.fill(cx + i, cy + j, cx + i + 1, cy + j + 1, color);
            gui.fill(cx - i, cy - j, cx - i + 1, cy - j + 1, color);
            gui.fill(cx - i, cy + j, cx - i + 1, cy + j + 1, color);
        }
    }
}
