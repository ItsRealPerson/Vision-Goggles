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
                 "in vec3 v_VisionWorldPosRelCam;\n" +
                 "in vec4 v_VisionBiomeTint;\n" +
                 "uniform int       u_VGLightCount;\n" +
                 "uniform sampler2D u_VGLightData;\n" +
                 "uniform sampler2D u_VGFlashlightCookie;\n" +
                 "uniform int       u_VGHasCookie;\n" +
                 "uniform sampler2D u_VGShadowAtlas;\n" +
                 "uniform int       u_VGShadowCount;\n" +
                 "\n" +
                 "const vec2 VG_POISSON[8] = vec2[8](\n" +
                 "    vec2(-0.613392,  0.617481),\n" +
                 "    vec2( 0.751946,  0.453352),\n" +
                 "    vec2( 0.170019, -0.040254),\n" +
                 "    vec2(-0.299417, -0.791925),\n" +
                 "    vec2( 0.645680, -0.493210),\n" +
                 "    vec2(-0.781784, -0.187887),\n" +
                 "    vec2(-0.153864,  0.391925),\n" +
                 "    vec2( 0.214680,  0.883210)\n" +
                 ");\n" +
                 "\n" +
                 "float vgLinZ(float z, float nearP, float farP) {\n" +
                 "    float denom = farP - z * (farP - nearP);\n" +
                 "    return (nearP * farP) / max(denom, 1e-5);\n" +
                 "}\n" +
                 "\n" +
                 "float sampleVGShadow(int lightIdx, int tile, vec3 worldPosRelCam, vec3 fNormal, float rawLen, float ndotl, float physRange) {\n" +
                 "    if (u_VGShadowCount <= 0 || tile < 0 || tile >= 16) return 1.0;\n" +
                 "    mat4 lightVP = mat4(\n" +
                 "        texelFetch(u_VGLightData, ivec2(6, lightIdx), 0),\n" +
                 "        texelFetch(u_VGLightData, ivec2(7, lightIdx), 0),\n" +
                 "        texelFetch(u_VGLightData, ivec2(8, lightIdx), 0),\n" +
                 "        texelFetch(u_VGLightData, ivec2(9, lightIdx), 0)\n" +
                 "    );\n" +
                 "    float normalOffset = (rawLen > 1e-6) ? mix(0.025, 0.012, clamp(ndotl, 0.0, 1.0)) : 0.0;\n" +
                 "    vec4 clip = lightVP * vec4(worldPosRelCam + fNormal * normalOffset, 1.0);\n" +
                 "    if (clip.w <= 0.001) return 1.0;\n" +
                 "    vec3 proj = (clip.xyz / clip.w) * 0.5 + 0.5;\n" +
                 "    if (proj.x <= 0.01 || proj.x >= 0.99 || proj.y <= 0.01 || proj.y >= 0.99 || proj.z <= 0.0) return 1.0;\n" +
                 "    float sampleZ = min(proj.z, 0.9999);\n" +
                 "    int col = tile & 3;\n" +
                 "    int row = tile >> 2;\n" +
                 "    float atlasSize = float(max(textureSize(u_VGShadowAtlas, 0).x, 1));\n" +
                 "    float texel = 1.0 / atlasSize;\n" +
                 "    vec2 tileOrigin = vec2(float(col), float(row)) * 0.25;\n" +
                 "    vec2 tileMin = tileOrigin + vec2(1.5 * texel);\n" +
                 "    vec2 tileMax = tileOrigin + vec2(0.25 - 1.5 * texel);\n" +
                 "    vec2 baseUv = clamp(tileOrigin + proj.xy * 0.25, tileMin, tileMax);\n" +
                 "    vec3 dProjDx = dFdx(proj);\n" +
                 "    vec3 dProjDy = dFdy(proj);\n" +
                 "    float det = dProjDx.x * dProjDy.y - dProjDx.y * dProjDy.x;\n" +
                 "    vec2 rpdb = vec2(0.0);\n" +
                 "    if (abs(det) > 1e-10) {\n" +
                 "        vec2 dzDuv = vec2(\n" +
                 "            dProjDy.y * dProjDx.z - dProjDx.y * dProjDy.z,\n" +
                 "           -dProjDy.x * dProjDx.z + dProjDx.x * dProjDy.z\n" +
                 "        ) / det;\n" +
                 "        rpdb = clamp(dzDuv * (4.0 * texel), vec2(-0.004), vec2(0.004));\n" +
                 "    }\n" +
                 "    float baseBias = clamp(0.00025 + (1.0 - sampleZ) * 0.0025, 0.00025, 0.0018);\n" +
                 "    float ign = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));\n" +
                 "    float ang = ign * 6.2831853;\n" +
                 "    float c = cos(ang);\n" +
                 "    float s = sin(ang);\n" +
                 "    float nearP = 0.25;\n" +
                 "    float farP = max(4.0, physRange + 2.0);\n" +
                 "    float blockerRadius = 2.5 * texel;\n" +
                 "    float blockerLinSum = 0.0;\n" +
                 "    int blockers = 0;\n" +
                 "    for (int b = 0; b < 4; b++) {\n" +
                 "        vec2 bp = VG_POISSON[b];\n" +
                 "        vec2 bOffset = vec2(bp.x * c - bp.y * s, bp.x * s + bp.y * c) * blockerRadius;\n" +
                 "        vec2 bUv = clamp(baseUv + bOffset, tileMin, tileMax);\n" +
                 "        float bRpdb = clamp(dot((bUv - baseUv) * atlasSize, rpdb), -0.003, 0.003);\n" +
                 "        float d = texture(u_VGShadowAtlas, bUv).r;\n" +
                 "        if (d < sampleZ + bRpdb - baseBias) {\n" +
                 "            blockerLinSum += vgLinZ(d, nearP, farP);\n" +
                 "            blockers++;\n" +
                 "        }\n" +
                 "    }\n" +
                 "    if (blockers == 0) return 1.0;\n" +
                 "    float avgBlockerLinZ = blockerLinSum / float(blockers);\n" +
                 "    float receiverLinZ = vgLinZ(sampleZ, nearP, farP);\n" +
                 "    float penumbra = clamp((receiverLinZ - avgBlockerLinZ) / max(avgBlockerLinZ, 0.25) * 4.5, 0.65, 2.6) * texel;\n" +
                 "    float lit = 0.0;\n" +
                 "    for (int t = 0; t < 8; t++) {\n" +
                 "        vec2 p = VG_POISSON[t];\n" +
                 "        vec2 offset = vec2(p.x * c - p.y * s, p.x * s + p.y * c) * penumbra;\n" +
                 "        vec2 sampleUv = clamp(baseUv + offset, tileMin, tileMax);\n" +
                 "        float tapRpdb = clamp(dot((sampleUv - baseUv) * atlasSize, rpdb), -0.003, 0.003);\n" +
                 "        lit += (sampleZ + tapRpdb - baseBias <= texture(u_VGShadowAtlas, sampleUv).r) ? 1.0 : 0.0;\n" +
                 "    }\n" +
                 "    float edgeDist = min(min(proj.x, 1.0 - proj.x), min(proj.y, 1.0 - proj.y));\n" +
                 "    float edgeFade = smoothstep(0.01, 0.05, edgeDist);\n" +
                 "    float rawShadow = mix(1.0, lit * 0.125, edgeFade);\n" +
                 "    return mix(0.05, 1.0, rawShadow);\n" +
                 "}\n" +
                 "\n" +
                 "vec3 applyVisionFlashlight(vec3 color) {\n" +
                 "    vec3 addedLight = vec3(0.0);\n" +
                 "    vec3 rawCross = cross(dFdx(v_VisionWorldPosRelCam), dFdy(v_VisionWorldPosRelCam));\n" +
                 "    float rawLen = length(rawCross);\n" +
                 "    vec3 fNormal = (rawLen > 1e-6) ? (rawCross / rawLen) : vec3(0.0, 1.0, 0.0);\n" +
                 "    for (int i = 0; i < u_VGLightCount; i++) {\n" +
                 "        vec4 d0 = texelFetch(u_VGLightData, ivec2(0, i), 0);\n" +
                 "        vec3 toFragment = v_VisionWorldPosRelCam - d0.xyz;\n" +
                 "        float physRange = d0.w;\n" +
                 "        float distSq = dot(toFragment, toFragment);\n" +
                 "        if (distSq >= physRange * physRange) continue;\n" +
                 "        vec4 d1 = texelFetch(u_VGLightData, ivec2(1, i), 0);\n" +
                 "        float depthAlongAxis = dot(toFragment, d1.xyz);\n" +
                 "        if (depthAlongAxis <= 0.0) continue;\n" +
                 "        float dist = sqrt(distSq);\n" +
                 "        vec3 lightDir = toFragment / max(dist, 1e-5);\n" +
                 "        float spotEffect = dot(lightDir, d1.xyz);\n" +
                 "        float cosOuter = d1.w;\n" +
                 "        if (spotEffect <= cosOuter) continue;\n" +
                 "        float ndotl = dot(fNormal, -lightDir);\n" +
                 "        float grazing = (rawLen > 1e-6) ? smoothstep(-0.06, 0.08, ndotl) : 1.0;\n" +
                 "        if (grazing <= 0.001) continue;\n" +
                 "        vec4 d2 = texelFetch(u_VGLightData, ivec2(2, i), 0);\n" +
                 "        vec4 d3 = texelFetch(u_VGLightData, ivec2(3, i), 0);\n" +
                 "        vec4 d4 = texelFetch(u_VGLightData, ivec2(4, i), 0);\n" +
                 "        vec4 d5 = texelFetch(u_VGLightData, ivec2(5, i), 0);\n" +
                 "        vec3 col = d4.rgb;\n" +
                 "        if (col.r <= 0.01 && col.g <= 0.01 && col.b <= 0.01) continue;\n" +
                 "        float cosInner = d2.w;\n" +
                 "        float rCenter = d3.w;\n" +
                 "        float intensity = d4.w;\n" +
                 "        int shadowTile = int(floor(d5.x + 0.5));\n" +
                 "        bool hasShadow = (u_VGShadowCount > 0 && shadowTile >= 0 && shadowTile < 16);\n" +
                 "        float tanOuter = d5.z;\n" +
                 "        bool isLocal = (int(d5.w + 0.5) & 1) != 0;\n" +
                 "        if (isLocal) {\n" +
                 "            if (depthAlongAxis > physRange) continue;\n" +
                 "            float attenuation = 1.0 / (1.0 + 0.05 * dist + 0.02 * dist * dist);\n" +
                 "            attenuation *= 1.0 - smoothstep(physRange * 0.8, physRange, dist);\n" +
                 "            float coneFade = smoothstep(cosOuter, cosInner, spotEffect);\n" +
                 "            float falloff = coneFade * coneFade * (3.0 - 2.0 * coneFade);\n" +
                 "            if (u_VGHasCookie > 0) {\n" +
                 "                float coneRadius = max(depthAlongAxis * tanOuter, 0.001);\n" +
                 "                vec2 cookieUv = vec2(dot(toFragment, d2.xyz), dot(toFragment, d3.xyz)) / coneRadius * 0.5 + 0.5;\n" +
                 "                falloff *= texture(u_VGFlashlightCookie, cookieUv).r;\n" +
                 "            }\n" +
                 "            float shadowFactor = sampleVGShadow(i, shadowTile, v_VisionWorldPosRelCam, fNormal, rawLen, ndotl, physRange);\n" +
                 "            addedLight += col * attenuation * falloff * intensity * 2.0 * shadowFactor * grazing;\n" +
                 "            continue;\n" +
                 "        }\n" +
                 "        float maxDepth = (!hasShadow && rCenter > 0.5 && rCenter < physRange) ? (rCenter + 0.6) : physRange;\n" +
                 "        if (depthAlongAxis > maxDepth) continue;\n" +
                 "        float attenuation = 1.0 / (1.0 + 0.05 * dist + 0.02 * dist * dist);\n" +
                 "        attenuation *= 1.0 - smoothstep(physRange * 0.8, physRange, dist);\n" +
                 "        if (!hasShadow && rCenter > 0.5 && rCenter < physRange) {\n" +
                 "            attenuation *= 1.0 - smoothstep(rCenter - 0.2, maxDepth, depthAlongAxis);\n" +
                 "        }\n" +
                 "        float coneFade = smoothstep(cosOuter, cosInner, spotEffect);\n" +
                 "        float falloff = coneFade * coneFade * (3.0 - 2.0 * coneFade);\n" +
                 "        if (u_VGHasCookie > 0) {\n" +
                 "            float coneRadius = max(depthAlongAxis * tanOuter, 0.001);\n" +
                 "            vec2 cookieUv = vec2(dot(toFragment, d2.xyz), dot(toFragment, d3.xyz)) / coneRadius * 0.5 + 0.5;\n" +
                 "            falloff *= texture(u_VGFlashlightCookie, cookieUv).r;\n" +
                 "        }\n" +
                 "        float shadowFactor = sampleVGShadow(i, shadowTile, v_VisionWorldPosRelCam, fNormal, rawLen, ndotl, physRange);\n" +
                 "        addedLight += col * attenuation * falloff * intensity * 2.0 * shadowFactor * grazing;\n" +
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
