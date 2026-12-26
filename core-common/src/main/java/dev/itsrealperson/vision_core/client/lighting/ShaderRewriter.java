package dev.itsrealperson.vision_core.client.lighting;

import dev.itsrealperson.vision_core.VisionCore;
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
            "uniform int       u_VGLightCount;\n" +
            "uniform sampler2D u_VGLightData;\n" +
            "uniform sampler2D u_VGFlashlightCookie;\n" +
            "uniform int       u_VGHasCookie;\n" +
            "uniform sampler2DShadow u_VGShadowAtlas;\n" +
            "uniform int       u_VGShadowCount;\n" +
            "\n" +
            "const vec2 VG_PCF_RING[8] = vec2[8](\n" +
            "    vec2( 1.0,       0.0),\n" +
            "    vec2( 0.707107,  0.707107),\n" +
            "    vec2( 0.0,       1.0),\n" +
            "    vec2(-0.707107,  0.707107),\n" +
            "    vec2(-1.0,       0.0),\n" +
            "    vec2(-0.707107, -0.707107),\n" +
            "    vec2( 0.0,      -1.0),\n" +
            "    vec2( 0.707107, -0.707107)\n" +
            ");\n" +
            "\n" +
            "float sampleVGShadow(int lightIdx, int tile, vec3 worldPosRelCam, vec3 fNormal, float rawLen, float ndotl) {\n" +
            "    if (u_VGShadowCount <= 0 || tile < 0 || tile >= 16) return 1.0;\n" +
            "    mat4 lightVP = mat4(\n" +
            "        texelFetch(u_VGLightData, ivec2(6, lightIdx), 0),\n" +
            "        texelFetch(u_VGLightData, ivec2(7, lightIdx), 0),\n" +
            "        texelFetch(u_VGLightData, ivec2(8, lightIdx), 0),\n" +
            "        texelFetch(u_VGLightData, ivec2(9, lightIdx), 0)\n" +
            "    );\n" +
            "    float normalOffset = (rawLen > 1e-6) ? mix(0.028, 0.012, clamp(ndotl, 0.0, 1.0)) : 0.0;\n" +
            "    vec4 clip = lightVP * vec4(worldPosRelCam + fNormal * normalOffset, 1.0);\n" +
            "    if (clip.w <= 0.001) return 1.0;\n" +
            "    vec3 proj = (clip.xyz / clip.w) * 0.5 + 0.5;\n" +
            "    if (proj.x <= 0.01 || proj.x >= 0.99 || proj.y <= 0.01 || proj.y >= 0.99 || proj.z <= 0.0) return 1.0;\n" +
            "    float sampleZ = min(proj.z, 0.9999);\n" +
            "    int col = tile & 3;\n" +
            "    int row = tile >> 2;\n" +
            "    float texelSize = 1.0 / float(max(textureSize(u_VGShadowAtlas, 0).x, 1));\n" +
            "    vec2 tileOrigin = vec2(float(col), float(row)) * 0.25;\n" +
            "    vec2 tileMin = tileOrigin + vec2(1.5 * texelSize);\n" +
            "    vec2 tileMax = tileOrigin + vec2(0.25 - 1.5 * texelSize);\n" +
            "    vec2 atlasUv = clamp(tileOrigin + proj.xy * 0.25, tileMin, tileMax);\n" +
            "    float baseBias = 0.0008;\n" +
            "    float pcfRadius = 1.5 * texelSize;\n" +
            "    float rawShadow = texture(u_VGShadowAtlas, vec3(atlasUv, sampleZ - baseBias));\n" +
            "    for (int t = 0; t < 8; t++) {\n" +
            "        vec2 sampleUv = clamp(atlasUv + VG_PCF_RING[t] * pcfRadius, tileMin, tileMax);\n" +
            "        rawShadow += texture(u_VGShadowAtlas, vec3(sampleUv, sampleZ - baseBias));\n" +
            "    }\n" +
            "    rawShadow /= 9.0;\n" +
            "    float edgeDist = min(min(proj.x, 1.0 - proj.x), min(proj.y, 1.0 - proj.y));\n" +
            "    float edgeFade = smoothstep(0.01, 0.05, edgeDist);\n" +
            "    rawShadow = mix(1.0, rawShadow, edgeFade);\n" +
            "    return mix(0.12, 1.0, rawShadow);\n" +
            "}\n" +
            "\n" +
            "vec3 getVisionFlashlight(vec3 vertexPos) {\n" +
            "    vec3 totalLight = vec3(0.0);\n" +
            "    vec3 rawCross = cross(dFdx(vertexPos), dFdy(vertexPos));\n" +
            "    float rawLen = length(rawCross);\n" +
            "    vec3 fNormal = (rawLen > 1e-6) ? (rawCross / rawLen) : vec3(0.0, 1.0, 0.0);\n" +
            "    for (int i = 0; i < u_VGLightCount; i++) {\n" +
            "        vec4 d0 = texelFetch(u_VGLightData, ivec2(0, i), 0);\n" +
            "        vec3 toFragment = vertexPos - d0.xyz;\n" +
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
            "        float diffuse = mix(0.35, 1.0, clamp(ndotl, 0.0, 1.0)) * grazing;\n" +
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
            "            if (depthAlongAxis > physRange || dist < 0.3) continue;\n" +
            "            float attenuation = 1.0 / (1.0 + 0.05 * dist + 0.02 * dist * dist);\n" +
            "            attenuation *= 1.0 - smoothstep(physRange * 0.8, physRange, dist);\n" +
            "            float coneFade = smoothstep(cosOuter, cosInner, spotEffect);\n" +
            "            float falloff = coneFade * coneFade * (3.0 - 2.0 * coneFade);\n" +
            "            if (u_VGHasCookie > 0) {\n" +
            "                float coneRadius = max(depthAlongAxis * tanOuter, 0.001);\n" +
            "                vec2 cookieUv = vec2(dot(toFragment, d2.xyz), dot(toFragment, d3.xyz)) / coneRadius * 0.5 + 0.5;\n" +
            "                falloff *= texture(u_VGFlashlightCookie, cookieUv).r;\n" +
            "            }\n" +
            "            float shadowFactor = sampleVGShadow(i, shadowTile, vertexPos, fNormal, rawLen, ndotl);\n" +
            "            totalLight += col * attenuation * falloff * intensity * shadowFactor * diffuse;\n" +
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
            "        float shadowFactor = sampleVGShadow(i, shadowTile, vertexPos, fNormal, rawLen, ndotl);\n" +
            "        totalLight += col * attenuation * falloff * intensity * shadowFactor * diffuse;\n" +
            "    }\n" +
            "    return totalLight / (1.0 + totalLight * 0.35);\n" +
            "}";

    public static boolean isIrisCallerOnStack() {
        if (!dev.itsrealperson.vision_core.client.IrisCompat.isIrisLoaded()) {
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
            if (dev.itsrealperson.vision_core.client.IrisCompat.isShaderPackInUse() || isIrisCallerOnStack()) {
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
                    VisionCore.LOGGER.error("Failed to rewrite shader resource {}", location, e);
                }
            }
            return resourceOpt;
        };
    }

    public static String patchFsh(String source) {
        if (source.contains("u_VGLightCount")) return source;
        if (!source.contains("#version 150") || source.contains("iris_") || source.contains("IRIS_")) return source;
        if (!source.contains("lightMapColor") && !source.contains("vertexColor") && !source.contains("ColorModulator")) return source;
        source = source.replaceFirst("#version 150", "#version 150\n" + "in vec3 v_VisionPos;\nin vec3 v_VisionAlbedo;\n" + FLASHLIGHT_GLSL);

        int mainIdx = source.indexOf("void main()");
        if (mainIdx != -1) {
            String beforeMain = source.substring(0, mainIdx);
            String afterMain  = source.substring(mainIdx);

            if (afterMain.contains("lightMapColor")) {
                afterMain = afterMain.replace("lightMapColor", "min(lightMapColor + vec4(getVisionFlashlight(v_VisionPos), 0.0), vec4(1.0))");
            } else if (afterMain.contains("vertexColor")) {
                afterMain = afterMain.replace("vertexColor", "min(vertexColor + vec4(getVisionFlashlight(v_VisionPos) * v_VisionAlbedo, 0.0), vec4(1.0))");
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

        String declaration = "#version 150\nout vec3 v_VisionPos;\nout vec3 v_VisionAlbedo;\n";
        if (!source.contains("ChunkOffset") && source.contains("ModelViewMat") && !source.contains("IViewRotMat")) {
            declaration += "uniform mat3 IViewRotMat;\n";
        }
        source = source.replaceFirst("#version 150", declaration);

        int mainEnd = source.lastIndexOf("}");
        if (mainEnd != -1) {
            String albedoAssign = source.contains("in vec4 Color") ? "    v_VisionAlbedo = Color.rgb;\n" : "    v_VisionAlbedo = vec3(1.0);\n";
            String transform = "    v_VisionPos = Position;\n" + albedoAssign + "}\n";
            if (source.contains("ChunkOffset")) {
                transform = "    v_VisionPos = Position + ChunkOffset;\n" + albedoAssign + "}\n";
            } else if (source.contains("ModelViewMat")) {
                transform = "    v_VisionPos = IViewRotMat * (ModelViewMat * vec4(Position, 1.0)).xyz;\n" + albedoAssign + "}\n";
            }
            source = source.substring(0, mainEnd) + transform;
        }
        return source;
    }
}
