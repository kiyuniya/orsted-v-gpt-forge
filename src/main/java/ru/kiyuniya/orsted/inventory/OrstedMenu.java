package ru.kiyuniya.orsted.inventory;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.ItemStackHandler;
import net.minecraftforge.items.SlotItemHandler;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.init.ModMenus;

/** Полноценное хранилище из 36 ячеек, четыре слота брони, две руки и инвентарь владельца. */
public final class OrstedMenu extends AbstractContainerMenu {
    private static final int EQUIPMENT_SLOTS = 6;
    private static final int STORAGE_SLOTS = 36;
    private static final int NPC_SLOTS = EQUIPMENT_SLOTS + STORAGE_SLOTS;
    private final OrstedEntity orsted;
    private int ownerHealthTenths = 200;
    private int ownerMaxHealthTenths = 200;
    private int ownerFood = 20;
    private int modeId;

    public OrstedMenu(int id, Inventory playerInventory, FriendlyByteBuf data) {
        this(id, playerInventory, findEntity(playerInventory, data));
    }

    public OrstedMenu(int id, Inventory playerInventory, OrstedEntity orsted) {
        super(ModMenus.ORSTED.get(), id);
        this.orsted = orsted;
        ItemStackHandler handler = orsted != null ? orsted.getInventory() : new ItemStackHandler(STORAGE_SLOTS);

        if (orsted != null) {
            addSlot(new EquipmentSlotView(orsted, EquipmentSlot.HEAD, 188, 18));
            addSlot(new EquipmentSlotView(orsted, EquipmentSlot.CHEST, 188, 36));
            addSlot(new EquipmentSlotView(orsted, EquipmentSlot.LEGS, 188, 54));
            addSlot(new EquipmentSlotView(orsted, EquipmentSlot.FEET, 188, 72));
            addSlot(new EquipmentSlotView(orsted, EquipmentSlot.MAINHAND, 188, 108));
            addSlot(new EquipmentSlotView(orsted, EquipmentSlot.OFFHAND, 206, 108));
        } else {
            for (int i = 0; i < 4; i++) addSlot(new Slot(new SimpleContainer(1), 0, 188, 18 + i * 18));
            addSlot(new Slot(new SimpleContainer(1), 0, 188, 98));
            addSlot(new Slot(new SimpleContainer(1), 0, 206, 98));
        }

        // Три ряда по девять — стандартный основной инвентарь игрока.
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 9; column++) {
                addSlot(new SlotItemHandler(handler, row * 9 + column,
                        8 + column * 18, 18 + row * 18));
            }
        }
        // Девять быстрых слотов Орстеда — отдельная строка, как хотбар игрока.
        for (int column = 0; column < 9; column++) {
            addSlot(new SlotItemHandler(handler, 27 + column,
                    8 + column * 18, 78));
        }

        // Инвентарь владельца.
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 9; column++) {
                addSlot(new Slot(playerInventory, column + row * 9 + 9,
                        8 + column * 18, 152 + row * 18));
            }
        }
        for (int column = 0; column < 9; column++) {
            addSlot(new Slot(playerInventory, column, 8 + column * 18, 210));
        }

        addDataSlot(new DataSlot() {
            @Override public int get() {
                return Math.max(0, Math.min(32767, Math.round(playerInventory.player.getHealth() * 10.0F)));
            }
            @Override public void set(int value) { ownerHealthTenths = Math.max(0, value); }
        });
        addDataSlot(new DataSlot() {
            @Override public int get() {
                return Math.max(1, Math.min(32767, Math.round(playerInventory.player.getMaxHealth() * 10.0F)));
            }
            @Override public void set(int value) { ownerMaxHealthTenths = Math.max(1, value); }
        });
        addDataSlot(new DataSlot() {
            @Override public int get() { return playerInventory.player.getFoodData().getFoodLevel(); }
            @Override public void set(int value) { ownerFood = Math.max(0, Math.min(20, value)); }
        });
        addDataSlot(new DataSlot() {
            @Override public int get() { return orsted == null ? modeId : orsted.getMode().getId(); }
            @Override public void set(int value) { modeId = Math.max(0, Math.min(2, value)); }
        });
    }

    public int getFoodLevel() { return orsted == null ? 20 : orsted.getFoodLevel(); }
    public float getOrstedHealth() { return orsted == null ? 0.0F : orsted.getHealth(); }
    public float getOrstedMaxHealth() { return orsted == null ? 20.0F : orsted.getMaxHealth(); }
    public float getSaturationLevel() { return orsted == null ? 5.0F : orsted.getSaturationLevel(); }
    public int getOwnerHealthTenths() { return ownerHealthTenths; }
    public int getOwnerMaxHealthTenths() { return ownerMaxHealthTenths; }
    public int getOwnerFood() { return ownerFood; }
    public int getModeId() { return modeId; }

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
            if (!moved && (OrstedEntity.isMeleeWeapon(source) || OrstedEntity.isRangedWeapon(source))) {
                moved = moveItemStackTo(source, 4, 5, false);
            }
            if (!moved && OrstedEntity.isShield(source)) {
                moved = moveItemStackTo(source, 5, 6, false);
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

    /** Слот отображает экипировку сущности и пишет изменения в её стандартные EquipmentSlot. */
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
                return OrstedEntity.isAllowedHandItem(stack);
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
