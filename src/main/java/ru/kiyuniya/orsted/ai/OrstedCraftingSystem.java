package ru.kiyuniya.orsted.ai;

import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.items.ItemStackHandler;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedReaction;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Использует настоящий RecipeManager мира для крафта из личного хранилища Орстеда.
 * Все операции сначала моделируются на копии инвентаря: ингредиенты не тратятся,
 * если результат или контейнерные остатки некуда положить.
 */
public final class OrstedCraftingSystem {
    private OrstedCraftingSystem() {
    }

    public static boolean craftOne(OrstedEntity orsted, ServerLevel level) {
        ItemStackHandler storage = orsted.getInventory();
        CraftingContextMenu menu = new CraftingContextMenu();
        TransientCraftingContainer grid = new TransientCraftingContainer(menu, 3, 3);

        Optional<Recipe<net.minecraft.world.Container>> maybeRecipe =
                findRecipe(level, grid, storage);
        if (maybeRecipe.isEmpty()) return false;

        Recipe<net.minecraft.world.Container> recipe = maybeRecipe.get();
        if (recipe.isSpecial()) return false;

        ItemStack result = recipe.assemble(grid, level.registryAccess());
        if (result.isEmpty() || isDisallowedOutput(result)) return false;

        NonNullList<ItemStack> remaining = recipe.getRemainingItems(grid);
        if (!canStoreAll(storage, result, remaining)) return false;

        Map<Integer, Integer> requiredBySlot = allocateIngredients(recipe, grid, storage);
        if (requiredBySlot.isEmpty()) return false;

        // Ещё раз проверяем совпадение прямо перед списанием, чтобы не тратить ресурсы на устаревший план.
        for (Map.Entry<Integer, Integer> entry : requiredBySlot.entrySet()) {
            if (storage.getStackInSlot(entry.getKey()).getCount() < entry.getValue()) return false;
        }

        for (Map.Entry<Integer, Integer> entry : requiredBySlot.entrySet()) {
            storage.extractItem(entry.getKey(), entry.getValue(), false);
        }

        if (!orsted.storeItemFromWork(result.copy())) {
            // Проверка копии инвентаря должна исключать эту ветку; если модификация другого
            // инвентаря вмешалась в тот же тик, не уничтожаем предметы — выдаём результат рядом.
            net.minecraft.world.level.block.Block.popResource(level, orsted.blockPosition(), result);
        }

        for (ItemStack leftover : remaining) {
            if (leftover.isEmpty()) continue;
            if (!orsted.storeItemFromWork(leftover.copy())) {
                net.minecraft.world.level.block.Block.popResource(level, orsted.blockPosition(), leftover.copy());
            }
        }

        orsted.setReactionFromAwareness(OrstedReaction.THINKING, 26);
        return true;
    }

    private static Optional<Recipe<net.minecraft.world.Container>> findRecipe(
            ServerLevel level, TransientCraftingContainer grid, ItemStackHandler storage) {
        // Пробуем рецепты мира в порядке регистрации. Подбираем простейший набор
        // ингредиентов по списку рецепта и проверяем его настоящим RecipeManager.
        for (Recipe<?> candidate : level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING)) {
            if (candidate.isSpecial() || isDisallowedOutput(candidate.getResultItem(level.registryAccess()))) {
                continue;
            }
            grid.clearContent();
            Map<Integer, Integer> planned = new HashMap<>();
            if (!fillGrid(candidate, grid, storage, planned)) continue;

            // RecipeManager хранит разные разновидности Recipe с разными типами Container.
            // Здесь все кандидаты от RecipeType.CRAFTING работают с CraftingContainer,
            // который наследует Container; raw-вызов избегает ошибки capture type CAP#1.
            @SuppressWarnings({"rawtypes", "unchecked"})
            Recipe rawRecipe = candidate;
            if (!rawRecipe.matches(grid, level)) continue;

            @SuppressWarnings("unchecked")
            Recipe<net.minecraft.world.Container> cast =
                    (Recipe<net.minecraft.world.Container>) (Recipe<?>) candidate;
            ItemStack output = cast.assemble(grid, level.registryAccess());
            if (output.isEmpty() || isDisallowedOutput(output)) continue;

            ItemStackHandler trial = copyStorage(storage);
            if (trial == null) continue;
            // Распределяем результат по всем ячейкам как в настоящем хранилище.
            trial = copyStorage(storage);
            if (trial == null) continue;
            ItemStack outputLeft = insertAcross(trial, output.copy());
            if (!outputLeft.isEmpty()) continue;

            NonNullList<ItemStack> leftovers = cast.getRemainingItems(grid);
            boolean remainingFits = true;
            for (ItemStack leftover : leftovers) {
                if (leftover.isEmpty()) continue;
                if (!insertAcross(trial, leftover.copy()).isEmpty()) {
                    remainingFits = false;
                    break;
                }
            }
            if (remainingFits) return Optional.of(cast);
        }
        return Optional.empty();
    }

    private static boolean fillGrid(Recipe<?> recipe, TransientCraftingContainer grid,
                                    ItemStackHandler storage, Map<Integer, Integer> planned) {
        NonNullList<Ingredient> ingredients = recipe.getIngredients();
        if (ingredients.isEmpty()) return false;

        if (recipe instanceof ShapedRecipe shaped) {
            int width = shaped.getWidth();
            int height = shaped.getHeight();
            if (width > 3 || height > 3 || ingredients.size() < width * height) return false;
            for (int row = 0; row < height; row++) {
                for (int column = 0; column < width; column++) {
                    int ingredientIndex = row * width + column;
                    Ingredient ingredient = ingredients.get(ingredientIndex);
                    if (!placeIngredient(ingredient, row * 3 + column, grid, storage, planned)) {
                        if (ingredient.getItems().length > 0) return false;
                    }
                }
            }
            return true;
        }

        if (recipe instanceof ShapelessRecipe) {
            int slot = 0;
            for (Ingredient ingredient : ingredients) {
                if (ingredient.getItems().length == 0) continue;
                while (slot < 9 && !grid.getItem(slot).isEmpty()) slot++;
                if (slot >= 9 || !placeIngredient(ingredient, slot, grid, storage, planned)) return false;
                slot++;
            }
            return true;
        }

        return false;
    }

    private static boolean placeIngredient(Ingredient ingredient, int gridSlot,
                                           TransientCraftingContainer grid,
                                           ItemStackHandler storage,
                                           Map<Integer, Integer> planned) {
        if (ingredient.getItems().length == 0) return true;

        for (int sourceSlot = 0; sourceSlot < storage.getSlots(); sourceSlot++) {
            ItemStack source = storage.getStackInSlot(sourceSlot);
            int alreadyUsed = planned.getOrDefault(sourceSlot, 0);
            if (source.isEmpty() || source.getCount() <= alreadyUsed || !ingredient.test(source)) continue;

            planned.put(sourceSlot, alreadyUsed + 1);
            grid.setItem(gridSlot, source.copyWithCount(1));
            return true;
        }
        return false;
    }

    private static Map<Integer, Integer> allocateIngredients(Recipe<?> recipe,
                                                             TransientCraftingContainer grid,
                                                             ItemStackHandler storage) {
        Map<Integer, Integer> allocations = new HashMap<>();
        // Снова сопоставляем каждый предмет сетки с реальными слотами хранилища.
        // Дубли ингредиентов учитываются через счётчик уже распределённых единиц.
        for (int gridSlot = 0; gridSlot < grid.getContainerSize(); gridSlot++) {
            ItemStack needed = grid.getItem(gridSlot);
            if (needed.isEmpty()) continue;

            for (int storageSlot = 0; storageSlot < storage.getSlots(); storageSlot++) {
                ItemStack available = storage.getStackInSlot(storageSlot);
                int allocated = allocations.getOrDefault(storageSlot, 0);
                if (!available.isEmpty() && available.getCount() > allocated
                        && ItemStack.isSameItemSameTags(available, needed)) {
                    allocations.put(storageSlot, allocated + 1);
                    break;
                }
            }
        }
        int gridIngredientCount = 0;
        for (int slot = 0; slot < grid.getContainerSize(); slot++) {
            if (!grid.getItem(slot).isEmpty()) gridIngredientCount++;
        }
        int allocationCount = allocations.values().stream().mapToInt(Integer::intValue).sum();
        return allocationCount == gridIngredientCount ? allocations : Map.of();
    }

    private static boolean canStoreAll(ItemStackHandler storage, ItemStack result,
                                       NonNullList<ItemStack> remaining) {
        ItemStackHandler simulated = copyStorage(storage);
        if (simulated == null || !insertAcross(simulated, result.copy()).isEmpty()) return false;
        for (ItemStack leftover : remaining) {
            if (!leftover.isEmpty() && !insertAcross(simulated, leftover.copy()).isEmpty()) return false;
        }
        return true;
    }

    private static ItemStackHandler copyStorage(ItemStackHandler storage) {
        try {
            ItemStackHandler copy = new ItemStackHandler(storage.getSlots());
            copy.deserializeNBT(storage.serializeNBT());
            return copy;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static ItemStack insertAcross(ItemStackHandler storage, ItemStack stack) {
        ItemStack remainder = stack;
        for (int slot = 0; slot < storage.getSlots() && !remainder.isEmpty(); slot++) {
            remainder = storage.insertItem(slot, remainder, false);
        }
        return remainder;
    }

    private static boolean isDisallowedOutput(ItemStack stack) {
        return stack.isEmpty() || stack.getItem() instanceof SwordItem
                || stack.getItem() instanceof BowItem || stack.getItem() instanceof CrossbowItem
                || stack.getItem() instanceof TridentItem || stack.getItem() instanceof AxeItem
                || stack.getItem() instanceof ShieldItem;
    }

    private static final class CraftingContextMenu extends AbstractContainerMenu {
        private CraftingContextMenu() {
            super(MenuType.CRAFTING, -1);
        }

        @Override
        public ItemStack quickMoveStack(Player player, int index) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean stillValid(Player player) {
            return true;
        }
    }
}
