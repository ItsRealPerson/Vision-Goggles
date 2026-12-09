package dev.itsrealperson.vision_goggles.client.lighting;

import dev.itsrealperson.vision_goggles.Vision_goggles;

public class SodiumShaderPatcher {
    private static final String VSH_MARKER          = "_get_draw_translation";
    private static final String VSH_POSITION_ANCHOR = "vec3 position = _vert_position + translation;";
    private static final String FSH_FRAGCOLOR_ANCHOR = "fragColor = _linearFog(";
    private static final String GUARD               = "// VISION_FLASHLIGHT";
    private static boolean loggedVsh = false;
    private static boolean loggedFsh = false;

    public static String patch(String src) {
        if (src == null || src.isEmpty() || src.contains(GUARD)) {
            return src;
        }
        boolean isVsh = src.contains(VSH_MARKER) && src.contains(VSH_POSITION_ANCHOR);
        boolean isFsh = !isVsh && src.contains(FSH_FRAGCOLOR_ANCHOR) && src.contains("u_BlockTex");

        if (isVsh) {
            if (!loggedVsh) {
                loggedVsh = true;
                Vision_goggles.LOGGER.info("[Vision Goggles] Patched Sodium/Xenon chunk vertex shader for dynamic flashlight.");
            }
            return patchVertex(src);
        }
        if (isFsh) {
            if (!loggedFsh) {
                loggedFsh = true;
                Vision_goggles.LOGGER.info("[Vision Goggles] Patched Sodium/Xenon chunk fragment shader for dynamic flashlight.");
            }
            return patchFragment(src);
        }
        return src;
    }

    private static String patchVertex(String src) {
        String decl = "// VISION_FLASHLIGHT\nout vec3 v_VisionWorldPosRelCam;\nout vec4 v_VisionBiomeTint;\n";
        src = insertBeforeMain(src, decl);

        String assign = "vec3 position = _vert_position + translation;\n    v_VisionWorldPosRelCam = position; v_VisionBiomeTint = _vert_color; // VISION_FLASHLIGHT\n";
        src = src.replace(VSH_POSITION_ANCHOR, assign);
        return src;
    }

    private static String patchFragment(String src) {
        String preamble =
                 "// VISION_FLASHLIGHT\n" +
                 "#define MAX_VISION_FLASHLIGHTS 16\n" +
                 "in vec3 v_VisionWorldPosRelCam;\n" +
                 "in vec4 v_VisionBiomeTint;\n" +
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
                 "float sampleVGShadow(int lightIdx, vec3 worldPosRelCam, vec3 fNormal, float ndotl) {\n" +
                 "    if (u_VGShadowCount <= 0) return 1.0;\n" +
                 "    int tile = -1;\n" +
                 "    for (int t = 0; t < 4; t++) {\n" +
                 "        if (t < u_VGShadowCount && u_VGShadowLightIdx[t] == lightIdx) { tile = t; break; }\n" +
                 "    }\n" +
                 "    if (tile < 0) return 1.0;\n" +
                 "    float normalOffset = mix(0.055, 0.015, clamp(ndotl, 0.0, 1.0));\n" +
                 "    vec4 clip = u_VGShadowVP[tile] * vec4(worldPosRelCam + fNormal * normalOffset, 1.0);\n" +
                 "    if (clip.w <= 0.001) return 1.0;\n" +
                 "    vec3 proj = (clip.xyz / clip.w) * 0.5 + 0.5;\n" +
                 "    if (proj.x <= 0.01 || proj.x >= 0.99 || proj.y <= 0.01 || proj.y >= 0.99 || proj.z <= 0.0) return 1.0;\n" +
                 "    float sampleZ = min(proj.z, 0.9999);\n" +
                 "    int row = tile / 2;\n" +
                 "    int col = tile - row * 2;\n" +
                 "    vec2 baseUv = vec2(float(col) * 0.5, float(row) * 0.5) + clamp(proj.xy, 0.004, 0.996) * 0.5;\n" +
                 "    float texel = 1.0 / 1024.0;\n" +
                 "    float slopeBias = max(abs(dFdx(sampleZ)), abs(dFdy(sampleZ))) * 2.0;\n" +
                 "    float bias = clamp(0.0005 + (1.0 - sampleZ) * 0.012 + slopeBias, 0.0005, 0.008);\n" +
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
                 "vec3 applyVisionFlashlight(vec3 color) {\n" +
                 "    vec3 addedLight = vec3(0.0);\n" +
                 "    vec3 rawCross = cross(dFdx(v_VisionWorldPosRelCam), dFdy(v_VisionWorldPosRelCam));\n" +
                 "    float rawLen = length(rawCross);\n" +
                 "    vec3 fNormal = (rawLen > 1e-6) ? (rawCross / rawLen) : vec3(0.0, 1.0, 0.0);\n" +
                 "    for (int i = 0; i < VisionFlashlightCount; i++) {\n" +
                 "        vec3 col = VisionFlashlightsColor[i];\n" +
                 "        if (col.r <= 0.01 && col.g <= 0.01 && col.b <= 0.01) continue;\n" +
                 "        vec3 toFragment = v_VisionWorldPosRelCam - VisionFlashlightsPos[i];\n" +
                 "        float depthAlongAxis = dot(toFragment, VisionFlashlightsDir[i]);\n" +
                 "        if (depthAlongAxis <= 0.0) continue;\n" +
                 "        float dist = length(toFragment);\n" +
                 "        vec3 lightDir = normalize(toFragment);\n" +
                 "        float spotEffect = dot(lightDir, VisionFlashlightsDir[i]);\n" +
                 "        float inner = VisionFlashlightsConeInner[i];\n" +
                 "        float outer = VisionFlashlightsConeOuter[i];\n" +
                 "        if (spotEffect > inner) {\n" +
                 "            float physRange = (inner > 0.90) ? 32.0 : ((inner > 0.50) ? 16.0 : 8.0);\n" +
                 "            float ndotl = dot(fNormal, -lightDir);\n" +
                 "            float grazing = smoothstep(-0.06, 0.08, ndotl);\n" +
                 "            if (grazing <= 0.001) continue;\n" +
                 "            if (VisionFlashlightsIsLocal[i] > 0.5) {\n" +
                 "                if (depthAlongAxis > physRange) continue;\n" +
                 "                float attenuation = 1.0 / (1.0 + 0.05 * dist + 0.02 * dist * dist);\n" +
                 "                attenuation *= 1.0 - smoothstep(physRange * 0.8, physRange, dist);\n" +
                 "                float falloff = smoothstep(inner, outer, spotEffect);\n" +
                 "                if (u_VGHasCookie > 0) {\n" +
                 "                    float tanOuter = sqrt(max(0.0001, 1.0 - inner * inner)) / max(inner, 0.05);\n" +
                 "                    float coneRadius = max(depthAlongAxis * tanOuter, 0.001);\n" +
                 "                    vec2 cookieUv = vec2(dot(toFragment, VisionFlashlightsRight[i]), dot(toFragment, VisionFlashlightsUp[i])) / coneRadius * 0.5 + 0.5;\n" +
                 "                    falloff *= texture(u_VGFlashlightCookie, cookieUv).r;\n" +
                 "                }\n" +
                 "                float shadowFactor = sampleVGShadow(i, v_VisionWorldPosRelCam, fNormal, ndotl);\n" +
                 "                addedLight += col * attenuation * falloff * VisionFlashlightsIntensity[i] * 2.0 * shadowFactor * grazing;\n" +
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
                 "            float shadowFactor = sampleVGShadow(i, v_VisionWorldPosRelCam, fNormal, ndotl);\n" +
                 "            addedLight += col * attenuation * falloff * VisionFlashlightsIntensity[i] * 2.0 * shadowFactor * grazing;\n" +
                 "        }\n" +
                 "    }\n" +
                 "    addedLight = addedLight / (1.0 + addedLight * 0.30);\n" +
                 "    return min(color + addedLight, vec3(1.0));\n" +
                 "}\n";

        src = insertBeforeMain(src, preamble);

        String target = "diffuseColor.rgb *= v_Color.rgb;";
        if (src.contains(target)) {
            String patched = "diffuseColor.rgb *= min(v_Color.rgb + v_VisionBiomeTint.rgb * applyVisionFlashlight(vec3(0.0)), vec3(1.2)); // VISION_FLASHLIGHT";
            src = src.replace(target, patched);
        }
        String targetVanilla = "diffuseColor *= v_Color;";
        if (src.contains(targetVanilla)) {
            String patchedVanilla = "diffuseColor.rgb *= min(v_Color.rgb + v_VisionBiomeTint.rgb * applyVisionFlashlight(vec3(0.0)), vec3(1.2)); // VISION_FLASHLIGHT";
            src = src.replace(targetVanilla, patchedVanilla);
        }

        return src;
    }

    private static String insertBeforeMain(String src, String text) {
        int m = src.indexOf("void main(");
        if (m < 0) return src;
        return src.substring(0, m) + text + "\n" + src.substring(m);
    }
}
