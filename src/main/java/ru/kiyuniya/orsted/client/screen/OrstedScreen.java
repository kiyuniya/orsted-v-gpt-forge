package ru.kiyuniya.orsted.client.screen;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import ru.kiyuniya.orsted.inventory.OrstedMenu;
import ru.kiyuniya.orsted.entity.OrstedMode;

/** Полноразмерный экран хранилища Орстеда и показателей владельца. */
public final class OrstedScreen extends AbstractContainerScreen<OrstedMenu> {
    private static final ResourceLocation VANILLA_SLOT_TEXTURE =
            new ResourceLocation("minecraft", "textures/gui/container/generic_54.png");
    public OrstedScreen(OrstedMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 230;
        imageHeight = 202;
        inventoryLabelY = 106;
        titleLabelX = 8;
        titleLabelY = 6;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        graphics.fill(x, y, x + imageWidth, y + imageHeight, 0xFF24242B);
        graphics.fill(x + 3, y + 3, x + imageWidth - 3, y + 15, 0xFF3D3D48);

        // Основное хранилище: три ряда по девять слотов.
        graphics.fill(x + 5, y + 16, x + 171, y + 73, 0xFF17171C);
        drawSlots(graphics, x + 8, y + 18, 9, 3);

        // Экипировка и обе руки.
        graphics.fill(x + 182, y + 16, x + 225, y + 117, 0xFF17171C);
        drawSlots(graphics, x + 188, y + 18, 1, 4);
        drawSlots(graphics, x + 188, y + 98, 2, 1);

        // Сводка потребностей владельца и самого Орстеда.
        graphics.fill(x + 5, y + 77, x + 225, y + 101, 0xFF303039);

        // Инвентарь владельца и панель хотбара.
        graphics.fill(x + 5, y + 118, x + 225, y + 199, 0xFF17171C);
        drawSlots(graphics, x + 8, y + 122, 9, 3);
        drawSlots(graphics, x + 8, y + 180, 9, 1);
    }

    private void drawSlots(GuiGraphics graphics, int x, int y, int columns, int rows) {
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                int left = x + column * 18;
                int top = y + row * 18;
                // Берём штатную текстуру ячейки ванильного контейнера вместо самодельного квадрата.
                graphics.blit(VANILLA_SLOT_TEXTURE, left, top, 7, 17, 18, 18);
            }
        }
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, title, titleLabelX, titleLabelY, 0xF0F0F0, false);
        graphics.drawString(font, Component.literal("Хранилище Орстеда"), 8, 76, 0xD0D0D0, false);
        graphics.drawString(font, Component.literal("Еда " + menu.getFoodLevel() + "/20"),
                8, 88, 0xE4C879, false);
        graphics.drawString(font, Component.literal("Ваше HP: "
                        + menu.getOwnerHealthTenths() / 10.0F + "/"
                        + menu.getOwnerMaxHealthTenths() / 10.0F),
                82, 88, 0xE7A0A0, false);
        graphics.drawString(font, Component.literal("Голод: " + menu.getOwnerFood() + "/20"),
                178, 88, 0xE4C879, false);
        graphics.drawString(font, Component.literal("Экипировка"), 188, 6, 0xD0D0D0, false);
        graphics.drawString(font, Component.literal("Инвентарь владельца"),
                8, inventoryLabelY, 0xD0D0D0, false);
        graphics.drawString(font, Component.literal("Режим: "
                        + OrstedMode.byId(menu.getModeId()).getDisplayName()),
                8, 94, 0xA6D6B0, false);
    }
}
