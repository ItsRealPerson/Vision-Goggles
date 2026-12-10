package dev.itsrealperson.vision_goggles.scripting;

import dev.itsrealperson.vision_goggles.Vision_goggles;
import net.minecraft.resources.ResourceLocation;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

public class LuaCustomModule {

    private final ResourceLocation id;
    private final String name;
    private final String type; // "VISION_MODE", "UTILITY", "HUD"
    private final ResourceLocation shaderLocation;
    private final float batteryDrain;
    private final String requiredModule; // Optional module required to be installed in goggles

    private final LuaValue onUpdateUniforms;
    private final LuaValue onEnable;
    private final LuaValue onDisable;
    private final LuaValue onTick;
    private final LuaValue onThermalColor;
    private final LuaValue onRenderHud;

    public LuaCustomModule(ResourceLocation id, String name, String type, ResourceLocation shaderLocation, float batteryDrain,
                           String requiredModule,
                           LuaValue onUpdateUniforms, LuaValue onEnable, LuaValue onDisable, LuaValue onTick,
                           LuaValue onThermalColor, LuaValue onRenderHud) {
        this.id = id;
        this.name = name;
        this.type = type != null ? type.toUpperCase() : "UTILITY";
        this.shaderLocation = shaderLocation;
        this.batteryDrain = batteryDrain;
        this.requiredModule = requiredModule;
        this.onUpdateUniforms = onUpdateUniforms;
        this.onEnable = onEnable;
        this.onDisable = onDisable;
        this.onTick = onTick;
        this.onThermalColor = onThermalColor;
        this.onRenderHud = onRenderHud;
    }

    public static LuaCustomModule fromLuaTable(LuaTable table, String filename) {
        return fromLuaTable(table, filename, true);
    }

    public static LuaCustomModule fromLuaTable(LuaTable table, String filename, boolean applySideEffects) {
        String rawId = table.get("id").isstring() ? table.get("id").tojstring() : "vision_goggles:custom_" + filename.replace(".lua", "");
        ResourceLocation id = rawId.contains(":") ? new ResourceLocation(rawId) : new ResourceLocation("vision_goggles", rawId);
        
        String name = table.get("name").isstring() ? table.get("name").tojstring() : filename;
        String type = table.get("type").isstring() ? table.get("type").tojstring() : "UTILITY";

        ResourceLocation shader = null;
        if (table.get("shader").isstring()) {
            String s = table.get("shader").tojstring();
            // Allow shorthand or full path: "vision_goggles:shaders/post/nvg.json", "shaders/post/nvg.json", or "nvg"
            if (s.contains(".json")) {
                shader = s.contains(":") ? new ResourceLocation(s) : new ResourceLocation("vision_goggles", s);
            } else if (s.contains(":")) {
                String[] parts = s.split(":", 2);
                shader = new ResourceLocation(parts[0], "shaders/post/" + parts[1] + ".json");
            } else {
                shader = new ResourceLocation("vision_goggles", "shaders/post/" + s + ".json");
            }
        }

        float drain = table.get("battery_drain").isnumber() ? (float) table.get("battery_drain").todouble() : 0.0f;
        String reqMod = table.get("required_module").isstring() ? table.get("required_module").tojstring() : null;

        LuaValue updateUniforms = table.get("onUpdateUniforms").isfunction() ? table.get("onUpdateUniforms") : null;
        LuaValue enable = table.get("onEnable").isfunction() ? table.get("onEnable") : null;
        LuaValue disable = table.get("onDisable").isfunction() ? table.get("onDisable") : null;
        LuaValue tick = table.get("onTick").isfunction() ? table.get("onTick") : null;
        LuaValue thermalColor = table.get("onThermalColor").isfunction() ? table.get("onThermalColor") : null;
        LuaValue renderHud = table.get("onRenderHud").isfunction() ? table.get("onRenderHud") : null;

        if (applySideEffects) {
            if (table.get("modular_slots").isnumber()) {
                int clamped = dev.itsrealperson.vision_goggles.item.ModularGogglesItem.clampSlots(table.get("modular_slots").toint());
                dev.itsrealperson.vision_goggles.item.ModularGogglesItem.setCustomModularMax(clamped);
            }
            if (table.get("pro_slots").isnumber()) {
                int clamped = dev.itsrealperson.vision_goggles.item.ModularGogglesItem.clampSlots(table.get("pro_slots").toint());
                dev.itsrealperson.vision_goggles.item.ModularGogglesItem.setCustomProMax(clamped);
            }
        }

        return new LuaCustomModule(id, name, type, shader, drain, reqMod, updateUniforms, enable, disable, tick, thermalColor, renderHud);
    }

    private static final int MAX_CONSECUTIVE_QUOTA_ERRORS = 5;

    private boolean wasActive = false;
    private long lastErrorLogMs = 0L;
    private int consecutiveQuotaErrors = 0;
    private volatile boolean disabledForSession = false;

    public boolean isDisabledForSession() {
        return disabledForSession;
    }

    private void recordCallbackSuccess() {
        consecutiveQuotaErrors = 0;
    }

    private void logCallbackError(String hook, Throwable t) {
        if (t instanceof SandboxedDebugLib.ScriptQuotaExceededError) {
            consecutiveQuotaErrors++;
            if (consecutiveQuotaErrors >= MAX_CONSECUTIVE_QUOTA_ERRORS && !disabledForSession) {
                disabledForSession = true;
                Vision_goggles.LOGGER.warn("[Vision Goggles] Módulo Lua '{}' deshabilitado para esta sesión tras {} errores consecutivos de cuota.", id, consecutiveQuotaErrors);
                return;
            }
        }
        long now = System.currentTimeMillis();
        if (now - lastErrorLogMs >= 5000L) {
            lastErrorLogMs = now;
            Vision_goggles.LOGGER.error("[Vision Goggles Lua Error] Module '{}' in {}: {}", id, hook, t.getMessage());
        }
    }

    public void updateActiveState(boolean isRunning) {
        if (isRunning && !wasActive) {
            wasActive = true;
            callOnEnable();
        } else if (!isRunning && wasActive) {
            wasActive = false;
            callOnDisable();
        }
    }

    public boolean isHardwareInstalled(net.minecraft.world.item.ItemStack goggles, dev.itsrealperson.vision_goggles.item.ModularGogglesItem modular) {
        // 1. Debe tener físicamente instalado el chip de este script en las gafas modulares!
        String myId = (id != null) ? id.getPath() : null;
        boolean hasChipInstalled = false;
        if (myId != null) {
            hasChipInstalled = modular.hasModule(goggles, myId) || (id != null && modular.hasModule(goggles, id.toString()));
        }
        if (!hasChipInstalled) {
            return false;
        }

        // 2. Si el script además requiere un hardware base previo DISTINTO de sí mismo (ej. bio, thermal, nvg):
        if (requiredModule != null && !requiredModule.isEmpty()) {
            boolean isSelf = (myId != null && requiredModule.equalsIgnoreCase(myId)) 
                || (id != null && requiredModule.equalsIgnoreCase(id.toString()));
            if (!isSelf && !modular.hasModule(goggles, requiredModule)) {
                return false;
            }
        }

        return true;
    }

    public ResourceLocation getId() { return id; }
    public String getName() { return name; }
    public String getType() { return type; }
    public ResourceLocation getShaderLocation() { return shaderLocation; }
    public float getBatteryDrain() { return batteryDrain; }
    public String getRequiredModule() { return requiredModule; }

    public void callOnEnable() {
        if (onEnable == null || disabledForSession) return;
        LuaScriptEngine.LOCK.lock();
        try {
            SandboxedDebugLib.resetInstructionCount();
            onEnable.call(LuaScriptEngine.getGlobals().get("player"));
            recordCallbackSuccess();
        } catch (Throwable t) {
            logCallbackError("onEnable", t);
        } finally {
            LuaScriptEngine.LOCK.unlock();
        }
    }

    public void callOnDisable() {
        if (onDisable == null || disabledForSession) return;
        LuaScriptEngine.LOCK.lock();
        try {
            SandboxedDebugLib.resetInstructionCount();
            onDisable.call(LuaScriptEngine.getGlobals().get("player"));
            recordCallbackSuccess();
        } catch (Throwable t) {
            logCallbackError("onDisable", t);
        } finally {
            LuaScriptEngine.LOCK.unlock();
        }
    }

    public void callOnTick(float batteryPct) {
        if (onTick == null || disabledForSession) return;
        LuaScriptEngine.LOCK.lock();
        try {
            SandboxedDebugLib.resetInstructionCount();
            onTick.call(LuaScriptEngine.getGlobals().get("player"), LuaValue.valueOf(batteryPct));
            recordCallbackSuccess();
        } catch (Throwable t) {
            logCallbackError("onTick", t);
        } finally {
            LuaScriptEngine.LOCK.unlock();
        }
    }

    public void callOnRenderHud() {
        if (onRenderHud == null || disabledForSession) return;
        LuaScriptEngine.LOCK.lock();
        try {
            SandboxedDebugLib.resetInstructionCount();
            onRenderHud.call(LuaScriptEngine.getGlobals().get("hud"));
            recordCallbackSuccess();
        } catch (Throwable t) {
            logCallbackError("onRenderHud", t);
        } finally {
            LuaScriptEngine.LOCK.unlock();
        }
    }

    public void callUpdateUniforms(LuaTable uniforms) {
        if (onUpdateUniforms == null || uniforms == null || disabledForSession) return;
        LuaScriptEngine.LOCK.lock();
        try {
            SandboxedDebugLib.resetInstructionCount();
            onUpdateUniforms.call(LuaScriptEngine.getGlobals().get("player"), uniforms);
            recordCallbackSuccess();
        } catch (Throwable t) {
            logCallbackError("onUpdateUniforms", t);
        } finally {
            LuaScriptEngine.LOCK.unlock();
        }
    }

    public Integer evaluateThermalColor(String entityType, boolean isHostile) {
        if (onThermalColor == null || disabledForSession) return null;
        LuaScriptEngine.LOCK.lock();
        try {
            SandboxedDebugLib.resetInstructionCount();
            LuaValue result = onThermalColor.call(LuaValue.valueOf(entityType), LuaValue.valueOf(isHostile));
            recordCallbackSuccess();
            if (result.isstring()) {
                return parseColor(result.tojstring());
            } else if (result.isnumber()) {
                return result.toint();
            }
        } catch (Throwable t) {
            logCallbackError("onThermalColor", t);
        } finally {
            LuaScriptEngine.LOCK.unlock();
        }
        return null;
    }

    public static int parseColor(String hex) {
        if (hex == null || hex.isEmpty()) return 0xFFFFFFFF;
        try {
            if (hex.startsWith("#")) {
                hex = hex.substring(1);
            }
            if (hex.length() == 6) {
                return (int) (0xFF000000L | Long.parseLong(hex, 16));
            } else if (hex.length() == 8) {
                return (int) Long.parseLong(hex, 16);
            }
        } catch (Exception ignored) {}
        return 0xFFFFFFFF;
    }
}
