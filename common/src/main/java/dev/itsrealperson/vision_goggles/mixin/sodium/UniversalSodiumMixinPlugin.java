package dev.itsrealperson.vision_goggles.mixin.sodium;

import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

import java.util.List;
import java.util.Set;

/**
 * Dynamically enables Sodium 0.5 (Embeddium/Rubidium/Xenon) or Sodium 0.6+ mixins
 * by probing bytecode via MixinService without importing any Sodium classes.
 */
public class UniversalSodiumMixinPlugin implements IMixinConfigPlugin {
    private boolean hasV06;
    private boolean hasV05;

    @Override
    public void onLoad(String mixinPackage) {
        this.hasV06 = hasClass("net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer");
        this.hasV05 = hasClass("me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer")
                || hasClass("org.embeddedt.embeddium.client.render.SodiumWorldRenderer")
                || hasClass("com.rubidium.client.render.SodiumWorldRenderer");
        LogManager.getLogger("VisionGoggles-SodiumMixin")
                .info("[Vision Goggles] UniversalSodiumMixinPlugin loaded: hasV05={}, hasV06={}", this.hasV05, this.hasV06);
    }

    private static boolean hasClass(String className) {
        try {
            if (MixinService.getService().getBytecodeProvider().getClassNode(className, false) != null) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            String path = className.replace('.', '/') + ".class";
            ClassLoader cl = Thread.currentThread().getContextClassLoader();
            if (cl != null && cl.getResource(path) != null) return true;
            ClassLoader selfCl = UniversalSodiumMixinPlugin.class.getClassLoader();
            return selfCl != null && selfCl.getResource(path) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.contains(".v06.")) {
            return hasV06 || (targetClassName != null && targetClassName.startsWith("net.caffeinemc."));
        }
        if (mixinClassName.contains(".v05.")) {
            return hasV05 || (targetClassName != null && (
                    targetClassName.startsWith("me.jellysquid.")
                    || targetClassName.startsWith("org.embeddedt.")
                    || targetClassName.startsWith("embeddedt.")
                    || targetClassName.startsWith("com.rubidium.")));
        }
        return false;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        LogManager.getLogger("VisionGoggles-SodiumMixin")
                .info("[Vision Goggles] Applying {} -> {}", mixinClassName, targetClassName);
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
