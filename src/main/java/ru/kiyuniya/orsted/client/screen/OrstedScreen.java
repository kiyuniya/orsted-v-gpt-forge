package ru.kiyuniya.orsted.client.screen;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import ru.kiyuniya.orsted.inventory.OrstedMenu;

/** Экран инвентаря Орстеда с отдельной колонкой экипировки. */
public final class OrstedScreen extends AbstractContainerScreen<OrstedMenu> {
    public OrstedScreen(OrstedMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 176;
        imageHeight = 200;
        inventoryLabelY = 112;
        titleLabelX = 8;
        titleLabelY = 6;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        graphics.fill(x, y, x + imageWidth, y + imageHeight, 0xFF24242B);
        graphics.fill(x + 3, y + 3, x + imageWidth - 3, y + 15, 0xFF3D3D48);
        graphics.fill(x + 5, y + 16, x + 46, y + 119, 0xFF17171C);
        graphics.fill(x + 32, y + 16, x + 170, y + 73, 0xFF17171C);
        graphics.fill(x + 5, y + 122, x + 170, y + 198, 0xFF17171C);
        drawSlots(graphics, x + 8, y + 18, 1, 4);
        drawSlots(graphics, x + 8, y + 98, 2, 1);
        drawSlots(graphics, x + 36, y + 18, 6, 3);
        drawSlots(graphics, x + 8, y + 126, 9, 3);
        drawSlots(graphics, x + 8, y + 180, 9, 1);
    }

    private void drawSlots(GuiGraphics graphics, int x, int y, int columns, int rows) {
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                int left = x + column * 18;
                int top = y + row * 18;
                graphics.fill(left, top, left + 16, top + 16, 0xFF55555F);
                graphics.fill(left + 1, top + 1, left + 15, top + 15, 0xFF292930);
            }
        }
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, title, titleLabelX, titleLabelY, 0xF0F0F0, false);
        graphics.drawString(font, Component.literal("Хранение"), 36, 75, 0xD0D0D0, false);
        graphics.drawString(font, Component.literal("Еда " + menu.getFoodLevel() + "/20"),
                105, 75, 0xE4C879, false);
        graphics.drawString(font, Component.literal("Насыщение "
                        + ((int) (menu.getSaturationLevel() * 10.0F)) / 10.0F),
                60, 86, 0xD8C7A4, false);
        graphics.drawString(font, Component.literal("Руки"), 8, 90, 0xD0D0D0, false);
        graphics.drawString(font, Component.literal("Инвентарь игрока"), 8, inventoryLabelY, 0xD0D0D0, false);
    }
}
