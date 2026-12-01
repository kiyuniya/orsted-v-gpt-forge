package ru.kiyuniya.orsted.client.screen;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import ru.kiyuniya.orsted.inventory.OrstedMenu;
import ru.kiyuniya.orsted.entity.OrstedMode;

/**
 * Экран использует ту же ванильную текстуру инвентаря, что и обычный игрок.
 * Верхний блок — инвентарь Орстеда, нижний — стандартные 3 ряда и хотбар игрока.
 */
public final class OrstedScreen extends AbstractContainerScreen<OrstedMenu> {
    private static final ResourceLocation INVENTORY_TEXTURE =
            new ResourceLocation("minecraft", "textures/gui/container/inventory.png");

    public OrstedScreen(OrstedMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 230;
        imageHeight = 240;
        inventoryLabelY = 136;
        titleLabelX = 8;
        titleLabelY = 6;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;

        // Те же пиксели ячеек, что использует стандартный инвентарь игрока.
        graphics.blit(INVENTORY_TEXTURE, x, y + 8, 0, 83, 176, 58);
        graphics.blit(INVENTORY_TEXTURE, x, y + 70, 0, 142, 176, 18);
        graphics.blit(INVENTORY_TEXTURE, x, y + 152, 0, 83, 176, 83);

        // Область экипировки использует штатные слот-спрайты ванильного экрана.
        graphics.blit(INVENTORY_TEXTURE, x + 188, y + 18, 7, 83, 18, 18);
        graphics.blit(INVENTORY_TEXTURE, x + 188, y + 36, 7, 83, 18, 18);
        graphics.blit(INVENTORY_TEXTURE, x + 188, y + 54, 7, 83, 18, 18);
        graphics.blit(INVENTORY_TEXTURE, x + 188, y + 72, 7, 83, 18, 18);
        graphics.blit(INVENTORY_TEXTURE, x + 188, y + 108, 7, 83, 18, 18);
        graphics.blit(INVENTORY_TEXTURE, x + 206, y + 108, 7, 83, 18, 18);

        graphics.fill(x + 184, y + 136, x + 226, y + 232, 0x66000000);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, Component.literal("Инвентарь Орстеда"), 8, titleLabelY, 0x404040, false);
        graphics.drawString(font, Component.literal("Инвентарь"), 8, inventoryLabelY, 0x404040, false);

        graphics.drawString(font, Component.literal("Орстед"), 185, 6, 0x404040, false);
        graphics.drawString(font, Component.literal("Броня"), 185, 94, 0x404040, false);
        graphics.drawString(font, Component.literal("Руки"), 185, 128, 0x404040, false);

        graphics.drawString(font, Component.literal("Еда " + menu.getFoodLevel() + "/20"),
                185, 148, 0xE4C879, false);
        graphics.drawString(font, Component.literal("HP " + Math.round(menu.getOrstedHealth()) + "/"
                        + Math.round(menu.getOrstedMaxHealth())),
                185, 160, 0xE7A0A0, false);
        graphics.drawString(font, Component.literal("Ваша еда " + menu.getOwnerFood() + "/20"),
                185, 174, 0xE4C879, false);
        graphics.drawString(font, Component.literal("Ваше HP "
                        + menu.getOwnerHealthTenths() / 10.0F + "/"
                        + menu.getOwnerMaxHealthTenths() / 10.0F),
                185, 188, 0xE7A0A0, false);
        graphics.drawString(font, Component.literal(OrstedMode.byId(menu.getModeId()).getDisplayName()),
                185, 208, 0xA6D6B0, false);
    }
}
