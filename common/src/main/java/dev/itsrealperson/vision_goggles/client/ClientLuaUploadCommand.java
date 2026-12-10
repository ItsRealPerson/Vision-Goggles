package dev.itsrealperson.vision_goggles.client;

import com.mojang.brigadier.arguments.StringArgumentType;
import dev.architectury.event.events.client.ClientCommandRegistrationEvent;
import dev.architectury.platform.Platform;
import dev.itsrealperson.vision_goggles.network.NetworkManager;
import dev.itsrealperson.vision_goggles.network.UploadLuaScriptPacket;
import dev.itsrealperson.vision_goggles.scripting.LuaSyncSecurity;
import net.minecraft.network.chat.Component;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;

/**
 * Client-side command {@code /vg upload <archivo.lua>} with autocomplete over local
 * {@code config/vision_goggles/modules/*.lua} files. Compresses and sends the script
 * to the server via {@link UploadLuaScriptPacket} (server enforces OP 2+ and security checks).
 */
public final class ClientLuaUploadCommand {

    private ClientLuaUploadCommand() {
    }

    public static void init() {
        ClientCommandRegistrationEvent.EVENT.register((dispatcher, context) ->
                dispatcher.register(
                        ClientCommandRegistrationEvent.literal("vg")
                                .then(ClientCommandRegistrationEvent.literal("upload")
                                        .then(ClientCommandRegistrationEvent.argument("archivo", StringArgumentType.string())
                                                .suggests((ctx, builder) -> {
                                                    Path dirPath = Platform.getConfigFolder().resolve("vision_goggles").resolve("modules");
                                                    File dir = dirPath.toFile();
                                                    if (dir.exists() && dir.isDirectory()) {
                                                        File[] files = dir.listFiles((d, name) -> name.toLowerCase().endsWith(".lua"));
                                                        if (files != null) {
                                                            Arrays.sort(files, Comparator.comparing(File::getName));
                                                            for (File f : files) {
                                                                builder.suggest(f.getName());
                                                            }
                                                        }
                                                    }
                                                    return builder.buildFuture();
                                                })
                                                .executes(ctx -> {
                                                    String fileName = StringArgumentType.getString(ctx, "archivo");
                                                    return handleUpload(ctx.getSource(), fileName);
                                                })
                                        )
                                )
                )
        );
    }

    private static int handleUpload(ClientCommandRegistrationEvent.ClientCommandSourceStack source, String fileName) {
        Path modulesDir = Platform.getConfigFolder().resolve("vision_goggles").resolve("modules");
        Path targetPath;
        try {
            targetPath = LuaSyncSecurity.resolveSafeUploadPath(modulesDir, fileName);
        } catch (IllegalArgumentException e) {
            source.arch$sendFailure(Component.literal("§c[Vision Goggles] " + e.getMessage()));
            return 0;
        }

        if (!Files.exists(targetPath) || !Files.isRegularFile(targetPath)) {
            source.arch$sendFailure(Component.literal("§c[Vision Goggles] No se encontró el archivo local: " + fileName));
            return 0;
        }

        try {
            long size = Files.size(targetPath);
            if (size > LuaSyncSecurity.MAX_SCRIPT_BYTES) {
                source.arch$sendFailure(Component.literal("§c[Vision Goggles] El archivo excede el límite de 64 KB (" + size + " bytes)."));
                return 0;
            }
            byte[] rawBytes = Files.readAllBytes(targetPath);
            if (rawBytes.length > LuaSyncSecurity.MAX_SCRIPT_BYTES) {
                source.arch$sendFailure(Component.literal("§c[Vision Goggles] El archivo excede el límite de 64 KB."));
                return 0;
            }
            byte[] compressed = LuaSyncSecurity.gzipCompress(rawBytes);
            if (compressed.length > LuaSyncSecurity.MAX_SCRIPT_BYTES) {
                source.arch$sendFailure(Component.literal("§c[Vision Goggles] El archivo comprimido excede el límite de 64 KB."));
                return 0;
            }

            NetworkManager.INSTANCE.sendToServer(new UploadLuaScriptPacket(fileName, compressed));
            source.arch$sendSuccess(() -> Component.literal("§e[Vision Goggles] Enviando script §f" + fileName + " §eal servidor..."), false);
            return 1;
        } catch (Exception e) {
            source.arch$sendFailure(Component.literal("§c[Vision Goggles] Error leyendo/enviando archivo: " + e.getMessage()));
            return 0;
        }
    }
}
