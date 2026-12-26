# Vision Goggles — Official Roadmap

**Platform:** Minecraft `1.20.1` (`Forge` & `Fabric` via Architectury) | [Versión en Español](ROADMAP_ES.md)

---

## v1.0.0 — Foundations & Base HUD (Completed)

- [x] Core renderer refactor decoupling shaders (`VisionShaderManager`) and HUD overlays (`VisionHUDOverlay` + `IHudModule`).
- [x] Initial specialized & modular goggles, base Modification Station, and client configuration via Cloth Config.
- [x] Multi-loader Architectury foundation (`Forge` + `Fabric`, Java 17) with mandatory Curios / Accessories integration and split client/server config.

---

## v2.0.0 + Vision Core 1.0.0 — Current Release (Completed)

- [x] **Modular Split (`Vision Core 1.0.0`) & Public Addon APIs:** Decoupled shared engine into `vision_core` (`1.0.0`) with `VisionCoreAPI` / `VisionCoreClientAPI` and `VisionGogglesAPI` / `VisionGogglesClientAPI` (including relocation-safe Lua globals and 3D smoke / remote CCTV engines).
- [x] **Tri-Lens 3D Models, Dynamic Bones & Animations:** 6 GeckoLib 4 Tri-Lens models (`64×64`) with NBT-driven dynamic module bones, 1st/3rd-person equip & visor flip animations, and the octagonal **Tactical Radial Wheel** (`Hold N`).
- [x] **Dynamic Lighting & Real-Time Shadows:** Up to **128 dynamic lights**, **24 volumetric cones**, and a **4×4 shadow atlas (16 real-time shadows)** across Vanilla, Embeddium, Sodium, and Xenon, plus 4-mode Tactical Flashlight (`10 Hz` Strobe) and Vehicle Headlights API.
- [x] **Modification Station 2.0, Minigames & Content:** `1:1` Jappa 3D workbench redesign, interactive **assembly minigames** (`S/A/B/C` ranks + pluggable `ORDNANCE` / `CAMERA` / `ANTENNA` mechanics), optional **Manual Repair Mode** (PCB diagnosis & Lens Polish), **21 custom SFX**, **JEI** integration, **6 Advancements**, **Tactical Field Manual**, and **16 languages**.
- [x] **Overhauled Vision Modes & HUD:**
  - Pure client-side **Night Vision** with selectable Green (`P43`) & **White Phosphor (`P45`)**, glare, EMP interference, and underwater short-circuit.
  - Isolated **`ThermalMask` FBO** FLIR without X-Ray, tiered Vanilla armor thermal insulation, and progressive weapon barrel heat.
  - **Hydro Tactical Suite** (2× O2 rebreather, +20% swim propulsion, aqua-mining, depth-scaled fog) and **Elytra HUD**.
- [x] **3D Tactical Pings & Squad Channels:** World/target 3D pings (`G`) with squad sharing via `/vg channel`, **FTB Teams**, and **Open Parties and Claims (OPAC)**.
- [x] **Hardened LuaJ 3.0.1 Sandbox:** Relocated sandbox with ReDoS/OOM protection, **6 bundled tactical scripts**, and authoritative server→client sync via `/vg upload`.
- [x] **Official Addon Ecosystem:** Launched alongside **Vision Tactical: EagleEye & Drones** and **Vision Tactical: IR & Ballistics**.

---

## Discarded / Replaced Design Ideas

- ~~Forbidding NVG + Thermal on the same goggles~~ → Replaced by the **Modular / Pro Modular Goggles** architecture with mode switching via the Tactical Radial Wheel.
- ~~Hardware Spawn Safety & Chunk Border modules~~ → Replaced by the tactical combat focus and programmable **Lua HUD scripts**.
- ~~Hardcoded HUD themes (Retro / Cyber / Rusty)~~ → Replaced by fully programmable **Lua HUDs**.
- ~~Cosmetic dyeable lenses~~ → Replaced by the **P43 / P45 phosphor toggle** and distinct per-variant 3D visual identity.

---

## Future (`v2.1+` / `v3.0`)

- [ ] **Tactical Structure Loot:** Rare loot integration in *Ancient Cities*, *Bastions*, and *Mineshafts*.
- [ ] **Optics Technician Villager *(optional)*:** Dedicated workstation trades for tactical components and blueprints.
- [ ] **FE / Energy Compatibility:** Recharge support for Mekanism, Create, and Thermal energy systems.
- [ ] **REI & EMI Support:** Recipe viewer compatibility alongside JEI.
- [ ] **Minecraft 1.21.1+ Port:** Modern port to NeoForge & Fabric (Data Components + updated rendering pipeline).
