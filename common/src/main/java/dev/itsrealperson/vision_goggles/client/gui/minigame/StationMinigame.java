package dev.itsrealperson.vision_goggles.client.gui.minigame;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Common modal minigame contract hosted inside
 * {@link dev.itsrealperson.vision_goggles.client.gui.ModificationStationScreen}.
 */
public interface StationMinigame {

    boolean isActive();

    void cancel();

    byte getRankByte();

    int getModalX(int screenW);

    int getModalY(int screenH);

    void render(GuiGraphics g, Font font, int mouseX, int mouseY, int screenW, int screenH);

    boolean mouseClicked(double mouseX, double mouseY, int button, int screenW, int screenH);

    boolean mouseDragged(double mouseX, double mouseY, int button, int screenW, int screenH);

    boolean mouseReleased(double mouseX, double mouseY, int button, int screenW, int screenH);

    boolean keyPressed(int keyCode, int scanCode, int modifiers);

    default boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        return false;
    }

    default int getModalWidth() {
        return GoggleAssemblyMinigame.MODAL_W;
    }

    default int getModalHeight() {
        return GoggleAssemblyMinigame.MODAL_H;
    }
}
