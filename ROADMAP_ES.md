# Vision Goggles — Roadmap Oficial

**Plataforma:** Minecraft `1.20.1` (`Forge` y `Fabric` vía Architectury) | [English Version](ROADMAP.md)

---

## v1.0.0 — Cimientos y HUD Base (Completado)

- [x] Refactor inicial del renderizador separando shaders (`VisionShaderManager`) y overlays (`VisionHUDOverlay` + `IHudModule`).
- [x] Primeras gafas especializadas y modulares, Estación de Modificación base y configuración de cliente vía Cloth Config.
- [x] Base multi-loader en Architectury (`Forge` + `Fabric`, Java 17) con soporte obligatorio de Curios / Accessories y configuración dividida cliente/servidor.

---

## v2.0.0 + Vision Core 1.0.0 — Release Actual (Completado)

- [x] **Separación Modular (`Vision Core 1.0.0`) y API Pública:** Motor compartido extraído a `vision_core` (`1.0.0`) con `VisionCoreAPI` / `VisionCoreClientAPI` y `VisionGogglesAPI` / `VisionGogglesClientAPI` (incluyendo tablas Lua seguras frente a relocación y motores de humo 3D / CCTV remoto).
- [x] **Modelos 3D Tri-Lens, Huesos Dinámicos y Animaciones:** 6 modelos GeckoLib 4 Tri-Lens (`64×64`) con piezas modulares dinámicas por NBT, animaciones 1P/3P de equipado y visor, y **Rueda Radial Táctica** (`Mantener N`).
- [x] **Iluminación Dinámica y Sombras en Tiempo Real:** Hasta **128 luces dinámicas**, **24 conos volumétricos** y **atlas de sombras 4×4 (16 sombras reales)** compatibles con Vanilla, Embeddium, Sodium y Xenon, además de Linterna Táctica de 4 modos (Estrobo `10 Hz`) y API de faros de vehículos.
- [x] **Estación de Modificación 2.0, Minijuegos y Contenido:** Rediseño `1:1` Jappa, **minijuegos de ensamblaje** (`S/A/B/C` y mecánicas pluggables `ORDNANCE` / `CAMERA` / `ANTENNA`), **Modo Manual de reparación** opcional (diagnóstico PCB y Pulido de Lente), **21 SFX**, integración **JEI**, **6 Advancements**, **Manual Táctico de Campo** y **16 idiomas**.
- [x] **Modos de Visión y HUD Renovados:**
  - **Visión Nocturna** 100% cliente con Fósforo Verde (`P43`) y **Blanco (`P45`)**, glare, interferencia EMP y cortocircuito bajo el agua.
  - **Visión Térmica FLIR** aislada con FBO `ThermalMask` sin X-Ray, aislamiento térmico por tiers en armaduras Vanilla y calor progresivo de cañón.
  - **Suite Táctica `HYDRO`** (rebreather `2× O2`, propulsión `+20%`, minado subacuático, niebla por profundidad) y **Elytra HUD**.
- [x] **Pings Tácticos 3D y Canales de Escuadrón:** Marcado 3D (`G`) compartido por escuadrones vía `/vg channel`, **FTB Teams** y **Open Parties and Claims (OPAC)**.
- [x] **Sandbox LuaJ 3.0.1 Endurecido:** Motor reubicado con protección ReDoS/OOM, **6 scripts tácticos incluidos** y sincronización servidor→cliente con `/vg upload`.
- [x] **Ecosistema de Addons Oficiales:** Lanzado junto a **Vision Tactical: EagleEye & Drones** y **Vision Tactical: IR & Ballistics**.

---

## Descartado / Reemplazado

- ~~Prohibir NVG + Térmico en las mismas gafas~~ → Reemplazado por el diseño de **Gafas Modulares / Pro Modulares** con cambio de modo en la Rueda Radial.
- ~~Módulo de Seguridad de Spawn y Visor de Chunks hardware~~ → Reemplazado por el enfoque táctico y **scripts HUD programables en Lua**.
- ~~Temas hardcoded del HUD (Retro / Cyber / Rusty)~~ → Reemplazado por **HUDs programables en Lua**.
- ~~Lentes teñibles cosméticos~~ → Reemplazado por el selector **P43 / P45** y la identidad visual diferenciada por variante 3D.

---

## Futuro (`v2.1+` / `v3.0`)

- [ ] **Botín Táctico en Estructuras:** Loot raro en *Ancient Cities*, *Bastions* y *Mineshafts*.
- [ ] **Aldeano Técnico / Óptico *(opcional)*:** Intercambios dedicados para componentes tácticos y planos.
- [ ] **Soporte FE / Energy:** Recarga compatible con Mekanism, Create y Thermal.
- [ ] **Compatibilidad REI / EMI:** Soporte adicional de visores de recetas junto a JEI.
- [ ] **Port a Minecraft 1.21.1+:** Migración moderna a NeoForge y Fabric (Data Components y pipeline de render actualizado).
