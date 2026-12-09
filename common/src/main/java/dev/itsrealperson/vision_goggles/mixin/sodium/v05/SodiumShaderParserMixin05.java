package dev.itsrealperson.vision_goggles.mixin.sodium.v05;

import dev.itsrealperson.vision_goggles.client.lighting.SodiumShaderPatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = {
    "me.jellysquid.mods.sodium.client.gl.shader.ShaderParser",
    "org.embeddedt.embeddium.client.gl.shader.ShaderParser",
    "embeddedt.embeddium.client.gl.shader.ShaderParser",
    "com.rubidium.client.gl.shader.ShaderParser"
}, remap = false)
public class SodiumShaderParserMixin05 {

    @Inject(
        method = "parseShader",
        at = @At("RETURN"),
        cancellable = true,
        require = 0,
        remap = false
    )
    private static void vision$injectFlashlight(CallbackInfoReturnable<String> cir) {
        Object retObj = cir.getReturnValue();
        if (!(retObj instanceof String ret)) return;

        String patched = SodiumShaderPatcher.patch(ret);
        if (patched != ret) {
            cir.setReturnValue(patched);
        }
    }
}
