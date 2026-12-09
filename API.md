# Vision Goggles — Documentación Oficial de la API (v2.0.0)

Guía de referencia técnica y práctica para creadores de addons y mods satélites compatibles con **Vision Goggles** (Minecraft 1.20.1, Architectury Forge & Fabric, Java 17).

> **Política de estabilidad:** La API pública en `dev.itsrealperson.vision_goggles.api` es estable desde la versión `2.0.0`. Cualquier cambio incompatible futuro se marcará primero con `@Deprecated(since = "<versión>", forRemoval = true)` y se mantendrá durante al menos un ciclo de versión menor antes de su eliminación.

---

## Tabla de Contenidos

1. [Instalación y Dependencia en Gradle](#1-instalación-y-dependencia-en-gradle)
2. [Separación Cliente vs. Servidor](#2-separación-cliente-vs-servidor)
3. [Referencia de `VisionGogglesAPI` (Común / Servidor)](#3-referencia-de-visiongogglesapi-común--servidor)
4. [Referencia de `VisionGogglesClientAPI` (Solo Cliente)](#4-referencia-de-visiongogglesclientapi-solo-cliente)
5. [Referencia de `ClientSuppression` (Supresión por Capas)](#5-referencia-de-clientsuppression-supresión-por-capas)
6. [Ejemplos Completos de Código Java](#6-ejemplos-completos-de-código-java)

---

## 1. Instalación y Dependencia en Gradle

Vision Goggles se publica en tu repositorio local de Maven (`mavenLocal()`) al ejecutar `./gradlew build publishToMavenLocal` en el proyecto principal.

### Requisitos
- **Minecraft:** `1.20.1`
- **Java:** `17`
- **Loaders soportados:** Forge `47.4.16+` / Fabric Loader `0.18.4+` (Architectury `9.2.14`)
- **Coordenadas Maven:**
  - Grupo: `dev.itsrealperson`
  - Artefacto común: `vision-goggles-common`
  - Versión: `2.0.0`

### Configuración en `build.gradle` (Proyecto Architectury)

```groovy
repositories {
    mavenLocal()
}
```

En `common/build.gradle`:

```groovy
dependencies {
    modCompileOnly "dev.itsrealperson:vision-goggles-common:2.0.0"
}
```

En `forge/build.gradle` y `fabric/build.gradle` (si necesitas compilar o probar con el mod en tiempo de ejecución):

```groovy
dependencies {
    // Compilación contra la API común
    modCompileOnly "dev.itsrealperson:vision-goggles-common:2.0.0"

    // Opcional: si deseas cargar el mod en runClient/runServer
    // modLocalRuntime "dev.itsrealperson:vision-goggles-forge:2.0.0"  // en forge/
    // modLocalRuntime "dev.itsrealperson:vision-goggles-fabric:2.0.0" // en fabric/
}
```

### Nota importante sobre `shadowJar` y Lua (`org.luaj`)

Vision Goggles empaqueta LuaJ 3.0.1 relocando el paquete `org.luaj` a `dev.itsrealperson.vision_goggles.shadow.org.luaj` dentro de su JAR final.

- **Recomendado:** Usa siempre `VisionGogglesAPI.registerLuaGlobalTable(String, Map<String, Object>)`, que solo utiliza tipos estándar de Java (`Map`, `Supplier`, `Function`, `BiFunction`, primitivos y `String`). Esto evita cualquier `NoSuchMethodError` o conflicto de clases en tiempo de ejecución.
- **Si tu addon también incluye `org.luaj`:** Añade la misma regla de relocación en tu tarea `shadowJar` o evita exponer tipos `org.luaj.vm2.*` en tus puentes hacia Vision Goggles:

```groovy
shadowJar {
    relocate 'org.luaj', 'dev.itsrealperson.vision_goggles.shadow.org.luaj'
}
```

---

## 2. Separación Cliente vs. Servidor

| Clase | Paquete | Lado | Uso principal |
| :--- | :--- | :--- | :--- |
| `VisionGogglesAPI` | `dev.itsrealperson.vision_goggles.api` | **Común (Cliente y Servidor)** | Consultar gafas equipadas, batería, módulos, registrar ítems de módulos, planos de la Estación de Modificación y scripts/tablas Lua. Nunca importa `net.minecraft.client.*`. |
| `VisionGogglesClientAPI` | `dev.itsrealperson.vision_goggles.api` | **Solo Cliente (`@Environment(EnvType.CLIENT)`)** | Estado óptico local, overrides de mira/visor externo, focos IR y personalizados, deslumbramiento NVG, interferencia EMP, exclusiones/colores/modificadores térmicos, capas HUD y supresión cliente. |
| `ClientSuppression` | `dev.itsrealperson.vision_goggles.api` | **Solo Cliente** | Registro de supresión con conteo de referencias por capa (`HUD`, `SHADER`, `VISION_RENDER`, `KEYBINDS`). |

> **Regla de seguridad en servidor dedicado:** Nunca referencies ni importes `VisionGogglesClientAPI` o `ClientSuppression` desde código común o de servidor. En Architectury, aísla las llamadas cliente detrás de `EnvExecutor.runInEnv(Env.CLIENT, () -> ...)` o en tu clase inicializadora de cliente.

---

## 3. Referencia de `VisionGogglesAPI` (Común / Servidor)

**Constante pública:**
- `public static final String MOD_ID = "vision_goggles"`

**Seguridad de hilos:** Los métodos de registro (`registerAddonModule`, `registerExternalLuaScript`, `registerLuaGlobalTable`, `registerStationBlueprint`) son *thread-safe* y pueden invocarse durante la inicialización del mod. Los métodos que leen o modifican `Player` o `ItemStack` deben ejecutarse en el hilo propietario del juego (servidor o cliente).

### 3.1. Estado de Gafas y Visión

| Método | Parámetros | Retorno | Descripción |
| :--- | :--- | :--- | :--- |
| `hasEquippedGoggles(Player player)` | `player`: jugador (puede ser `null`) | `boolean` | Devuelve `true` si el jugador lleva gafas equipadas en el slot de cabeza (`EquipmentSlot.HEAD`) o en Curios/Accessories. |
| `getEquippedGoggles(Player player)` | `player`: jugador (puede ser `null`) | `ItemStack` | Devuelve el `ItemStack` de las gafas equipadas, o `ItemStack.EMPTY` si no lleva ninguna. |
| `isGogglesActive(ItemStack stack)` | `stack`: stack de gafas | `boolean` | Devuelve `true` si el stack es un `VisionGogglesItem` y tiene el flag NBT activo encendido. |
| `isVisionActive(Player player)` | `player`: jugador | `boolean` | Devuelve `true` si el jugador tiene gafas equipadas, encendidas y con batería `> 0`. |
| `getActiveVisionMode(Player player)` | `player`: jugador | `VisionMode` (nullable) | Devuelve el modo óptico activo (`NIGHT_VISION`, `THERMAL`, `HYDRO`, `BIOMETRIC`), o `null` si la visión está apagada. |

### 3.2. Módulos e Instalación

| Método | Parámetros | Retorno | Descripción |
| :--- | :--- | :--- | :--- |
| `hasModuleInstalled(ItemStack stack, String moduleId)` | `stack`: gafas<br>`moduleId`: ID completo o corto | `boolean` | Comprueba si el stack tiene instalado un módulo de hardware, addon o Lua. |
| `hasModule(Player player, String moduleId)` | `player`: jugador<br>`moduleId`: ID del módulo | `boolean` | Comprueba si las gafas equipadas del jugador contienen `moduleId` (incluidos módulos utilitarios de `ModularGogglesItem`). |
| `hasModule(ItemStack stack, ModuleType type)` | `stack`: gafas modulares<br>`type`: `ModuleType` (`SOLAR`, `ZOOM`, `SONAR`, `BATTERY_EXPANSION`, `FLASHLIGHT`) | `boolean` | Comprueba si el stack modular tiene instalado un `ModuleType` nativo. |
| `installModule(ItemStack stack, String moduleId)` | `stack`: gafas (modificado in-place)<br>`moduleId`: ID del módulo | `boolean` | Intenta instalar un módulo en unas `ModularGogglesItem` (o un módulo de addon registrado en cualquier `VisionGogglesItem`) si es compatible y hay espacio. |
| `registerAddonModule(Item item, String moduleId)` | `item`: ítem del módulo<br>`moduleId`: ID canónico (ej. `"mi_addon:lidar"`) | `void` | Registra un ítem de módulo externo para que pueda instalarse y extraerse en la Estación de Modificación. |
| `getRegisteredAddonModuleId(Item item)` | `item`: ítem a consultar | `String` (nullable) | Devuelve el ID registrado para `item`, o `null` si no está registrado. |
| `getRegisteredAddonModuleItem(String moduleId)` | `moduleId`: ID (`namespace:path` o `path`) | `Item` (nullable) | Devuelve el `Item` registrado para `moduleId`, o `null`. |
| `isRegisteredAddonModule(String moduleId)` | `moduleId`: ID del módulo | `boolean` | Devuelve `true` si `moduleId` fue registrado mediante `registerAddonModule`. |

### 3.3. Linterna y Batería

| Método | Parámetros | Retorno | Descripción |
| :--- | :--- | :--- | :--- |
| `isFlashlightActive(Player player)` | `player`: jugador | `boolean` | Devuelve `true` si el jugador tiene una Linterna Táctica activa (mano o torso) o un módulo de linterna modular encendido con batería. |
| `getActiveFlashlightMode(Player player)` | `player`: jugador | `FlashlightMode` (nullable) | Devuelve el modo activo de linterna del jugador, o `null` si está apagada. |
| `getBattery(ItemStack stack)` | `stack`: gafas o linterna | `int` | Carga actual de batería (no negativa). Si aún no existe NBT de batería, devuelve `getMaxBattery(stack)`. |
| `getMaxBattery(ItemStack stack)` | `stack`: gafas o linterna | `int` | Capacidad máxima de batería, o `0` si el ítem no es soportado. |
| `getBatteryRatio(ItemStack stack)` | `stack`: gafas o linterna | `float` | Carga normalizada en `[0.0f, 1.0f]`. |
| `drainBattery(ItemStack stack, int amount)` | `stack`: ítem a modificar<br>`amount`: unidades positivas a restar | `boolean` | Consume batería del stack. Devuelve `true` si se drenó energía, `false` si ya estaba vacía o era inválida. |

### 3.4. Estación de Modificación y Scripts Lua

| Método | Parámetros | Retorno | Descripción |
| :--- | :--- | :--- | :--- |
| `registerStationBlueprint(StationBlueprints.Blueprint blueprint)` | `blueprint`: definición del plano 3D | `void` | Registra un plano de ensamblaje 3D personalizado en la Estación de Modificación. |
| `registerExternalLuaScript(String fileName, String luaSource)` | `fileName`: nombre del archivo (añade `.lua` si falta)<br>`luaSource`: código Lua | `void` | Registra un script Lua externo para que `LuaModuleManager` lo escriba en la carpeta de scripts y lo cargue al iniciar/recargar. |
| `getRegisteredExternalLuaScripts()` | — | `Map<String, String>` | Vista inmodificable de todos los scripts Lua externos registrados por addons. |
| `registerLuaGlobalTable(String tableName, Map<String, Object> members)` | `tableName`: nombre global en Lua<br>`members`: mapa de claves a valores/callbacks Java | `void` | Expone una tabla global en el motor Lua usando solo tipos estándar de Java (`Map`, `Supplier`, `Function`, etc.), sin exponer clases relocadas de LuaJ. |

---

## 4. Referencia de `VisionGogglesClientAPI` (Solo Cliente)

**Seguridad de hilos:** Los métodos de registro (`registerFrameLightEmitter`, `registerThermalEntityModifier`, `registerThermalEntityColorOverride`, `registerThermalExcludedEntity`, `registerHudOverlayLayer`) usan `CopyOnWriteArrayList` y son seguros durante la inicialización del cliente. Las consultas ópticas y emisión de luces deben ejecutarse en el hilo de render/tick del cliente.

### 4.1. Estado Óptico Local, Batería y Zoom

| Método | Parámetros | Retorno | Descripción |
| :--- | :--- | :--- | :--- |
| `isVisionActive()` | — | `boolean` | `true` si el visor local está bajado con un modo activo o existe un override externo activo. |
| `isNightVisionActive()` | — | `boolean` | `true` si el modo activo (visor u óptica externa) es `VisionMode.NIGHT_VISION`. Alias: `isLocalNightVisionActive()`. |
| `isThermalActive()` | — | `boolean` | `true` si el modo activo es `VisionMode.THERMAL` o el shader térmico está activo. Alias: `isLocalThermalActive()`. |
| `isThermalShaderActive()` | — | `boolean` | `true` si el `PostChain` térmico está activo actualmente. |
| `isBiometricActive()` | — | `boolean` | `true` si el modo activo es `VisionMode.BIOMETRIC`. |
| `isHydroActive()` | — | `boolean` | `true` si el modo activo es `VisionMode.HYDRO`. |
| `getActiveVisionMode()` | — | `VisionMode` (nullable) | Devuelve el `VisionMode` activo en el cliente local, o `null` si está inactivo. Alias: `getLocalActiveMode()`. |
| `getBatteryPercent()` | — | `float` | Porcentaje actual de batería de las gafas del jugador local en `[0.0, 100.0]`. |
| `isZoomActive()` | — | `boolean` | `true` si el zoom óptico local está activado. |
| `getZoomFactor()` | — | `float` | Factor de aumento actual (`1.0f` sin zoom). |

### 4.2. Override de Visión Externa (Miras de Armas / Ópticas)

Permite que un mod externo active un modo óptico completo o recortado a una lente circular/elíptica sin alterar el resto de la pantalla ni el lightmap del mundo.

| Método | Parámetros | Retorno | Descripción |
| :--- | :--- | :--- | :--- |
| `setExternalVisionOverride(@Nullable VisionMode mode)` | `mode`: modo a forzar o `null` para limpiar | `void` | Activa un override óptico a pantalla completa (`scopeRadius = 0.0f`). |
| `setExternalVisionOverride(@Nullable VisionMode mode, float scopeRadius)` | `mode`: modo o `null`<br>`scopeRadius`: radio normalizado (`> 0.0f` recorta a lente circular) | `void` | Activa un override óptico con apertura circular/elíptica. Pasar `null` restaura la visión normal. |
| `setExternalVisionScopeBounds(float centerU, float centerV, float radiusU, float radiusV)` | Coordenadas UV OpenGL `[0.0, 1.0]` | `void` | Actualiza en vivo el centro y semiejes de la lente para el frame actual (ideal para miras 3D con retroceso). |
| `clearExternalVisionScopeBounds()` | — | `void` | Restablece los límites UV dinámicos al centro `(0.5, 0.5)` y usa el radio escalar de respaldo. |
| `getExternalVisionOverride()` | — | `VisionMode` (nullable) | Devuelve el override óptico externo activo, o `null`. |
| `getExternalVisionScopeRadius()` | — | `float` | Radio de la máscara circular (`0.0f` = pantalla completa). Alias: `getExternalScopeRadius()`. |
| `getExternalScopeCenterU()` / `getExternalScopeCenterV()` | — | `float` | Centro UV X/Y de la lente activa (por defecto `0.5f`). |
| `getExternalScopeRadiusU()` / `getExternalScopeRadiusV()` | — | `float` | Semieje horizontal/vertical UV de la lente (`0.0f` si usa radio escalar). |

### 4.3. Deslumbramiento NVG e Interferencia EMP / Cortocircuito

| Método | Parámetros | Retorno | Descripción |
| :--- | :--- | :--- | :--- |
| `triggerOpticalGlare(float intensity)` | `intensity`: intensidad `> 0.0f` | `void` | Dispara un destello/deslumbramiento óptico inmediato en NVG (láseres IR, bengalas, explosiones). |
| `triggerNvgGlare(float intensity)` | `intensity`: intensidad `> 0.0f` | `void` | Dispara un pulso de deslumbramiento tipo fogonazo de arma (`triggerMuzzleFlash`). |
| `setExternalShortCircuitIntensity(float intensity)` | `intensity`: valor acotado a `[0.0f, 1.0f]` | `void` | Aplica interferencia electrónica tipo cortocircuito/EMP sin apagar las gafas (`0.0f` la desactiva). |
| `getExternalShortCircuitIntensity()` | — | `float` | Devuelve la intensidad actual de interferencia externa en `[0.0f, 1.0f]`. |

### 4.4. Iluminación Dinámica, Haces IR y Focos Personalizados

| Método | Parámetros | Retorno | Descripción |
| :--- | :--- | :--- | :--- |
| `registerFrameLightEmitter(Consumer<Float> emitter)` | `emitter`: callback que recibe `partialTick` | `void` | Registra un emisor por frame invocado justo después de `FlashlightUniforms.beginUpdate(...)`. Recomendado para interpolación exacta por frame. |
| `emitInfraredSpot(Vector3f worldPos, Vector3f direction, Vector3f rgbColor, float beamAngleRad, float range, float intensity)` | `worldPos`: origen en mundo<br>`direction`: dirección<br>`rgbColor`: color RGB lineal<br>`beamAngleRad`: ángulo del haz en radianes<br>`range`: alcance en bloques<br>`intensity`: intensidad | `void` | Emite un haz infrarrojo colimado visible **solo cuando `isNightVisionActive()` es `true`**. Realiza raycast contra bloques sólidos para recortar el alcance. Si se llama fuera de `registerFrameLightEmitter`, se encola para el siguiente frame. |
| `emitCustomSpot(Vector3f relPos, Vector3f dir, Vector3f color, float coneInner, float coneOuter, float range, float intensity)` | `relPos`: posición relativa a la cámara<br>`dir`: dirección normalizada<br>`color`: RGB lineal<br>`coneInner`: coseno del borde exterior de penumbra<br>`coneOuter`: coseno del núcleo interior<br>`range`: alcance<br>`intensity`: intensidad | `void` | Emite un foco personalizado visible directamente en `FlashlightUniforms` (equivalente público a `FlashlightUniforms.addCustomSpot`). |
| `pushFlashlightSuppression()` / `popFlashlightSuppression()` | — | `void` | Suprime temporalmente los uniforms de linterna (`VisionFlashlightCount = 0`) para pases offscreen aislados (ej. cámaras CCTV). Emparejar siempre en un bloque `try / finally`. |
| `isFlashlightRenderingSuppressed()` | — | `boolean` | Devuelve `true` mientras exista una supresión de linterna activa. |

### 4.5. Visión Térmica (Exclusiones, Modificadores y Colores)

| Método | Parámetros | Retorno | Descripción |
| :--- | :--- | :--- | :--- |
| `registerThermalExcludedEntity(Predicate<LivingEntity> matcher)` | `matcher`: predicado que devuelve `true` para entidades frías | `void` | Excluye entidades de la emisión térmica (drones, torretas, robots). Se omiten en `ThermalMask` y reportan `emits_heat = false` en el escáner Lua. |
| `isThermalExcludedEntity(LivingEntity entity)` | `entity`: entidad a evaluar | `boolean` | Devuelve `true` si algún predicado excluye a `entity` de la emisión térmica. |
| `registerThermalEntityModifier(BiFunction<LivingEntity, Float, Float> modifier)` | `modifier`: `(entity, baseHeat) -> modifiedHeat` | `void` | Modifica la firma de calor base de una entidad antes de renderizarla en la máscara térmica. |
| `applyThermalEntityModifiers(LivingEntity entity, float baseHeat)` | `entity`: entidad<br>`baseHeat`: calor base `[0.0f, 1.0f]` | `float` | Evalúa todos los modificadores registrados y acota el resultado a `[0.0f, 1.0f]`. |
| `registerThermalEntityColorOverride(Predicate<LivingEntity> matcher, ToIntFunction<LivingEntity> colorProvider)` | `matcher`: filtro de entidad<br>`colorProvider`: devuelve `0xRRGGBB` | `void` | Sobrescribe el color RGB térmico para entidades que cumplan `matcher`. |
| `registerThermalEntityColorOverride(Function<LivingEntity, Integer> override)` | `override`: `entity -> 0xRRGGBB` o `null` | `void` | Sobrecarga de función única; devuelve `null` si no aplica a la entidad. |
| `resolveThermalEntityColorOverride(LivingEntity entity)` | `entity`: entidad a evaluar | `Integer` (nullable) | Resuelve el primer color `0xRRGGBB` personalizado que coincida, o `null`. |

### 4.6. Capas de HUD Personalizadas

| Método / Interfaz | Parámetros | Retorno | Descripción |
| :--- | :--- | :--- | :--- |
| `registerHudOverlayLayer(BiConsumer<GuiGraphics, Float> layer)` | `layer`: `(guiGraphics, partialTicks)` | `void` | Registra una capa HUD sencilla renderizada cuando el visor local está activo. |
| `registerHudOverlayLayer(IHudModule layer)` | `layer`: implementación de `IHudModule` | `void` | Registra un módulo HUD completo con control condicional `shouldRender(player, goggles)`. |
| `registerHudOverlayLayer(HudOverlayLayer renderer)` | `renderer`: `(gui, goggles, partialTicks, width, height)` | `void` | Sobrecarga funcional que renderiza siempre que las gafas estén activas. |

### 4.7. Supresión de Subsistemas Cliente (Atajos en `VisionGogglesClientAPI`)

| Método | Parámetros | Retorno | Descripción |
| :--- | :--- | :--- | :--- |
| `pushSuppression(ClientSuppression.Layer layer, String source)` | `layer`: capa a suprimir<br>`source`: ID del mod llamador | `void` | Incrementa el contador de supresión para `layer` atribuido a `source`. |
| `popSuppression(ClientSuppression.Layer layer, String source)` | `layer`: capa<br>`source`: ID del mod | `void` | Decrementa el contador de supresión para `layer` y `source`. |
| `isSuppressed(ClientSuppression.Layer layer)` | `layer`: capa a consultar | `boolean` | Devuelve `true` si al menos una fuente está suprimiendo `layer`. |
| `clearSuppressionSource(String source)` | `source`: ID del mod | `void` | Limpia todas las supresiones retenidas por `source` en todas las capas. |

---

## 5. Referencia de `ClientSuppression` (Supresión por Capas)

`ClientSuppression` es un registro cliente *thread-safe* con conteo de referencias pensado para addons que toman el control de la pantalla (drones FPV, cámaras remotas, torretas). Varias fuentes pueden suprimir la misma capa simultáneamente; la capa permanece suprimida hasta que todas hagan `pop`.

### Enum `ClientSuppression.Layer`
- `HUD`: Oculta el HUD propio de Vision Goggles (batería, biométrico, capas Lua).
- `SHADER`: Desactiva el `PostChain` de posprocesado (NVG, térmica, etc.).
- `VISION_RENDER`: Suprime estado de render de visión (lightmap, visor, oclusión de mano en 1ra persona).
- `KEYBINDS`: Bloquea atajos de teclado de Vision Goggles (activar visor, zoom, linterna, menú radial).

### Métodos estáticos
- `ClientSuppression.push(Layer layer, String source)`
- `ClientSuppression.pop(Layer layer, String source)`
- `ClientSuppression.isActive(Layer layer)`
- `ClientSuppression.clearSource(String source)`
- `ClientSuppression.clearAll()`

---

## 6. Ejemplos Completos de Código Java

### 6.1. Inicialización Común: Módulo de Addon + Tabla Global Lua

```java
package com.ejemplo.miaddon;

import dev.itsrealperson.vision_goggles.api.VisionGogglesAPI;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

public final class MiAddonCommonIntegration {

    public static final String ADDON_ID = "mi_addon";
    public static final String LIDAR_MODULE_ID = ADDON_ID + ":lidar";

    public static void init(Item lidarModuleItem) {
        // 1. Registrar ítem instalable en la Estación de Modificación
        VisionGogglesAPI.registerAddonModule(lidarModuleItem, LIDAR_MODULE_ID);

        // 2. Exponer tabla global en Lua sin depender de org.luaj
        VisionGogglesAPI.registerLuaGlobalTable("mi_addon", Map.of(
                "version", "1.0.0",
                "getWindSpeed", (Supplier<Double>) () -> 4.25,
                "formatRange", (Function<Object, String>) dist -> String.format("%.1f m", ((Number) dist).doubleValue())
        ));
    }

    public static boolean puedeUsarLidar(Player player) {
        ItemStack goggles = VisionGogglesAPI.getEquippedGoggles(player);
        return VisionGogglesAPI.isVisionActive(player)
                && VisionGogglesAPI.hasModuleInstalled(goggles, LIDAR_MODULE_ID)
                && VisionGogglesAPI.drainBattery(goggles, 2);
    }
}
```

### 6.2. Inicialización Cliente: Foco Táctico IR, Exclusión Térmica, EMP y Supresión

```java
package com.ejemplo.miaddon.client;

import dev.itsrealperson.vision_goggles.api.ClientSuppression;
import dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

public final class MiAddonClientIntegration {

    private static final String SOURCE_ID = "mi_addon";

    public static void initClient() {
        // 1. Excluir drones/robots de la visión térmica (emits_heat = false)
        VisionGogglesClientAPI.registerThermalExcludedEntity(
                entity -> entity.getType().toShortString().contains("drone")
        );

        // 2. Color térmico personalizado (ej. entidades marcadas en cian brillante)
        VisionGogglesClientAPI.registerThermalEntityColorOverride(
                entity -> entity.getTags().contains("mi_addon_aliado"),
                entity -> 0x00FFFF
        );

        // 3. Emitir foco táctico IR por frame (solo visible bajo Visión Nocturna)
        VisionGogglesClientAPI.registerFrameLightEmitter(partialTick -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || !VisionGogglesClientAPI.isNightVisionActive()) {
                return;
            }
            Vec3 eye = mc.player.getEyePosition(partialTick);
            Vec3 look = mc.player.getViewVector(partialTick);

            VisionGogglesClientAPI.emitInfraredSpot(
                    new Vector3f((float) eye.x, (float) eye.y, (float) eye.z),
                    new Vector3f((float) look.x, (float) look.y, (float) look.z),
                    new Vector3f(0.85f, 1.0f, 0.85f),
                    (float) Math.toRadians(12.0), // ángulo del haz
                    48.0f,                        // alcance en bloques
                    1.35f                         // intensidad
            );
        });
    }

    // 4. Disparar interferencia EMP temporal (llamar cada tick cliente y decaer hasta 0.0f)
    public static void aplicarInterferenciaEmp(float intensidad) {
        VisionGogglesClientAPI.setExternalShortCircuitIntensity(intensidad);
        if (intensidad > 0.7f) {
            VisionGogglesClientAPI.triggerOpticalGlare(intensidad);
        }
    }

    // 5. Suprimir HUD y shader de Vision Goggles al abrir cámara remota
    public static void abrirCamaraRemota() {
        VisionGogglesClientAPI.pushSuppression(ClientSuppression.Layer.HUD, SOURCE_ID);
        VisionGogglesClientAPI.pushSuppression(ClientSuppression.Layer.SHADER, SOURCE_ID);
        VisionGogglesClientAPI.pushSuppression(ClientSuppression.Layer.KEYBINDS, SOURCE_ID);
    }

    public static void cerrarCamaraRemota() {
        VisionGogglesClientAPI.clearSuppressionSource(SOURCE_ID);
    }
}
```
