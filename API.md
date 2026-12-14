🌐 **Español** | [English](API-EN)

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
| `emitVehicleBeam(Vec3 pos, Vec3 dir, float range, float outerDegrees, float r, float g, float b, float intensity)` | `pos`: origen en coordenadas de mundo<br>`dir`: dirección en mundo (normalizada automáticamente)<br>`range`: alcance en bloques (`1–64m`)<br>`outerDegrees`: semiángulo exterior en grados (`5°–65°`)<br>`r, g, b`: RGB lineal<br>`intensity`: intensidad | `void` | Helper de 1 sola línea para faros de vehículos: convierte `pos` a espacio relativo a la cámara y calcula `cosOuter`/`cosInner` automáticamente. Ideal para **1 sola luz larga y ancha** (1 foco y 1 tile de sombra por vehículo). |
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

### 6.3. Foco IR y Foco Táctico en Arma / Accesorio (`emitInfraredSpot` y `emitCustomSpot`)

Registra un emisor por frame con `registerFrameLightEmitter` para proyectar tanto un **láser/iluminador IR** (solo visible con Visión Nocturna) como una **linterna táctica visible** acoplada a un arma o accesorio.

```java
package com.ejemplo.miaddon.client;

import dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

public final class WeaponLightEmitterExample {

    public static void register() {
        VisionGogglesClientAPI.registerFrameLightEmitter(partialTick -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null) {
                return;
            }

            Vec3 eye = mc.player.getEyePosition(partialTick);
            Vec3 look = mc.player.getViewVector(partialTick).normalize();
            Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();

            // 1. Iluminador IR en riel del arma (solo visible si el jugador local usa NVG)
            if (VisionGogglesClientAPI.isNightVisionActive()) {
                VisionGogglesClientAPI.emitInfraredSpot(
                        new Vector3f((float) eye.x, (float) eye.y - 0.12f, (float) eye.z),
                        new Vector3f((float) look.x, (float) look.y, (float) look.z),
                        new Vector3f(0.80f, 1.00f, 0.85f), // tinte IR verdoso
                        (float) Math.toRadians(14.0),      // apertura del haz en radianes
                        55.0f,                             // alcance máximo en bloques
                        1.40f                              // intensidad
                );
            }

            // 2. Foco táctico visible (requiere coordenadas relativas a la cámara y cosenos de cono)
            Vector3f relPos = new Vector3f(
                    (float) (eye.x - camPos.x),
                    (float) (eye.y - 0.15 - camPos.y),
                    (float) (eye.z - camPos.z)
            );
            float outerCos = (float) Math.cos(Math.toRadians(22.0)); // penumbra exterior
            float innerCos = (float) Math.cos(Math.toRadians(10.0)); // núcleo interior

            VisionGogglesClientAPI.emitCustomSpot(
                    relPos,
                    new Vector3f((float) look.x, (float) look.y, (float) look.z),
                    new Vector3f(1.00f, 0.96f, 0.88f), // blanco cálido
                    outerCos,                          // coneInner (coseno borde exterior)
                    innerCos,                          // coneOuter (coseno núcleo interior)
                    36.0f,                             // alcance en bloques
                    1.25f                              // intensidad
            );
        });
    }
}
```

### 6.4. Granada EMP (Interferencia con Decay) y Flashbang (Glare Externo)

Aplica interferencia electrónica de cortocircuito sin apagar las gafas (`setExternalShortCircuitIntensity`) con decaimiento progresivo por tick, y dispara deslumbramiento óptico en NVG (`triggerOpticalGlare` / `triggerNvgGlare`) al detonar una flashbang o disparar un arma.

```java
package com.ejemplo.miaddon.client;

import dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI;

public final class EmpAndFlashbangClientHandler {

    private static float empIntensity = 0.0f;

    /** Invocar desde el paquete S2C cuando detona una granada EMP cerca del jugador. */
    public static void onEmpDetonation(float distanceBlocks, float maxRadius) {
        if (distanceBlocks >= maxRadius) {
            return;
        }
        float falloff = 1.0f - (distanceBlocks / maxRadius);
        empIntensity = Math.min(1.0f, Math.max(empIntensity, falloff));
        VisionGogglesClientAPI.setExternalShortCircuitIntensity(empIntensity);
    }

    /** Invocar desde el paquete S2C cuando detona una granada aturdidora (flashbang). */
    public static void onFlashbangDetonation(float intensity) {
        // Destello óptico intenso en NVG (bengalas, flashbangs, láseres IR)
        VisionGogglesClientAPI.triggerOpticalGlare(intensity);
    }

    /** Invocar al disparar un arma con fogonazo cerca del visor NVG. */
    public static void onWeaponMuzzleFlash() {
        VisionGogglesClientAPI.triggerNvgGlare(0.65f);
    }

    /** Llamar una vez por tick cliente (ClientTickEvent) para decaer el EMP suavemente. */
    public static void onClientTick() {
        if (empIntensity > 0.0f) {
            empIntensity = Math.max(0.0f, empIntensity - 0.025f); // ~2 segundos desde 1.0
            VisionGogglesClientAPI.setExternalShortCircuitIntensity(empIntensity);
        }
    }
}
```

### 6.5. Visión Térmica Personalizada (Resaltar Objetivos, Modificar Calor y Excluir Drones/Humo)

Combina exclusiones térmicas (`registerThermalExcludedEntity`), modificadores de intensidad de calor (`registerThermalEntityModifier`) y sobrescritura de color RGB (`registerThermalEntityColorOverride`).

```java
package com.ejemplo.miaddon.client;

import dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;

public final class ThermalCustomizationExample {

    public static void register() {
        // 1. Excluir drones fríos o entidades de pantalla de humo de la máscara térmica
        //    (no se pintan en ThermalMask y reportan emits_heat = false en Lua)
        VisionGogglesClientAPI.registerThermalExcludedEntity(entity -> {
            String typeId = entity.getType().toShortString();
            return typeId.contains("drone") || typeId.contains("smoke_cloud");
        });

        // 2. Atenuar firma térmica de entidades con traje de camuflaje térmico
        VisionGogglesClientAPI.registerThermalEntityModifier((LivingEntity entity, Float baseHeat) -> {
            if (entity.getTags().contains("thermal_cloak")) {
                return baseHeat * 0.20f;
            }
            return baseHeat;
        });

        // 3. Resaltar objetivos marcados (rojo intenso) y aliados (cian) en visión térmica
        VisionGogglesClientAPI.registerThermalEntityColorOverride(
                entity -> entity.getTags().contains("hvt_target") && entity instanceof Enemy,
                entity -> 0xFF2222
        );
        VisionGogglesClientAPI.registerThermalEntityColorOverride(entity -> {
            if (entity.getTags().contains("squad_ally")) {
                return 0x00FFFF;
            }
            return null; // null = mantener color térmico normal
        });
    }
}
```

### 6.6. Gestión en Servidor (Verificar Gafas, Módulos, Instalación y Batería)

Ejemplo seguro para servidor dedicado usando únicamente `VisionGogglesAPI` (sin importar ninguna clase cliente).

```java
package com.ejemplo.miaddon.server;

import dev.itsrealperson.vision_goggles.api.VisionGogglesAPI;
import dev.itsrealperson.vision_goggles.util.ModuleType;
import dev.itsrealperson.vision_goggles.util.VisionMode;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public final class ServerGogglesManagerExample {

    private static final String RECON_MODULE_ID = "mi_addon:recon_scanner";

    /** Instala un módulo en las gafas equipadas del jugador (ej. comando o estación). */
    public static boolean tryInstallReconModule(ServerPlayer player) {
        if (!VisionGogglesAPI.hasEquippedGoggles(player)) {
            player.sendSystemMessage(Component.literal("No llevas gafas equipadas."));
            return false;
        }
        ItemStack goggles = VisionGogglesAPI.getEquippedGoggles(player);
        if (VisionGogglesAPI.hasModuleInstalled(goggles, RECON_MODULE_ID)) {
            return true;
        }
        return VisionGogglesAPI.installModule(goggles, RECON_MODULE_ID);
    }

    /** Ejecuta un escaneo en servidor validando modo óptico, módulos y batería. */
    public static boolean performServerScan(ServerPlayer player) {
        if (!VisionGogglesAPI.isVisionActive(player)) {
            return false;
        }

        VisionMode mode = VisionGogglesAPI.getActiveVisionMode(player);
        ItemStack goggles = VisionGogglesAPI.getEquippedGoggles(player);

        boolean hasRecon = VisionGogglesAPI.hasModule(player, RECON_MODULE_ID);
        boolean hasZoom = VisionGogglesAPI.hasModule(goggles, ModuleType.ZOOM);
        float batteryRatio = VisionGogglesAPI.getBatteryRatio(goggles);

        if (mode == VisionMode.THERMAL && hasRecon && hasZoom && batteryRatio >= 0.15f) {
            return VisionGogglesAPI.drainBattery(goggles, 25);
        }
        return false;
    }
}
```

### 6.7. Exponer Funciones Java a Scripts Lua (`registerLuaGlobalTable`) + Script `.lua` de Ejemplo

Expone una tabla global con tipos estándar de Java (sin depender de `org.luaj`) y registra un script `.lua` que consume esa tabla directamente en el HUD de las gafas.

**Lado Java (inicialización común):**

```java
package com.ejemplo.miaddon.lua;

import dev.itsrealperson.vision_goggles.api.VisionGogglesAPI;

import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

public final class LuaBridgeExample {

    public static void init() {
        VisionGogglesAPI.registerLuaGlobalTable("tactical_net", Map.of(
                "version", "1.2.0",
                "getSquadCount", (Supplier<Integer>) () -> 4,
                "getThreatLevel", (Supplier<String>) () -> "ELEVATED",
                "formatMeters", (Function<Object, String>) v -> String.format("%.1fm", ((Number) v).doubleValue())
        ));

        // Opcional: registrar también un script Lua propio que Vision Goggles escribirá y cargará
        VisionGogglesAPI.registerExternalLuaScript("tactical_net_hud.lua", """
                module = {
                    id = "mi_addon:tactical_net_hud",
                    name = "Tactical Net HUD",
                    version = "1.0.0"
                }

                function on_hud_render(ctx)
                    if not tactical_net then return end
                    local count = tactical_net.getSquadCount()
                    local threat = tactical_net.getThreatLevel()
                    local rangeText = tactical_net.formatMeters(142.5)

                    hud.draw_text("SQUAD: " .. tostring(count) .. " | THREAT: " .. threat, 12, 12, 0xFF00FFAA)
                    hud.draw_text("NEXT WP: " .. rangeText, 12, 24, 0xFFFFFFFF)
                end
                """);
    }
}
```

### 6.8. Supresión Temporal de Capas (`ClientSuppression`) para Cámaras CCTV / Drones FPV

Usa `ClientSuppression` (con conteo de referencias) cuando un jugador entra en una cámara remota o dron FPV, y `pushFlashlightSuppression` / `popFlashlightSuppression` dentro de `try / finally` para aislar pases de renderizado offscreen.

```java
package com.ejemplo.miaddon.client;

import dev.itsrealperson.vision_goggles.api.ClientSuppression;
import dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI;

public final class DroneFpvSuppressionExample {

    private static final String SOURCE = "mi_addon:fpv_drone";

    /** Llamar al entrar en la vista FPV del dron o cámara CCTV. */
    public static void enterDroneView() {
        ClientSuppression.push(ClientSuppression.Layer.HUD, SOURCE);
        ClientSuppression.push(ClientSuppression.Layer.SHADER, SOURCE);
        ClientSuppression.push(ClientSuppression.Layer.VISION_RENDER, SOURCE);
        ClientSuppression.push(ClientSuppression.Layer.KEYBINDS, SOURCE);
    }

    /** Llamar al salir normalmente de la vista FPV. */
    public static void exitDroneView() {
        ClientSuppression.pop(ClientSuppression.Layer.HUD, SOURCE);
        ClientSuppression.pop(ClientSuppression.Layer.SHADER, SOURCE);
        ClientSuppression.pop(ClientSuppression.Layer.VISION_RENDER, SOURCE);
        ClientSuppression.pop(ClientSuppression.Layer.KEYBINDS, SOURCE);
    }

    /** Red de seguridad al desconectar del mundo o si el dron se destruye. */
    public static void onDisconnectOrAbort() {
        ClientSuppression.clearSource(SOURCE);
    }

    /** Renderizado offscreen de una cámara CCTV aislada de la linterna del jugador. */
    public static void renderOffscreenCctvFrame(Runnable renderScene) {
        VisionGogglesClientAPI.pushFlashlightSuppression();
        try {
            renderScene.run();
        } finally {
            VisionGogglesClientAPI.popFlashlightSuppression();
        }
    }
}
```

### 6.9. Capa HUD Personalizada (`HudOverlayLayer`) Dibujando Indicadores sobre el Visor

Registra un `VisionGogglesClientAPI.HudOverlayLayer` para dibujar telemetría propia sobre el visor siempre que las gafas estén activas.

```java
package com.ejemplo.miaddon.client;

import dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI;
import dev.itsrealperson.vision_goggles.util.VisionMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.ItemStack;

public final class CustomHudOverlayExample {

    public static void register() {
        VisionGogglesClientAPI.registerHudOverlayLayer((GuiGraphics gui, ItemStack goggles, float partialTicks, int width, int height) -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.font == null) {
                return;
            }

            VisionMode mode = VisionGogglesClientAPI.getActiveVisionMode();
            float battery = VisionGogglesClientAPI.getBatteryPercent();
            String modeLabel = mode != null ? mode.name() : "OFF";
            String line = String.format("OPTIC: %s | BAT: %.0f%%", modeLabel, battery);

            int x = width - mc.font.width(line) - 10;
            int y = 10;
            gui.fill(x - 4, y - 3, width - 6, y + 11, 0x88000000);
            gui.drawString(mc.font, line, x, y, 0xFF55FF88, false);
        });
    }
}
```

### 6.10. Faros de Vehículos (1 Foco Largo y Ancho, 2 Focos y Presets)

Registra un emisor por frame con `VisionGogglesClientAPI.registerFrameLightEmitter(partialTick -> ...)` e interpola la posición y rotación del vehículo con `entity.getPosition(partialTick)` y `entity.getViewYRot(partialTick)`.

#### Opción A (Recomendada — 1 sola luz larga y ancha con `emitVehicleBeam`)

Para autos, jeeps, motos o convoyes con muchos vehículos simultáneos, la opción más limpia y eficiente es emitir **1 solo foco centrado en el frente del vehículo** usando `VisionGogglesClientAPI.emitVehicleBeam(...)` (`range = 50–55m`, `outerDegrees = 45°–52°`). Recibe coordenadas de **mundo** (`Vec3`), calcula automáticamente `cosOuter`/`cosInner` a partir de grados y consume **solo 1 foco y 1 tile de sombra por vehículo**.

```java
package com.ejemplo.miaddon.client;

import dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;

public final class SingleBeamVehicleHeadlightExample {

    private static final double MAX_SEARCH_RADIUS = 80.0;

    public static void register() {
        VisionGogglesClientAPI.registerFrameLightEmitter(SingleBeamVehicleHeadlightExample::emitNearbyVehicles);
    }

    private static void emitNearbyVehicles(float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.gameRenderer == null || mc.gameRenderer.getMainCamera() == null) {
            return;
        }

        Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();
        AABB searchBox = new AABB(camPos, camPos).inflate(MAX_SEARCH_RADIUS);

        List<Entity> vehicles = mc.level.getEntities((Entity) null, searchBox,
                SingleBeamVehicleHeadlightExample::isVehicleWithHeadlightsOn);
        vehicles.sort(Comparator.comparingDouble(e -> e.distanceToSqr(camPos)));

        for (Entity vehicle : vehicles) {
            Vec3 center = vehicle.getPosition(partialTick);
            float yRot = vehicle.getViewYRot(partialTick);
            float xRot = Mth.lerp(partialTick, vehicle.xRotO, vehicle.getXRot());

            Vec3 forward = Vec3.directionFromRotation(xRot, yRot).normalize();
            // Origen centrado en el parachoques delantero (+1.8m al frente, +0.9m de altura)
            Vec3 frontCenter = center.add(forward.scale(1.8)).add(0.0, 0.9, 0.0);
            // Inclinación ligera hacia abajo (+5° de pitch) para iluminar la carretera
            Vec3 beamDir = Vec3.directionFromRotation(xRot + 5.0f, yRot);

            // 1 sola línea: 52m de alcance, 48° de semiángulo exterior (cono total 96°), tinte cálido/xenón
            VisionGogglesClientAPI.emitVehicleBeam(
                    frontCenter, beamDir,
                    52.0f, 48.0f,
                    1.0f, 0.94f, 0.82f,
                    1.45f
            );
        }
    }

    private static boolean isVehicleWithHeadlightsOn(Entity entity) {
        // Ejemplo: return entity instanceof MyVehicleEntity v && v.areHeadlightsEnabled();
        return false;
    }
}
```

#### Opción B (2 focos simultáneos — Izquierdo y Derecho para camiones / vehículos grandes)

Cuando el vehículo es muy ancho (camiones, blindados, trenes) y necesitas dos orígenes separados físicamente, llama a `VisionGogglesClientAPI.emitCustomSpot(...)` (o dos veces a `emitVehicleBeam(...)`) para el faro izquierdo y derecho:

```java
package com.ejemplo.miaddon.client;

import dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.Comparator;
import java.util.List;

public final class VehicleHeadlightsExample {

    // Tinte blanco cálido / xenón (RGB lineal)
    private static final Vector3f HEADLIGHT_COLOR = new Vector3f(1.0f, 0.94f, 0.82f);
    // coneInner = cos(penumbra exterior 34°), coneOuter = cos(núcleo interior 16°)
    private static final float CONE_INNER = (float) Math.cos(Math.toRadians(34.0));
    private static final float CONE_OUTER = (float) Math.cos(Math.toRadians(16.0));
    private static final float RANGE = 42.0f;
    private static final float INTENSITY = 1.35f;
    private static final double MAX_SEARCH_RADIUS = 64.0;

    public static void register() {
        VisionGogglesClientAPI.registerFrameLightEmitter(VehicleHeadlightsExample::emitNearbyVehicleHeadlights);
    }

    private static void emitNearbyVehicleHeadlights(float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.gameRenderer == null || mc.gameRenderer.getMainCamera() == null) {
            return;
        }

        Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();
        AABB searchBox = new AABB(camPos, camPos).inflate(MAX_SEARCH_RADIUS);

        // Sustituye `MyVehicleEntity` por la clase base de tus vehículos y filtra solo los que tienen faros encendidos
        List<Entity> vehicles = mc.level.getEntities((Entity) null, searchBox,
                e -> isVehicleWithHeadlightsOn(e));

        // Ordenar por cercanía a la cámara para priorizar los vehículos más próximos
        vehicles.sort(Comparator.comparingDouble(e -> e.distanceToSqr(camPos)));

        for (Entity vehicle : vehicles) {
            Vec3 center = vehicle.getPosition(partialTick);
            float yRot = vehicle.getViewYRot(partialTick);
            float xRot = Mth.lerp(partialTick, vehicle.xRotO, vehicle.getXRot());

            float yawRad = yRot * Mth.DEG_TO_RAD;
            Vec3 forward = Vec3.directionFromRotation(xRot, yRot).normalize();
            Vec3 right = new Vec3(-Mth.cos(yawRad), 0.0, -Mth.sin(yawRad));
            Vec3 up = new Vec3(0.0, 1.0, 0.0);

            // Faro izquierdo: center + forward * 1.8 - right * 0.65 + up * 0.9
            Vec3 leftWorld = center
                    .add(forward.scale(1.8))
                    .subtract(right.scale(0.65))
                    .add(up.scale(0.9));

            // Faro derecho: center + forward * 1.8 + right * 0.65 + up * 0.9
            Vec3 rightWorld = center
                    .add(forward.scale(1.8))
                    .add(right.scale(0.65))
                    .add(up.scale(0.9));

            // Haz ligeramente inclinado hacia abajo (+6° de pitch) para iluminar la carretera
            Vec3 beamVec = Vec3.directionFromRotation(xRot + 6.0f, yRot).normalize();
            Vector3f beamDir = new Vector3f((float) beamVec.x, (float) beamVec.y, (float) beamVec.z);

            Vector3f leftRel = new Vector3f(
                    (float) (leftWorld.x - camPos.x),
                    (float) (leftWorld.y - camPos.y),
                    (float) (leftWorld.z - camPos.z)
            );
            Vector3f rightRel = new Vector3f(
                    (float) (rightWorld.x - camPos.x),
                    (float) (rightWorld.y - camPos.y),
                    (float) (rightWorld.z - camPos.z)
            );

            VisionGogglesClientAPI.emitCustomSpot(leftRel, beamDir, HEADLIGHT_COLOR, CONE_INNER, CONE_OUTER, RANGE, INTENSITY);
            VisionGogglesClientAPI.emitCustomSpot(rightRel, beamDir, HEADLIGHT_COLOR, CONE_INNER, CONE_OUTER, RANGE, INTENSITY);
        }
    }

    private static boolean isVehicleWithHeadlightsOn(Entity entity) {
        // Ejemplo: return entity instanceof MyVehicleEntity v && v.areHeadlightsEnabled();
        return false;
    }
}
```

#### Opción C — Tabla de Presets Recomendados para Vehículos

| Modo de Faro | Método API | Alcance (`range`) | Semiángulo (`outerDegrees`) | Color RGB lineal | Intensidad | Uso recomendado |
| :--- | :--- | :---: | :---: | :---: | :---: | :--- |
| **Luces bajas (*Low Beam*)** | `emitVehicleBeam` | `38.0f` | `48.0f` | `(1.00, 0.94, 0.84)` | `1.30f` | Conducción urbana / estándar con amplio cubrimiento lateral. |
| **Luces altas (*High Beam*)** | `emitVehicleBeam` | `58.0f` | `36.0f` | `(1.00, 0.98, 0.92)` | `1.65f` | Carretera abierta y largo alcance (hasta `64.0f` máx.). |
| **Antiniebla ámbar (*Fog Lights*)** | `emitVehicleBeam` | `26.0f` | `56.0f` | `(1.00, 0.72, 0.25)` | `1.20f` | Cono muy ancho a baja altura para niebla/lluvia (hasta `65°` máx.). |
| **Modo táctico IR (*Blackout IR*)** | `emitInfraredSpot` | `50.0f` | `42°` (`0.733f rad`) | `(0.65, 1.00, 0.65)` | `1.40f` | Conducción sigilosa nocturna: invisible a simple vista, solo visible con **NVG** activo. |

> **Nota sobre límites, sombras y pipeline `RGBA32F`:** `emitVehicleBeam` admite de forma segura hasta **`64.0f` bloques de alcance** y **`65°` de semiángulo exterior** (`cosOuter >= 0.42`, con frustum de sombras de hasta `135°` de FOV y plano lejano de hasta `66m` sin deformación). El pipeline de iluminación dinámica utiliza una textura `GL_RGBA32F` (`10 × N` píxeles en `GL_TEXTURE14`) con hasta **128 luces activas**, **24 haces volumétricos** y **16 focos con sombras en tiempo real** (atlas 4×4 con caché sticky). Usar **1 sola luz larga y ancha** por vehículo duplica la cantidad de vehículos que pueden proyectar sombras simultáneamente en convoyes.

