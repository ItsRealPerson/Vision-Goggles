🌐 **Español** | [English](API-EN)

> [!IMPORTANT]
> **Rama `refactor/vision-core-split` (`vision_core` 2.0.0 + `vision_goggles` 2.0.0)**
> Esta documentación corresponde a la nueva arquitectura modular de la rama **`refactor/vision-core-split`**, donde el motor gráfico, iluminación dinámica, humo volumétrico 3D, CCTV remoto y sandbox LuaJ viven en **`vision_core`** (independiente), mientras que las gafas, módulos, batería, visión térmica y HUD permanecen en **`vision_goggles`**.

# Vision Core & Vision Goggles — Documentación de la API (v2.0.0)

Referencia técnica para creadores de addons y mods satélites en **Minecraft 1.20.1** (Architectury Forge & Fabric, Java 17).

---

## Tabla de Contenidos

1. [Instalación en Gradle y Descriptores (`mods.toml` / `fabric.mod.json`)](#1-instalación-en-gradle-y-descriptores)
2. [Arquitectura Modular y Separación Cliente / Servidor](#2-arquitectura-modular-y-separación-cliente--servidor)
3. [Módulo 1 — `VisionCoreAPI` & `VisionCoreClientAPI` (`vision_core`)](#3-módulo-1--visioncoreapi--visioncoreclientapi)
   - [3.1. Iluminación Dinámica `GL_RGBA32F` (128 luces, 24 volumétricos, Atlas 4×4 PCF)](#31-iluminación-dinámica-gl_rgba32f)
   - [3.2. Motor de Humo Volumétrico 3D](#32-motor-de-humo-volumétrico-3d)
   - [3.3. Motor CCTV Remoto (`RemoteSceneCodec`, `RemoteSceneWorld`, `RemoteSceneRenderer`, `CoreFeedManager`)](#33-motor-cctv-remoto)
   - [3.4. Sandbox LuaJ y `ClientSuppression`](#34-sandbox-luaj-y-clientsuppression)
4. [Módulo 2 — `VisionGogglesAPI` & `VisionGogglesClientAPI` (`vision_goggles`)](#4-módulo-2--visiongogglesapi--visiongogglesclientapi)
   - [4.1. Estación de Modificación: Minijuegos de Ensamblaje y Rangos (`AssemblyMinigameSpec`, `AssemblyRank`, `AssemblyRankHandler`)](#41-estación-de-modificación-minijuegos-de-ensamblaje-y-rangos)
5. [Ejemplos Concisos de Código Java](#5-ejemplos-concisos-de-código-java)

---

## 1. Instalación en Gradle y Descriptores

Publica ambos artefactos en `mavenLocal()` ejecutando `./gradlew build publishToMavenLocal` en la rama `refactor/vision-core-split`.

- **Requisitos:** Minecraft `1.20.1`, Java `17`, Forge `47.4.16+` / Fabric Loader `0.18.4+` (Architectury `9.2.14`).
- **Coordenadas Maven (`dev.itsrealperson`, versión `2.0.0`):**
  - Solo motor gráfico/luces/humo/CCTV/Lua: `vision-core-common:2.0.0` (no requiere `vision_goggles`).
  - Motor + Gafas/Térmica/EMP/HUD: `vision-core-common:2.0.0` + `vision-goggles-common:2.0.0`.

### `common/build.gradle`

```groovy
repositories { mavenLocal() }

dependencies {
    // Opción A: Solo motor Vision Core (vehículos, humo 3D, CCTV, luces dinámicas, Lua)
    modCompileOnly "dev.itsrealperson:vision-core-common:2.0.0"

    // Opción B: Añadir además Vision Goggles (gafas, módulos, batería, térmica, EMP, HUD)
    modCompileOnly "dev.itsrealperson:vision-goggles-common:2.0.0"
}
```

### `mods.toml` (Forge) y `fabric.mod.json` (Fabric)

```toml
# META-INF/mods.toml (solo vision_core; añade otro bloque con modId="vision_goggles" si usas el Módulo 2)
[[dependencies.mi_addon]]
    modId = "vision_core"
    mandatory = true
    versionRange = "[2.0.0,)"
    ordering = "AFTER"
    side = "BOTH"
```

```json
// fabric.mod.json (añade "vision_goggles": ">=2.0.0" solo si usas el Módulo 2)
"depends": {
  "vision_core": ">=2.0.0"
}
```

---

## 2. Arquitectura Modular y Separación Cliente / Servidor

| Clase | Paquete | Lado | Responsabilidad |
| :--- | :--- | :--- | :--- |
| `VisionCoreAPI` | `dev.itsrealperson.vision_core.api` | **Común** | `MOD_ID = "vision_core"`, `API_VERSION = "2.0.0"`, registro de tablas globales Lua. |
| `VisionCoreClientAPI` | `dev.itsrealperson.vision_core.api` | **Solo Cliente** | Luces dinámicas (`emitCustomSpot`, `emitInfraredSpot`, `emitVehicleBeam`), humo 3D, proveedores NVG y supresión offscreen. |
| `ClientSuppression` | `dev.itsrealperson.vision_core.api` | **Solo Cliente** | Supresión con conteo de referencias por capa (`HUD`, `SHADER`, `VISION_RENDER`, `KEYBINDS`). |
| `RemoteSceneCodec` | `dev.itsrealperson.vision_core.cctv` | **Común** | Codec binario comprimido (`Deflater.BEST_SPEED`) de escenas 3D y snapshots de entidades remotas. |
| `RemoteSceneWorld`, `RemoteSceneRenderer`, `CoreFeedManager` | `dev.itsrealperson.vision_core.client.cctv` | **Solo Cliente** | Mundo virtual `BlockAndTintGetter`, renderizador VBO offscreen (compatible con Embeddium/Iris) y planificador `nanoTime`. |
| `VisionGogglesAPI` | `dev.itsrealperson.vision_goggles.api` | **Común** | Gafas equipadas, módulos, batería, planos de la Estación de Modificación y scripts Lua externos. |
| `VisionGogglesClientAPI` | `dev.itsrealperson.vision_goggles.api` | **Solo Cliente** | Estado óptico local, miras externas, glare NVG, EMP, exclusiones/colores/modificadores térmicos, HUD y delegación a `VisionCoreClientAPI`. |

> **Regla de servidor dedicado:** Nunca importes clases `@Environment(EnvType.CLIENT)` desde paquetes comunes o de servidor. Aíslalas con `EnvExecutor.runInEnv(Env.CLIENT, () -> ...)`.

---

## 3. Módulo 1 — `VisionCoreAPI` & `VisionCoreClientAPI`

### 3.1. Iluminación Dinámica `GL_RGBA32F`

El motor de iluminación de `vision_core` empaqueta los datos de luz en una textura **`GL_RGBA32F` de `10×N` texels** con:
- Hasta **128 luces dinámicas** simultáneas y **24 conos volumétricos**.
- **Atlas de sombras 4×4 (16 shadow maps)** con **Hardware PCF (`sampler2DShadow`)**, *sticky tiles* (asignación persistente sin parpadeos) y **AABB exacto del cono** para *frustum/shadow culling*.

| Método (`VisionCoreClientAPI`) | Descripción |
| :--- | :--- |
| `registerFrameLightEmitter(Consumer<Float> emitter)` | Registra un callback por frame (`partialTick`) invocado al inicio de `LevelRenderer.renderLevel` tras `FlashlightUniforms.beginUpdate`. |
| `emitCustomSpot(Vector3f relPos, Vector3f dir, Vector3f color, float coneInner, float coneOuter, float range, float intensity)` | Emite un foco personalizado en coordenadas relativas a la cámara (`coneInner` = coseno borde exterior, `coneOuter` = coseno núcleo interior). |
| `emitInfraredSpot(Vector3f worldPos, Vector3f direction, Vector3f rgbColor, float beamAngleRad, float range, float intensity)` | Emite un haz/foco IR en coordenadas de mundo con *raycast* automático; solo visible cuando `isNightVisionActive()` es `true`. |
| `emitVehicleBeam(Vec3 pos, Vec3 dir, float range, float outerDegrees, float r, float g, float b, float intensity)` | Helper de una línea para faros de vehículos en coordenadas de mundo. Límites: `range` hasta `MAX_VEHICLE_BEAM_RANGE` (`64.0f`), `outerDegrees` en `[5.0f, 65.0f]`. |
| `registerNightVisionProvider(BooleanSupplier provider)` / `isNightVisionActive()` | Desacopla la detección de visión nocturna (usada para habilitar `emitInfraredSpot`) sin depender de `vision_goggles`. |
| `pushFlashlightSuppression()` / `popFlashlightSuppression()` / `isFlashlightRenderingSuppressed()` | Suprime temporalmente `u_VGLightCount = 0` en pases offscreen (ej. CCTV). Emparejar siempre en `try / finally`. |

**Presets recomendados para `emitVehicleBeam`:**

| Preset | `range` | `outerDegrees` | Color `(r, g, b)` | `intensity` | Uso |
| :--- | :---: | :---: | :---: | :---: | :--- |
| **1 foco largo/ancho** | `56.0f` | `52.0f` | `(1.0f, 0.96f, 0.88f)` | `1.35f` | Vehículo ligero / ahorro de 1 slot de luz |
| **2 focos (cruce / LED)** | `44.0f` | `38.0f` | `(0.92f, 0.97f, 1.0f)` | `1.10f` | Par izquierdo + derecho en faros reales |
| **Reflector / Largo alcance** | `64.0f` | `20.0f` | `(1.0f, 0.98f, 0.92f)` | `1.55f` | Torretas, helicópteros, barcos |

### 3.2. Motor de Humo Volumétrico 3D

Renderizado con textura radial procedural de núcleo 100% opaco, *billboards* en espacio de vista sin deformación y **Lightmap real de Minecraft** (compatible con *True Darkness*, linternas dinámicas y ocultación térmica).

| Método (`VisionCoreClientAPI`) | Descripción |
| :--- | :--- |
| `emitSmokePuffs(int sourceId, double x, double y, double z, boolean restingOnGround, float cloudScale)` | Emite humo 3D anclado al mundo con tinte táctico neutro por defecto (`CoreSmokeSimulator`). |
| `emitSmokePuffs(int sourceId, double x, double y, double z, boolean restingOnGround, float cloudScale, float r, float g, float b)` | Igual al anterior con tinte RGB personalizado en `[0..1]`. |
| `emitSmokePuffs(int sourceId, double x, double y, double z, boolean restingOnGround, int smokeAge, int maxSmokeTicks, float cloudScale, float r, float g, float b)` | Variante temporizada (ej. granadas de humo) con atenuación progresiva según `smokeAge / maxSmokeTicks`. |
| `isOccludedBySmoke(Vec3 from, Vec3 to)` | Devuelve `true` si la línea de visión entre `from` y `to` está bloqueada por nubes de humo activas. |
| `getSmokeImmersionAlpha(Vec3 eyePos)` | Devuelve un alfa suave en `[0..1]` según cuán sumergida está la cámara dentro del humo. |

### 3.3. Motor CCTV Remoto

Motor genérico desacoplado de bloques o paquetes de red específicos, identificado por `long feedKey` o `ResourceLocation`:

- **`RemoteSceneCodec` (Común):** `encodeScene(Scene)` / `decodeScene(byte[])` (volumen por defecto `39×21×39`, paleta de `Block.getId(state)`, luz `(sky << 4) | block`, tintes de bioma, pose de cámara) y `encodeEntities(EntityFrame)` / `decodeEntities(byte[])` (hasta `48` entidades con pose, equipamiento y animaciones). Utilidades: `daylight(long dayTime)`, `skyColor(long dayTime)`.
- **`RemoteSceneWorld` (Cliente):** Implementación ligera de `BlockAndTintGetter` sobre `RemoteSceneCodec.Scene` para hornear mallas de bloques y fluidos sin tocar `ClientLevel` ni `ClientChunkCache`.
- **`RemoteSceneRenderer` (Cliente):** Hornea VBOs (`solidVbo` / `translucentVbo`) y dibuja escenas + entidades interpoladas a ~20 FPS en un `TextureTarget` offscreen (compatible con Embeddium/Sodium y Oculus/Iris).
  - `onSceneReceived(long|Object key, byte[] compressedBytes)`
  - `onEntitiesReceived(long|Object key, byte[] rawBytes)`
  - `getTextureId(long|Object key [, int w, int h])` / `getTextureAspect(long|Object key)`
  - `renderPending(Minecraft mc)` / `hasPendingWork()` / `pruneStale()` / `clear()`
- **`CoreFeedManager` (Cliente):** Gestor de FBOs (`MAX_FEEDS = 16`, `WIDTH = 256`, `HEIGHT = 144`, `FEED_FOV_DEG = 70.0`) y planificador *round-robin* por `System.nanoTime()` con degradación automática si FPS < 30 y enrutamiento automático a `RemoteSceneRenderer` cuando Iris/Oculus está activo.
  - `setNativeCaptureHandler(NativeCaptureHandler)`
  - `touch(long|Object displayKey, long|Object sourceKey, Vec3 displayWorldPos, ...)` / `release(long|Object displayKey)`
  - `clientTick(Minecraft)` / `renderPendingCapture(Minecraft)` / `blitMainTargetToFeeds(Minecraft, List<FeedTarget>, long)` / `clear()`

### 3.4. Sandbox LuaJ y `ClientSuppression`

- **`VisionCoreAPI.registerLuaGlobalTable(String tableName, Map<String, Object> members)`**: Expone una tabla global al sandbox LuaJ usando solo tipos estándar de Java (`Map`, `Supplier`, `Function`, `BiFunction`, primitivos, `String`).
  > **Relocación `shadowJar`:** `vision_core` reloca `org.luaj` a **`dev.itsrealperson.vision_core.shadow.org.luaj`**. Usa `registerLuaGlobalTable` para evitar `NoSuchMethodError` entre mods.
- **`ClientSuppression` (`HUD`, `SHADER`, `VISION_RENDER`, `KEYBINDS`):**
  - `push(Layer, String source)` / `pop(Layer, String source)` / `isActive(Layer)` / `clearSource(String source)` / `clearAll()`.

---

## 4. Módulo 2 — `VisionGogglesAPI` & `VisionGogglesClientAPI`

### `VisionGogglesAPI` (Común / Servidor — `MOD_ID = "vision_goggles"`)

- **Gafas y Visión:** `hasEquippedGoggles(Player)`, `getEquippedGoggles(Player)`, `isGogglesActive(ItemStack)`, `isVisionActive(Player)`, `getActiveVisionMode(Player)`.
- **Módulos:** `hasModuleInstalled(ItemStack, String)`, `hasModule(Player, String)`, `hasModule(ItemStack, ModuleType)`, `installModule(ItemStack, String)`, `registerAddonModule(Item, String)`, `getRegisteredAddonModuleId(Item)`, `getRegisteredAddonModuleItem(String)`, `isRegisteredAddonModule(String)`.
- **Linterna y Batería:** `isFlashlightActive(Player)`, `getActiveFlashlightMode(Player)`, `getBattery(ItemStack)`, `getMaxBattery(ItemStack)`, `getBatteryRatio(ItemStack)`, `drainBattery(ItemStack, int)`.
- **Estación y Lua:** `registerStationBlueprint(StationBlueprints.Blueprint)`, `registerAssemblyRankHandler(String blueprintId, AssemblyRankHandler handler)`, `getAssemblyRankHandler(String blueprintId)`, `registerExternalLuaScript(String fileName, String luaSource)`, `getRegisteredExternalLuaScripts()`, `registerLuaGlobalTable(String, Map<String, Object>)` *(delega a `VisionCoreAPI`)*.

### 4.1. Estación de Modificación: Minijuegos de Ensamblaje y Rangos

Los mods satélites pueden registrar planos declarativos en la Estación de Modificación con mecánicas táctiles dedicadas y hooks de servidor validados por rango (`since 2.1.0`):

| Tipo / Clase | Paquete | Descripción |
| :--- | :--- | :--- |
| `AssemblyMinigameSpec(type, requiredCalibrations, minSessionTicks)` | `dev.itsrealperson.vision_goggles.api` | Especificación declarativa adjunta a `StationBlueprints.Blueprint`. Helper: `AssemblyMinigameSpec.of(type, requiredCalibrations)` (`minSessionTicks = 0` usa la fórmula mínima del servidor). |
| `AssemblyMinigameType` | `dev.itsrealperson.vision_goggles.api` | Flujo de pasos 2 y 3 del minijuego (ver tabla inferior). |
| `AssemblyRank` | `dev.itsrealperson.vision_goggles.api` | Constantes canónicas de rango (`C = 0`, `B = 1`, `A = 2`, `S = 3`) y formateador `AssemblyRank.letter(byte)`. |
| `AssemblyRankHandler` | `dev.itsrealperson.vision_goggles.api` | Interfaz funcional de servidor `void apply(ServerPlayer player, ItemStack result, byte validatedRank)` invocada tras validar el rango en servidor. |
| `VisionGogglesAPI.registerAssemblyRankHandler(blueprintId, handler)` | `dev.itsrealperson.vision_goggles.api` | Registra un `AssemblyRankHandler` para un `blueprintId` exacto (thread-safe durante la inicialización del mod). |

**Tipos de `AssemblyMinigameType` disponibles:**

| Tipo | Paso 2 | Paso 3 | Uso recomendado |
| :--- | :--- | :--- | :--- |
| `GOGGLES` | Soldadura PCB (18 nodos) | Calibración de lentes ópticos | Gafas tácticas / visores |
| `FLASHLIGHT` | Soldadura PCB (chasis horizontal) | Calibración de reflector | Linternas / láseres tácticos |
| `DRONE` | Balanceo de 4 rotores RPM | Telemetría / giroscopio | Drones / UAVs |
| `DATALINK` | Cableado de bus de 3 líneas + SYNC | Sintonización de frecuencia RF | Radios / enlaces tácticos |
| `ORDNANCE` | Dosificación de carga (`Pólvora` o `Energía` EMP/plasma, 2 rondas) | Secuencia de corte de 3 cables de espoleta (2 rondas) | Granadas, cargas, munición especial (Rango S otorga `+1 unidad` si `ordnanceYieldBonus` está activo) |
| `CAMERA` | Calibración PTZ (visor con retícula y 3 anillos objetivo con temblor de servo, sostener `0.6s`) | Calibración óptica estándar de lentes | Cámaras CCTV, torretas ópticas, módulos de vigilancia |
| `ANTENNA` | Alineación de plato parabólico RF (arrastre circular para Azimut y Elevación, `RSSI >= 0.90` sostenido `0.7s`) | Sintonización de frecuencia RF estándar (`FRECUENCIA`) | Antenas direccionales, repetidores, radares |

### `VisionGogglesClientAPI` (Solo Cliente)

- **Estado Óptico y Miras Externas:** `setExternalVisionOverride(VisionMode [, float scopeRadius])`, `setExternalVisionScopeBounds(centerU, centerV, radiusU, radiusV)`, `clearExternalVisionScopeBounds()`, `isVisionActive()`, `isNightVisionActive()`, `isThermalActive()`, `isThermalShaderActive()`, `isBiometricActive()`, `isHydroActive()`, `getActiveVisionMode()`, `getBatteryPercent()`, `isZoomActive()`, `getZoomFactor()`.
- **Glare y EMP:** `triggerOpticalGlare(float intensity)`, `triggerNvgGlare(float intensity)`, `setExternalShortCircuitIntensity(float intensity)` (`[0.0f, 1.0f]`, efecto de cortocircuito sin apagar las gafas), `getExternalShortCircuitIntensity()`.
- **Visión Térmica:**
  - `registerThermalExcludedEntity(Predicate<LivingEntity>)` — excluye entidades frías (drones, torretas, robots) de `ThermalMask` y `emits_heat`.
  - `registerThermalEntityModifier(BiFunction<LivingEntity, Float, Float>)` — ajusta la firma de calor `[0..1]`.
  - `registerThermalEntityColorOverride(Predicate<LivingEntity>, ToIntFunction<LivingEntity>)` y `registerThermalEntityColorOverride(Function<LivingEntity, Integer>)` — sobrescribe el color térmico `0xRRGGBB`.
- **HUD y Supresión:** `registerHudOverlayLayer(BiConsumer<GuiGraphics, Float> | IHudModule | HudOverlayLayer)`, `pushSuppression` / `popSuppression` / `isSuppressed` / `clearSuppressionSource` *(delegan a `ClientSuppression`)*.
- **Compatibilidad hacia `vision_core`:** `registerFrameLightEmitter`, `emitCustomSpot`, `emitInfraredSpot`, `emitVehicleBeam`, `pushFlashlightSuppression`, `popFlashlightSuppression`, `isFlashlightRenderingSuppressed` delegan directamente a `VisionCoreClientAPI`.

---

## 5. Ejemplos Concisos de Código Java

### 5.1. Faros de Vehículo (1 foco largo/ancho y 2 focos) — Solo `vision_core`

```java
VisionCoreClientAPI.registerFrameLightEmitter(partialTick -> {
    for (MyVehicle v : activeVehicles()) {
        Vec3 fwd = v.getForwardVector(partialTick);

        // Opción A: 1 foco central largo y ancho (ahorra slots de luz)
        Vec3 nose = v.getPosition(partialTick).add(0, 1.1, 0).add(fwd.scale(1.8));
        VisionCoreClientAPI.emitVehicleBeam(nose, fwd, 56.0f, 52.0f, 1.0f, 0.96f, 0.88f, 1.35f);

        // Opción B: 2 focos independientes (izquierdo y derecho)
        // Vec3 right = fwd.cross(new Vec3(0, 1, 0)).normalize();
        // VisionCoreClientAPI.emitVehicleBeam(nose.add(right.scale(-0.75)), fwd, 44.0f, 38.0f, 0.92f, 0.97f, 1.0f, 1.10f);
        // VisionCoreClientAPI.emitVehicleBeam(nose.add(right.scale( 0.75)), fwd, 44.0f, 38.0f, 0.92f, 0.97f, 1.0f, 1.10f);
    }
});
```

### 5.2. Humo Volumétrico 3D — Solo `vision_core`

```java
// En clientTick de tu entidad/granada:
VisionCoreClientAPI.emitSmokePuffs(
    grenade.getId(), grenade.getX(), grenade.getY(), grenade.getZ(),
    grenade.onGround(), grenade.getSmokeAge(), 320, 1.0f,
    0.92f, 0.96f, 1.0f // RGB en [0..1]
);

// Consultar oclusión óptica o inmersión de cámara:
boolean blocked = VisionCoreClientAPI.isOccludedBySmoke(eyePos, targetPos);
float fogAlpha  = VisionCoreClientAPI.getSmokeImmersionAlpha(eyePos);
```

### 5.3. Feed CCTV Remoto — Solo `vision_core`

```java
// Al recibir bytes comprimidos del servidor (codificados con RemoteSceneCodec.encodeScene/encodeEntities):
RemoteSceneRenderer.onSceneReceived(cameraPos.asLong(), sceneBytes);
RemoteSceneRenderer.onEntitiesReceived(cameraPos.asLong(), entityBytes);

// Al dibujar tu monitor/pantalla cliente:
int glTexId = RemoteSceneRenderer.getTextureId(cameraPos.asLong(), 384, 216);
if (glTexId > 0) {
    RenderSystem.setShaderTexture(0, glTexId);
    // dibujar quad del monitor
}
```

### 5.4. Térmica y EMP — `vision_goggles`

```java
// Excluir drones mecánicos de la firma térmica y teñir entidades especiales:
VisionGogglesClientAPI.registerThermalExcludedEntity(e -> e instanceof MyDroneEntity);
VisionGogglesClientAPI.registerThermalEntityColorOverride(
    e -> e instanceof MyReactorMob,
    e -> 0x00FFFF // cian brillante
);

// Interferencia EMP progresiva sin apagar las gafas:
VisionGogglesClientAPI.setExternalShortCircuitIntensity(empStrength01);
```

### 5.5. Tabla Global Lua (Sin dependencia de `org.luaj`) — Solo `vision_core`

```java
VisionCoreAPI.registerLuaGlobalTable("my_addon", Map.of(
    "version", "1.0.0",
    "getThreatLevel", (Supplier<Double>) () -> currentThreatLevel(),
    "ping", (Function<String, Boolean>) target -> sendPing(target)
));
```

### 5.6. Plano de Estación de Modificación + `AssemblyRankHandler` — `vision_goggles`

```java
// En la inicialización común de tu addon:
StationBlueprints.Blueprint ptzCameraBp = new StationBlueprints.Blueprint(
    "my_addon:ptz_dome_camera",
    MyItems.PTZ_DOME_CAMERA,
    "category.my_addon.surveillance",
    List.of(
        new StationBlueprints.IngredientReq(() -> Items.IRON_INGOT, 4),
        new StationBlueprints.IngredientReq(() -> Items.SPYGLASS, 1),
        new StationBlueprints.IngredientReq(() -> Items.REDSTONE, 2)
    ),
    false,
    1,
    AssemblyMinigameSpec.of(AssemblyMinigameType.CAMERA, 2)
);
VisionGogglesAPI.registerStationBlueprint(ptzCameraBp);

// Hook de servidor ejecutado tras validar el rango (C=0, B=1, A=2, S=3):
VisionGogglesAPI.registerAssemblyRankHandler("my_addon:ptz_dome_camera", (player, result, rank) -> {
    result.getOrCreateTag().putString("CalibrationGrade", AssemblyRank.letter(rank));
    if (rank == AssemblyRank.S) {
        result.getOrCreateTag().putFloat("OpticsZoomBonus", 1.25f);
    }
});
```
