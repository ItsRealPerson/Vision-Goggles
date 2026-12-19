package dev.itsrealperson.vision_core.cctv;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Pure (Minecraft-free) codec for long-range CCTV scene snapshots: a palette of
 * {@code Block.getId(state)} ids, one palette index per cell (e.g. {@code 39×21×39}),
 * one packed light byte ({@code (sky << 4) | block}) per cell, biome tints, and the camera pose.
 * Compressed with {@link Deflater#BEST_SPEED}. Also encodes lightweight, frequently refreshed
 * remote entity snapshots.
 */
public final class RemoteSceneCodec {
    public static final int DEFAULT_SCENE_SIZE_X = 57;
    public static final int DEFAULT_SCENE_SIZE_Y = 29;
    public static final int DEFAULT_SCENE_SIZE_Z = 57;

    public static final int MAX_CELLS = 64 * 64 * 64;
    public static final int MAX_PALETTE = 4096;
    public static final int MAX_ENTITIES = 48;
    public static final int MAX_ITEM_STACK_BYTES = 1024;
    public static final int MAX_PLAYER_NAME_LEN = 32;
    public static final int MAX_COMPRESSED_BYTES = 131_072;
    public static final int EQUIPMENT_SLOT_COUNT = 6;
    public static final byte DEFAULT_PLAYER_MODEL_MASK = 0x7F;
    public static final byte[] EMPTY_BYTES = new byte[0];
    public static final byte[][] EMPTY_EQUIPMENT = new byte[][]{
            EMPTY_BYTES, EMPTY_BYTES, EMPTY_BYTES, EMPTY_BYTES, EMPTY_BYTES, EMPTY_BYTES
    };

    private static final int FLAG_PLAYER = 1;
    private static final int FLAG_ITEM = 2;
    private static final int FLAG_LIVING = 4;
    private static final int FLAG_SPRINTING = 8;
    private static final int FLAG_CROUCHING = 16;
    private static final int FLAG_SWINGING = 32;
    private static final int FLAG_SWING_OFFHAND = 64;
    private static final int FLAG_USING_ITEM = 128;

    private static final int POSE_MASK = 0x0F;
    private static final int HAND_USING_OFFHAND = 0x10;

    private RemoteSceneCodec() {
    }

    /** Immutable-by-convention decoded snapshot. Cell order: {@code (y * sizeZ + z) * sizeX + x}. */
    public static final class Scene {
        public int originX, originY, originZ;
        public int sizeX, sizeY, sizeZ;
        /** Palette of {@code Block.getId(BlockState)} values. Index 0 is always air by convention of the encoder. */
        public int[] palette;
        public short[] cells;
        public byte[] light;
        public int grassColor, foliageColor, waterColor;
        public long dayTime;
        public float yaw, pitch;
        public double camX, camY, camZ;

        public int index(int x, int y, int z) {
            return (y * sizeZ + z) * sizeX + x;
        }

        /** Content hash of the volume (origin + blocks + light + tints); ignores dayTime and camera pose. */
        public int contentHash() {
            int h = Arrays.hashCode(cells);
            h = 31 * h + Arrays.hashCode(light);
            h = 31 * h + Arrays.hashCode(palette);
            h = 31 * h + originX;
            h = 31 * h + originY;
            h = 31 * h + originZ;
            h = 31 * h + grassColor;
            h = 31 * h + foliageColor;
            h = 31 * h + waterColor;
            return h;
        }
    }

    public record EntityEntry(
            int typeId, double x, double y, double z,
            float yRot, float xRot, float yHeadRot,
            float width, float height,
            boolean player, boolean item, boolean living,
            long uuidMost, long uuidLeast,
            String playerName, byte playerModelMask,
            byte[] itemStackBytes,
            int poseOrdinal, boolean sprinting, boolean crouching,
            float walkSpeed,
            boolean swinging, boolean swingOffhand, int swingTime, float attackAnim,
            int hurtTime,
            boolean usingItem, boolean usingOffhand,
            byte[][] equipmentBytes
    ) {
        public EntityEntry {
            playerName = playerName != null ? playerName : "";
            itemStackBytes = itemStackBytes != null ? itemStackBytes : EMPTY_BYTES;
            equipmentBytes = normalizeEquipment(equipmentBytes);
            poseOrdinal = Math.max(0, Math.min(POSE_MASK, poseOrdinal));
            walkSpeed = Float.isFinite(walkSpeed) ? Math.max(0.0f, Math.min(4.0f, walkSpeed)) : 0.0f;
            swingTime = Math.max(0, Math.min(127, swingTime));
            attackAnim = Float.isFinite(attackAnim) ? Math.max(0.0f, Math.min(1.0f, attackAnim)) : 0.0f;
            hurtTime = Math.max(0, Math.min(127, hurtTime));
        }

        public EntityEntry(int typeId, double x, double y, double z,
                           float yRot, float xRot, float yHeadRot,
                           float width, float height, boolean player, boolean item,
                           long uuidMost, long uuidLeast,
                           String playerName, byte[] itemStackBytes) {
            this(typeId, x, y, z, yRot, xRot, yHeadRot, width, height,
                    player, item, !item, uuidMost, uuidLeast,
                    playerName, DEFAULT_PLAYER_MODEL_MASK, itemStackBytes,
                    0, false, false, 0.0f,
                    false, false, 0, 0.0f,
                    0, false, false, EMPTY_EQUIPMENT);
        }

        public EntityEntry(int typeId, double x, double y, double z,
                           float yRot, float xRot, float yHeadRot,
                           float width, float height, boolean player, long uuidMost, long uuidLeast) {
            this(typeId, x, y, z, yRot, xRot, yHeadRot, width, height,
                    player, false, true, uuidMost, uuidLeast,
                    "", DEFAULT_PLAYER_MODEL_MASK, EMPTY_BYTES,
                    0, false, false, 0.0f,
                    false, false, 0, 0.0f,
                    0, false, false, EMPTY_EQUIPMENT);
        }

        private static byte[][] normalizeEquipment(byte[][] raw) {
            if (raw == null || raw.length == 0) {
                return EMPTY_EQUIPMENT;
            }
            boolean any = false;
            for (int i = 0; i < Math.min(raw.length, EQUIPMENT_SLOT_COUNT); i++) {
                if (raw[i] != null && raw[i].length > 0) {
                    any = true;
                    break;
                }
            }
            if (!any) {
                return EMPTY_EQUIPMENT;
            }
            byte[][] out = new byte[EQUIPMENT_SLOT_COUNT][];
            for (int i = 0; i < EQUIPMENT_SLOT_COUNT; i++) {
                byte[] slot = (i < raw.length && raw[i] != null && raw[i].length > 0) ? raw[i] : EMPTY_BYTES;
                out[i] = slot;
            }
            return out;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof EntityEntry o)) return false;
            return typeId == o.typeId
                    && Double.compare(x, o.x) == 0
                    && Double.compare(y, o.y) == 0
                    && Double.compare(z, o.z) == 0
                    && Float.compare(yRot, o.yRot) == 0
                    && Float.compare(xRot, o.xRot) == 0
                    && Float.compare(yHeadRot, o.yHeadRot) == 0
                    && Float.compare(width, o.width) == 0
                    && Float.compare(height, o.height) == 0
                    && player == o.player
                    && item == o.item
                    && living == o.living
                    && uuidMost == o.uuidMost
                    && uuidLeast == o.uuidLeast
                    && java.util.Objects.equals(playerName, o.playerName)
                    && playerModelMask == o.playerModelMask
                    && Arrays.equals(itemStackBytes, o.itemStackBytes)
                    && poseOrdinal == o.poseOrdinal
                    && sprinting == o.sprinting
                    && crouching == o.crouching
                    && Float.compare(walkSpeed, o.walkSpeed) == 0
                    && swinging == o.swinging
                    && swingOffhand == o.swingOffhand
                    && swingTime == o.swingTime
                    && Float.compare(attackAnim, o.attackAnim) == 0
                    && hurtTime == o.hurtTime
                    && usingItem == o.usingItem
                    && usingOffhand == o.usingOffhand
                    && Arrays.deepEquals(equipmentBytes, o.equipmentBytes);
        }

        @Override
        public int hashCode() {
            int result = java.util.Objects.hash(
                    typeId, x, y, z, yRot, xRot, yHeadRot, width, height,
                    player, item, living, uuidMost, uuidLeast, playerName, playerModelMask,
                    poseOrdinal, sprinting, crouching, walkSpeed,
                    swinging, swingOffhand, swingTime, attackAnim,
                    hurtTime, usingItem, usingOffhand
            );
            result = 31 * result + Arrays.hashCode(itemStackBytes);
            return 31 * result + Arrays.deepHashCode(equipmentBytes);
        }
    }

    public record EntityFrame(long dayTime, float camYaw, float camPitch, List<EntityEntry> entities) {
    }

    public static byte[] encodeScene(Scene s) {
        if (s == null || s.palette == null || s.cells == null || s.light == null) {
            return EMPTY_BYTES;
        }
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(s.cells.length / 2 + 256);
            Deflater deflater = new Deflater(Deflater.BEST_SPEED);
            try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(bos, deflater))) {
                out.writeInt(s.originX);
                out.writeInt(s.originY);
                out.writeInt(s.originZ);
                out.writeByte(s.sizeX);
                out.writeByte(s.sizeY);
                out.writeByte(s.sizeZ);
                out.writeShort(s.palette.length);
                for (int id : s.palette) {
                    out.writeInt(id);
                }
                for (short c : s.cells) {
                    out.writeShort(c);
                }
                out.write(s.light);
                out.writeInt(s.grassColor);
                out.writeInt(s.foliageColor);
                out.writeInt(s.waterColor);
                out.writeLong(s.dayTime);
                out.writeFloat(s.yaw);
                out.writeFloat(s.pitch);
                out.writeDouble(s.camX);
                out.writeDouble(s.camY);
                out.writeDouble(s.camZ);
            } finally {
                deflater.end();
            }
            return bos.toByteArray();
        } catch (IOException e) {
            return EMPTY_BYTES;
        }
    }

    /** Returns {@code null} when the payload is malformed or exceeds sanity limits. */
    public static Scene decodeScene(byte[] data) {
        if (data == null || data.length == 0) {
            return null;
        }
        try (DataInputStream in = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(data)))) {
            Scene s = new Scene();
            s.originX = in.readInt();
            s.originY = in.readInt();
            s.originZ = in.readInt();
            s.sizeX = in.readUnsignedByte();
            s.sizeY = in.readUnsignedByte();
            s.sizeZ = in.readUnsignedByte();
            int total = s.sizeX * s.sizeY * s.sizeZ;
            if (total <= 0 || total > MAX_CELLS) {
                return null;
            }
            int paletteSize = in.readUnsignedShort();
            if (paletteSize <= 0 || paletteSize > MAX_PALETTE) {
                return null;
            }
            s.palette = new int[paletteSize];
            for (int i = 0; i < paletteSize; i++) {
                s.palette[i] = in.readInt();
            }
            s.cells = new short[total];
            for (int i = 0; i < total; i++) {
                short c = in.readShort();
                if (c < 0 || c >= paletteSize) {
                    return null;
                }
                s.cells[i] = c;
            }
            s.light = new byte[total];
            in.readFully(s.light);
            s.grassColor = in.readInt();
            s.foliageColor = in.readInt();
            s.waterColor = in.readInt();
            s.dayTime = in.readLong();
            s.yaw = in.readFloat();
            s.pitch = in.readFloat();
            s.camX = in.readDouble();
            s.camY = in.readDouble();
            s.camZ = in.readDouble();
            return s;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    public static byte[] encodeEntities(EntityFrame frame) {
        if (frame == null || frame.entities() == null) {
            return EMPTY_BYTES;
        }
        List<EntityEntry> list = frame.entities();
        int n = Math.min(list.size(), MAX_ENTITIES);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(24 + n * 56);
            DataOutputStream out = new DataOutputStream(bos);
            out.writeLong(frame.dayTime());
            out.writeFloat(frame.camYaw());
            out.writeFloat(frame.camPitch());
            out.writeByte(n);
            for (int i = 0; i < n; i++) {
                EntityEntry e = list.get(i);
                out.writeShort(e.typeId());
                out.writeFloat((float) e.x());
                out.writeFloat((float) e.y());
                out.writeFloat((float) e.z());
                out.writeFloat(e.yRot());
                out.writeFloat(e.xRot());
                out.writeFloat(e.yHeadRot());
                out.writeFloat(e.width());
                out.writeFloat(e.height());
                int flags = (e.player() ? FLAG_PLAYER : 0)
                        | (e.item() ? FLAG_ITEM : 0)
                        | (e.living() ? FLAG_LIVING : 0)
                        | (e.sprinting() ? FLAG_SPRINTING : 0)
                        | (e.crouching() ? FLAG_CROUCHING : 0)
                        | (e.swinging() ? FLAG_SWINGING : 0)
                        | (e.swingOffhand() ? FLAG_SWING_OFFHAND : 0)
                        | (e.usingItem() ? FLAG_USING_ITEM : 0);
                out.writeByte(flags);
                out.writeLong(e.uuidMost());
                out.writeLong(e.uuidLeast());
                if (e.player()) {
                    String name = e.playerName() != null ? e.playerName() : "";
                    if (name.length() > MAX_PLAYER_NAME_LEN) {
                        name = name.substring(0, MAX_PLAYER_NAME_LEN);
                    }
                    out.writeUTF(name);
                    out.writeByte(e.playerModelMask());
                }
                if (e.item()) {
                    byte[] stackBytes = e.itemStackBytes() != null ? e.itemStackBytes() : EMPTY_BYTES;
                    int len = Math.min(stackBytes.length, MAX_ITEM_STACK_BYTES);
                    out.writeShort(len);
                    if (len > 0) {
                        out.write(stackBytes, 0, len);
                    }
                }
                if (e.living()) {
                    int poseAndHand = (e.poseOrdinal() & POSE_MASK) | (e.usingOffhand() ? HAND_USING_OFFHAND : 0);
                    out.writeByte(poseAndHand);
                    out.writeFloat(e.walkSpeed());
                    out.writeFloat(e.attackAnim());
                    out.writeByte(e.swingTime());
                    out.writeByte(e.hurtTime());
                    byte[][] equip = e.equipmentBytes();
                    int equipMask = 0;
                    for (int s = 0; s < EQUIPMENT_SLOT_COUNT; s++) {
                        if (equip[s] != null && equip[s].length > 0) {
                            equipMask |= (1 << s);
                        }
                    }
                    out.writeByte(equipMask);
                    for (int s = 0; s < EQUIPMENT_SLOT_COUNT; s++) {
                        if ((equipMask & (1 << s)) != 0) {
                            byte[] slotBytes = equip[s];
                            int len = Math.min(slotBytes.length, MAX_ITEM_STACK_BYTES);
                            out.writeShort(len);
                            if (len > 0) {
                                out.write(slotBytes, 0, len);
                            }
                        }
                    }
                }
            }
            out.flush();
            return bos.toByteArray();
        } catch (IOException ex) {
            return EMPTY_BYTES;
        }
    }

    public static EntityFrame decodeEntities(byte[] data) {
        if (data == null || data.length < 17) {
            return null;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            long dayTime = in.readLong();
            float yaw = in.readFloat();
            float pitch = in.readFloat();
            int n = in.readUnsignedByte();
            if (n > MAX_ENTITIES) {
                return null;
            }
            List<EntityEntry> list = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                int typeId = in.readUnsignedShort();
                float ex = in.readFloat();
                float ey = in.readFloat();
                float ez = in.readFloat();
                float yRot = in.readFloat();
                float xRot = in.readFloat();
                float yHeadRot = in.readFloat();
                float width = in.readFloat();
                float height = in.readFloat();
                int flags = in.readUnsignedByte();
                boolean isPlayer = (flags & FLAG_PLAYER) != 0;
                boolean isItem = (flags & FLAG_ITEM) != 0;
                boolean isLiving = (flags & FLAG_LIVING) != 0;
                boolean isSprinting = (flags & FLAG_SPRINTING) != 0;
                boolean isCrouching = (flags & FLAG_CROUCHING) != 0;
                boolean isSwinging = (flags & FLAG_SWINGING) != 0;
                boolean swingOffhand = (flags & FLAG_SWING_OFFHAND) != 0;
                boolean isUsingItem = (flags & FLAG_USING_ITEM) != 0;
                long uuidMost = in.readLong();
                long uuidLeast = in.readLong();
                String playerName = "";
                byte playerModelMask = DEFAULT_PLAYER_MODEL_MASK;
                if (isPlayer) {
                    playerName = in.readUTF();
                    playerModelMask = in.readByte();
                }
                byte[] stackBytes = EMPTY_BYTES;
                if (isItem) {
                    int len = in.readUnsignedShort();
                    if (len > MAX_ITEM_STACK_BYTES) {
                        return null;
                    }
                    if (len > 0) {
                        stackBytes = new byte[len];
                        in.readFully(stackBytes);
                    }
                }
                int poseOrdinal = 0;
                boolean usingOffhand = false;
                float walkSpeed = 0.0f;
                float attackAnim = 0.0f;
                int swingTime = 0;
                int hurtTime = 0;
                byte[][] equipmentBytes = EMPTY_EQUIPMENT;
                if (isLiving) {
                    int poseAndHand = in.readUnsignedByte();
                    poseOrdinal = poseAndHand & POSE_MASK;
                    usingOffhand = (poseAndHand & HAND_USING_OFFHAND) != 0;
                    walkSpeed = in.readFloat();
                    attackAnim = in.readFloat();
                    swingTime = in.readUnsignedByte();
                    hurtTime = in.readUnsignedByte();
                    int equipMask = in.readUnsignedByte();
                    if (equipMask != 0) {
                        equipmentBytes = new byte[EQUIPMENT_SLOT_COUNT][];
                        for (int s = 0; s < EQUIPMENT_SLOT_COUNT; s++) {
                            if ((equipMask & (1 << s)) != 0) {
                                int len = in.readUnsignedShort();
                                if (len > MAX_ITEM_STACK_BYTES) {
                                    return null;
                                }
                                if (len > 0) {
                                    byte[] slotBytes = new byte[len];
                                    in.readFully(slotBytes);
                                    equipmentBytes[s] = slotBytes;
                                } else {
                                    equipmentBytes[s] = EMPTY_BYTES;
                                }
                            } else {
                                equipmentBytes[s] = EMPTY_BYTES;
                            }
                        }
                    }
                }
                list.add(new EntityEntry(
                        typeId, ex, ey, ez, yRot, xRot, yHeadRot,
                        width, height,
                        isPlayer, isItem, isLiving,
                        uuidMost, uuidLeast,
                        playerName, playerModelMask,
                        stackBytes,
                        poseOrdinal, isSprinting, isCrouching,
                        walkSpeed,
                        isSwinging, swingOffhand, swingTime, attackAnim,
                        hurtTime,
                        isUsingItem, usingOffhand,
                        equipmentBytes
                ));
            }
            return new EntityFrame(dayTime, yaw, pitch, list);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Daylight factor 0 (night) .. 1 (day), mirroring vanilla's sun-angle curve. */
    public static float daylight(long dayTime) {
        double frac = ((dayTime % 24000L) + 24000L) % 24000L / 24000.0 - 0.25;
        frac -= Math.floor(frac);
        double d1 = 0.5 - Math.cos(frac * Math.PI) / 2.0;
        double angle = (frac * 2.0 + d1) / 3.0;
        double v = Math.cos(angle * Math.PI * 2.0) * 2.0 + 0.5;
        return (float) Math.max(0.0, Math.min(1.0, v));
    }

    /** Sky clear color (0xRRGGBB): day blue to deep night blue by {@link #daylight(long)}. */
    public static int skyColor(long dayTime) {
        float t = daylight(dayTime);
        int r = (int) (0x0A + (0x78 - 0x0A) * t);
        int g = (int) (0x0E + (0xA7 - 0x0E) * t);
        int b = (int) (0x22 + (0xFF - 0x22) * t);
        return (r << 16) | (g << 8) | b;
    }
}
