package ru.kiyuniya.orsted.inventory;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.SimpleContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.ItemStackHandler;
import net.minecraftforge.items.SlotItemHandler;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.init.ModMenus;

/** 4 слота брони, 2 слота рук, 18 ячеек хранения и инвентарь игрока. */
public final class OrstedMenu extends AbstractContainerMenu {
    private static final int EQUIPMENT_SLOTS = 6;
    private static final int STORAGE_SLOTS = 18;
    private static final int NPC_SLOTS = EQUIPMENT_SLOTS + STORAGE_SLOTS;
    private final OrstedEntity orsted;

    public OrstedMenu(int id, Inventory playerInventory, FriendlyByteBuf data) {
        this(id, playerInventory, findEntity(playerInventory, data));
    }

    public OrstedMenu(int id, Inventory playerInventory, OrstedEntity orsted) {
        super(ModMenus.ORSTED.get(), id);
        this.orsted = orsted;
        ItemStackHandler handler = orsted != null ? orsted.getInventory() : new ItemStackHandler(STORAGE_SLOTS);

        if (orsted != null) {
            addSlot(new EquipmentSlotView(orsted, EquipmentSlot.HEAD, 8, 18));
            addSlot(new EquipmentSlotView(orsted, EquipmentSlot.CHEST, 8, 36));
            addSlot(new EquipmentSlotView(orsted, EquipmentSlot.LEGS, 8, 54));
            addSlot(new EquipmentSlotView(orsted, EquipmentSlot.FEET, 8, 72));
            addSlot(new EquipmentSlotView(orsted, EquipmentSlot.MAINHAND, 8, 98));
            addSlot(new EquipmentSlotView(orsted, EquipmentSlot.OFFHAND, 26, 98));
        } else {
            for (int i = 0; i < 4; i++) {
                addSlot(new Slot(new SimpleContainer(1), 0, 8, 18 + i * 18));
            }
            addSlot(new Slot(new SimpleContainer(1), 0, 8, 98));
            addSlot(new Slot(new SimpleContainer(1), 0, 26, 98));
        }

        // Личное хранение NPC: три ряда по шесть слотов.
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 6; column++) {
                addSlot(new SlotItemHandler(handler, row * 6 + column,
                        36 + column * 18, 18 + row * 18));
            }
        }

        // Инвентарь игрока.
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 9; column++) {
                addSlot(new Slot(playerInventory, column + row * 9 + 9,
                        8 + column * 18, 126 + row * 18));
            }
        }
        for (int column = 0; column < 9; column++) {
            addSlot(new Slot(playerInventory, column, 8 + column * 18, 180));
        }

        addDataSlot(new DataSlot() {
            private int clientValue = 20;
            @Override public int get() { return orsted == null ? clientValue : orsted.getFoodLevel(); }
            @Override public void set(int value) {
                clientValue = Math.max(0, Math.min(20, value));
                if (orsted != null) orsted.setFoodLevelFromMenuSync(clientValue);
            }
        });
        addDataSlot(new DataSlot() {
            private int clientValue = 500;
            @Override public int get() { return orsted == null ? clientValue : Math.round(orsted.getSaturationLevel() * 100.0F); }
            @Override public void set(int value) {
                clientValue = Math.max(0, Math.min(2000, value));
                if (orsted != null) orsted.setSaturationFromMenuSync(clientValue / 100.0F);
            }
        });
    }

    public int getFoodLevel() { return orsted == null ? 20 : orsted.getFoodLevel(); }
    public float getSaturationLevel() { return orsted == null ? 5.0F : orsted.getSaturationLevel(); }

    private static OrstedEntity findEntity(Inventory inventory, FriendlyByteBuf data) {
        int entityId = data.readInt();
        Entity entity = inventory.player.level().getEntity(entityId);
        return entity instanceof OrstedEntity orsted ? orsted : null;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;

        ItemStack source = slot.getItem();
        ItemStack copy = source.copy();
        boolean moved;
        if (index < NPC_SLOTS) {
            moved = moveItemStackTo(source, NPC_SLOTS, slots.size(), true);
        } else {
            if (source.getItem() instanceof ArmorItem) {
                moved = moveItemStackTo(source, 0, 4, false);
            } else {
                moved = false;
            }
            if (!moved && OrstedEntity.isUtilityTool(source)) {
                moved = moveItemStackTo(source, 4, 6, false);
            }
            if (!moved) moved = moveItemStackTo(source, EQUIPMENT_SLOTS, NPC_SLOTS, false);
        }
        if (!moved) return ItemStack.EMPTY;
        if (source.isEmpty()) slot.set(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, copy);
        return copy;
    }

    @Override
    public boolean stillValid(Player player) {
        return orsted != null && orsted.isAlive() && orsted.isOwnedBy(player)
                && orsted.distanceToSqr(player) <= 64.0D;
    }

    /** Slot напрямую отображает экипировку сущности, сохраняя её в NBT самой сущности. */
    private static final class EquipmentSlotView extends Slot {
        private final OrstedEntity entity;
        private final EquipmentSlot equipmentSlot;

        private EquipmentSlotView(OrstedEntity entity, EquipmentSlot equipmentSlot, int x, int y) {
            super(new SimpleContainer(1), 0, x, y);
            this.entity = entity;
            this.equipmentSlot = equipmentSlot;
        }
        @Override public ItemStack getItem() { return entity.getItemBySlot(equipmentSlot); }
        @Override public boolean hasItem() { return !getItem().isEmpty(); }
        @Override public boolean mayPlace(ItemStack stack) {
            if (equipmentSlot == EquipmentSlot.MAINHAND || equipmentSlot == EquipmentSlot.OFFHAND)
                return OrstedEntity.isAllowedCompanionItem(stack);
            return stack.getItem() instanceof ArmorItem armor && armor.getEquipmentSlot() == equipmentSlot;
        }
        @Override public int getMaxStackSize() { return 1; }
        @Override public ItemStack remove(int amount) {
            ItemStack current = entity.getItemBySlot(equipmentSlot);
            if (current.isEmpty()) return ItemStack.EMPTY;
            ItemStack removed = current.copy();
            entity.setItemSlot(equipmentSlot, ItemStack.EMPTY);
            setChanged();
            return removed;
        }
        @Override public void set(ItemStack stack) {
            entity.setItemSlot(equipmentSlot, stack.isEmpty() ? ItemStack.EMPTY : stack.copyWithCount(1));
            setChanged();
        }
    }
}
