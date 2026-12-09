package dev.itsrealperson.vision_goggles.client.lighting;

import dev.itsrealperson.vision_goggles.Vision_goggles;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.resources.ResourceLocation;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.stream.Collectors;

public class ShaderRewriter {

    private static final String FLASHLIGHT_GLSL =
            "#define MAX_VISION_FLASHLIGHTS 16\n" +
            "uniform int   VisionFlashlightCount;\n" +
            "uniform vec3  VisionFlashlightsPos[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform vec3  VisionFlashlightsDir[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform vec3  VisionFlashlightsUp[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform vec3  VisionFlashlightsRight[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform vec3  VisionFlashlightsColor[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsConeInner[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsConeOuter[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsRange[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsIntensity[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsIsLocal[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsIsWall[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsRange0[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsRange1[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsRange2[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsRange3[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsRange4[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsRange5[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsRange6[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsRange7[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform float VisionFlashlightsRange8[MAX_VISION_FLASHLIGHTS];\n" +
            "uniform sampler2D u_VGFlashlightCookie;\n" +
            "uniform int   u_VGHasCookie;\n" +
            "uniform sampler2D u_VGShadowAtlas;\n" +
            "uniform int   u_VGShadowCount;\n" +
            "uniform int   u_VGShadowLightIdx[4];\n" +
            "uniform mat4  u_VGShadowVP[4];\n" +
            "\n" +
            "bool hasVGShadowTile(int lightIdx) {\n" +
            "    if (u_VGShadowCount <= 0) return false;\n" +
            "    for (int t = 0; t < 4; t++) {\n" +
            "        if (t < u_VGShadowCount && u_VGShadowLightIdx[t] == lightIdx) return true;\n" +
            "    }\n" +
            "    return false;\n" +
            "}\n" +
            "\n" +
            "float sampleVGShadow(int lightIdx, vec3 worldPosRelCam) {\n" +
            "    if (u_VGShadowCount <= 0) return 1.0;\n" +
            "    int tile = -1;\n" +
            "    for (int t = 0; t < 4; t++) {\n" +
            "        if (t < u_VGShadowCount && u_VGShadowLightIdx[t] == lightIdx) { tile = t; break; }\n" +
            "    }\n" +
            "    if (tile < 0) return 1.0;\n" +
            "    vec3 rawCross = cross(dFdx(worldPosRelCam), dFdy(worldPosRelCam));\n" +
            "    float rawLen = length(rawCross);\n" +
            "    vec3 normalBias = (rawLen > 1e-6) ? ((rawCross / rawLen) * 0.025) : vec3(0.0);\n" +
            "    vec4 clip = u_VGShadowVP[tile] * vec4(worldPosRelCam + normalBias, 1.0);\n" +
            "    if (clip.w <= 0.001) return 1.0;\n" +
            "    vec3 proj = (clip.xyz / clip.w) * 0.5 + 0.5;\n" +
            "    if (proj.x <= 0.01 || proj.x >= 0.99 || proj.y <= 0.01 || proj.y >= 0.99 || proj.z <= 0.0) return 1.0;\n" +
            "    float sampleZ = min(proj.z, 0.9999);\n" +
            "    int row = tile / 2;\n" +
            "    int col = tile - row * 2;\n" +
            "    vec2 baseUv = vec2(float(col) * 0.5, float(row) * 0.5) + clamp(proj.xy, 0.004, 0.996) * 0.5;\n" +
            "    float texel = 1.0 / 1024.0;\n" +
            "    float slopeBias = max(abs(dFdx(sampleZ)), abs(dFdy(sampleZ))) * 1.5;\n" +
            "    float bias = clamp(0.0005 + (1.0 - sampleZ) * 0.015 + slopeBias, 0.0005, 0.006);\n" +
            "    float lit = 0.0;\n" +
            "    lit += (sampleZ - bias <= texture(u_VGShadowAtlas, baseUv + vec2(-0.5, -0.5) * texel).r) ? 1.0 : 0.0;\n" +
            "    lit += (sampleZ - bias <= texture(u_VGShadowAtlas, baseUv + vec2( 0.5, -0.5) * texel).r) ? 1.0 : 0.0;\n" +
            "    lit += (sampleZ - bias <= texture(u_VGShadowAtlas, baseUv + vec2(-0.5,  0.5) * texel).r) ? 1.0 : 0.0;\n" +
            "    lit += (sampleZ - bias <= texture(u_VGShadowAtlas, baseUv + vec2( 0.5,  0.5) * texel).r) ? 1.0 : 0.0;\n" +
            "    float edgeDist = min(min(proj.x, 1.0 - proj.x), min(proj.y, 1.0 - proj.y));\n" +
            "    float edgeFade = smoothstep(0.01, 0.05, edgeDist);\n" +
            "    return mix(1.0, lit * 0.25, edgeFade);\n" +
            "}\n" +
            "\n" +
            "vec3 getVisionFlashlight(vec3 vertexPos) {\n" +
            "    vec3 totalLight = vec3(0.0);\n" +
            "    for (int i = 0; i < VisionFlashlightCount; i++) {\n" +
            "        vec3 col = VisionFlashlightsColor[i];\n" +
            "        if (col.r <= 0.01 && col.g <= 0.01 && col.b <= 0.01) continue;\n" +
            "        vec3 toFragment = vertexPos - VisionFlashlightsPos[i];\n" +
            "        float depthAlongAxis = dot(toFragment, VisionFlashlightsDir[i]);\n" +
            "        if (depthAlongAxis <= 0.0) continue;\n" +
            "        float dist = length(toFragment);\n" +
            "        vec3 lightDir = normalize(toFragment);\n" +
            "        float spotEffect = dot(lightDir, VisionFlashlightsDir[i]);\n" +
            "        float inner = VisionFlashlightsConeInner[i];\n" +
            "        float outer = VisionFlashlightsConeOuter[i];\n" +
            "        if (spotEffect > inner) {\n" +
            "            float physRange = (inner > 0.90) ? 32.0 : ((inner > 0.50) ? 16.0 : 8.0);\n" +
            "            if (VisionFlashlightsIsLocal[i] > 0.5) {\n" +
            "                if (depthAlongAxis > physRange || dist < 0.3) continue;\n" +
            "                float attenuation = 1.0 / (1.0 + 0.05 * dist + 0.02 * dist * dist);\n" +
            "                attenuation *= 1.0 - smoothstep(physRange * 0.8, physRange, dist);\n" +
            "                float falloff = smoothstep(inner, outer, spotEffect);\n" +
            "                if (u_VGHasCookie > 0) {\n" +
            "                    float tanOuter = sqrt(max(0.0001, 1.0 - inner * inner)) / max(inner, 0.05);\n" +
            "                    float coneRadius = max(depthAlongAxis * tanOuter, 0.001);\n" +
            "                    vec2 cookieUv = vec2(dot(toFragment, VisionFlashlightsRight[i]), dot(toFragment, VisionFlashlightsUp[i])) / coneRadius * 0.5 + 0.5;\n" +
            "                    falloff *= texture(u_VGFlashlightCookie, cookieUv).r;\n" +
            "                }\n" +
            "                float shadowFactor = sampleVGShadow(i, vertexPos);\n" +
            "                totalLight += col * attenuation * falloff * VisionFlashlightsIntensity[i] * shadowFactor;\n" +
            "                continue;\n" +
            "            }\n" +
            "            bool hasShadow = hasVGShadowTile(i);\n" +
            "            float rCenter = VisionFlashlightsRange0[i];\n" +
            "            float maxDepth = (!hasShadow && rCenter > 0.5 && rCenter < physRange) ? (rCenter + 0.6) : physRange;\n" +
            "            if (depthAlongAxis > maxDepth) continue;\n" +
            "            float attenuation = 1.0 / (1.0 + 0.05 * dist + 0.02 * dist * dist);\n" +
            "            attenuation *= 1.0 - smoothstep(physRange * 0.8, physRange, dist);\n" +
            "            if (!hasShadow && rCenter > 0.5 && rCenter < physRange) {\n" +
            "                attenuation *= 1.0 - smoothstep(rCenter - 0.2, maxDepth, depthAlongAxis);\n" +
            "            }\n" +
            "            float falloff = smoothstep(inner, outer, spotEffect);\n" +
            "            if (u_VGHasCookie > 0) {\n" +
            "                float tanOuter = sqrt(max(0.0001, 1.0 - inner * inner)) / max(inner, 0.05);\n" +
            "                float coneRadius = max(depthAlongAxis * tanOuter, 0.001);\n" +
            "                vec2 cookieUv = vec2(dot(toFragment, VisionFlashlightsRight[i]), dot(toFragment, VisionFlashlightsUp[i])) / coneRadius * 0.5 + 0.5;\n" +
            "                falloff *= texture(u_VGFlashlightCookie, cookieUv).r;\n" +
            "            }\n" +
            "            float shadowFactor = sampleVGShadow(i, vertexPos);\n" +
            "            totalLight += col * attenuation * falloff * VisionFlashlightsIntensity[i] * shadowFactor;\n" +
            "        }\n" +
            "    }\n" +
            "    return totalLight / (1.0 + totalLight * 0.35);\n" +
            "}";

    public static boolean isIrisCallerOnStack() {
        if (!dev.itsrealperson.vision_goggles.client.IrisCompat.isIrisLoaded()) {
            return false;
        }
        for (StackTraceElement el : Thread.currentThread().getStackTrace()) {
            String cls = el.getClassName();
            if (cls.startsWith("net.irisshaders.") || cls.startsWith("net.coderbot.iris.")) {
                return true;
            }
        }
        return false;
    }

    public static ResourceProvider wrap(ResourceProvider provider) {
        if (provider != null) {
            String pName = provider.getClass().getName();
            if (pName.startsWith("net.irisshaders.") || pName.startsWith("net.coderbot.iris.")) {
                return provider;
            }
        }
        return location -> {
            if (dev.itsrealperson.vision_goggles.client.IrisCompat.isShaderPackInUse() || isIrisCallerOnStack()) {
                return provider.getResource(location);
            }
            Optional<Resource> resourceOpt = provider.getResource(location);
            if (resourceOpt.isEmpty()) return resourceOpt;

            String path = location.getPath();
            if (path.contains("item") || path.contains("hand")) return resourceOpt;
            boolean isFsh = path.endsWith(".fsh");
            boolean isVsh = path.endsWith(".vsh");
            if ((isFsh || isVsh) && (path.contains("rendertype_solid") || path.contains("rendertype_cutout") || path.contains("rendertype_translucent") || path.contains("rendertype_entity") || path.contains("rendertype_armor") || path.contains("rendertype_water") || path.contains("particle"))) {
                try {
                    Resource res = resourceOpt.get();
                    String srcPackId = res.sourcePackId();
                    if (srcPackId != null && (srcPackId.toLowerCase().contains("iris") || srcPackId.toLowerCase().contains("oculus"))) {
                        return resourceOpt;
                    }
                    InputStream is = res.open();
                    BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                    String source = reader.lines().collect(Collectors.joining("\n"));

                    String patched = isFsh ? patchFsh(source) : patchVsh(source);
                    if (patched.equals(source)) {
                        return resourceOpt;
                    }

                    byte[] patchedBytes = patched.getBytes(StandardCharsets.UTF_8);
                    return Optional.of(new Resource(res.source(), () -> new ByteArrayInputStream(patchedBytes), () -> res.metadata()));
                } catch (Exception e) {
                    Vision_goggles.LOGGER.error("Failed to rewrite shader resource {}", location, e);
                }
            }
            return resourceOpt;
        };
    }

    public static String patchFsh(String source) {
        if (source.contains("VisionFlashlightCount")) return source;
        if (!source.contains("#version 150") || source.contains("iris_") || source.contains("IRIS_")) return source;
        if (!source.contains("lightMapColor") && !source.contains("vertexColor") && !source.contains("ColorModulator")) return source;
        source = source.replaceFirst("#version 150", "#version 150\n" + "in vec3 v_VisionPos;\n" + FLASHLIGHT_GLSL);

        int mainIdx = source.indexOf("void main()");
        if (mainIdx != -1) {
            String beforeMain = source.substring(0, mainIdx);
            String afterMain  = source.substring(mainIdx);

            if (afterMain.contains("lightMapColor")) {
                afterMain = afterMain.replace("lightMapColor", "min(lightMapColor + vec4(getVisionFlashlight(v_VisionPos), 0.0), vec4(1.0))");
            } else if (afterMain.contains("vertexColor")) {
                afterMain = afterMain.replace("vertexColor", "min(vertexColor + vec4(getVisionFlashlight(v_VisionPos), 0.0), vec4(1.0))");
            } else if (afterMain.contains("ColorModulator")) {
                afterMain = afterMain.replace("ColorModulator", "min(ColorModulator + vec4(getVisionFlashlight(v_VisionPos), 0.0), vec4(1.0))");
            }
            source = beforeMain + afterMain;
        }
        return source;
    }

    public static String patchVsh(String source) {
        if (source.contains("v_VisionPos")) return source;
        if (!source.contains("#version 150") || !source.contains("Position") || source.contains("iris_") || source.contains("IRIS_")) return source;

        String declaration = "#version 150\nout vec3 v_VisionPos;\n";
        if (!source.contains("ChunkOffset") && source.contains("ModelViewMat") && !source.contains("IViewRotMat")) {
            declaration += "uniform mat3 IViewRotMat;\n";
        }
        source = source.replaceFirst("#version 150", declaration);

        int mainEnd = source.lastIndexOf("}");
        if (mainEnd != -1) {
            String transform = "    v_VisionPos = Position;\n}\n";
            if (source.contains("ChunkOffset")) {
                transform = "    v_VisionPos = Position + ChunkOffset;\n}\n";
            } else if (source.contains("ModelViewMat")) {
                transform = "    v_VisionPos = IViewRotMat * (ModelViewMat * vec4(Position, 1.0)).xyz;\n}\n";
            }
            source = source.substring(0, mainEnd) + transform;
        }
        return source;
    }
}
