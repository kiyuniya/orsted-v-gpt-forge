package ru.kiyuniya.orsted.data;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.block.Blocks;

import java.util.HashSet;
import java.util.Set;

/**
 * Запоминает блоки, поставленные игроками. Самостоятельный сбор ресурсов не будет
 * разбирать отмеченные блоки и будет избегать отмеченных строительных площадок.
 */
public final class OrstedWorldMemory extends SavedData {
    private static final String DATA_NAME = "orsted_world_memory";
    private final Set<Long> playerPlacedBlocks = new HashSet<>();

    public static OrstedWorldMemory get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                OrstedWorldMemory::load, OrstedWorldMemory::new, DATA_NAME);
    }

    public void markPlayerPlaced(BlockPos position) {
        if (playerPlacedBlocks.add(position.asLong())) setDirty();
    }

    public void unmarkPlayerPlaced(BlockPos position) {
        if (playerPlacedBlocks.remove(position.asLong())) setDirty();
    }

    public boolean isPlayerPlaced(BlockPos position) {
        return playerPlacedBlocks.contains(position.asLong());
    }

    public boolean isNearPlayerPlacedBlock(BlockPos center, int radius) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -Math.min(radius, 4); dy <= Math.min(radius, 4); dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (playerPlacedBlocks.contains(center.offset(dx, dy, dz).asLong())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public static OrstedWorldMemory load(CompoundTag tag) {
        OrstedWorldMemory memory = new OrstedWorldMemory();
        if (tag.contains("PlayerPlaced", 12)) {
            for (long position : tag.getLongArray("PlayerPlaced")) {
                memory.playerPlacedBlocks.add(position);
            }
        }
        return memory;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        long[] positions = new long[playerPlacedBlocks.size()];
        int index = 0;
        for (long position : playerPlacedBlocks) positions[index++] = position;
        tag.put("PlayerPlaced", new LongArrayTag(positions));
        return tag;
    }

    /**
     * Эвристика для построек, существовавших до установки мода: двери, кровати,
     * контейнеры, рабочие станции, стекло и стены рядом означают жилую/строительную зону.
     */
    public static boolean looksLikeBuiltArea(ServerLevel level, BlockPos center, int radius) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -2; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)) continue;
                    var state = level.getBlockState(pos);
                    if (state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST)
                            || state.is(Blocks.BARREL) || state.is(Blocks.CRAFTING_TABLE)
                            || state.is(Blocks.FURNACE) || state.is(Blocks.BLAST_FURNACE)
                            || state.is(Blocks.SMOKER) || state.is(BlockTags.BEDS)
                            || state.is(Blocks.OAK_DOOR) || state.is(Blocks.IRON_DOOR)
                            || state.is(Blocks.OAK_TRAPDOOR) || state.is(Blocks.GLASS)
                            || state.is(Blocks.GLASS_PANE) || state.is(Blocks.LANTERN)
                            || state.is(Blocks.WALL_TORCH) || state.is(Blocks.TORCH)
                            || state.hasBlockEntity()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public static boolean isSafeToHarvest(ServerLevel level, BlockPos position) {
        OrstedWorldMemory memory = get(level);
        if (memory.isPlayerPlaced(position) || memory.isNearPlayerPlacedBlock(position, 3)) return false;
        return !looksLikeBuiltArea(level, position, 4);
    }

    /** Контейнеры можно использовать только если они не принадлежат отмеченной игроком постройке. */
    public static boolean isSafeToAccessContainer(ServerLevel level, BlockPos position) {
        OrstedWorldMemory memory = get(level);
        if (memory.isPlayerPlaced(position) || memory.isNearPlayerPlacedBlock(position, 4)) return false;
        return !looksLikeBuiltAreaExcludingCenter(level, position, 4);
    }

    private static boolean looksLikeBuiltAreaExcludingCenter(ServerLevel level, BlockPos center, int radius) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -2; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)) continue;
                    var state = level.getBlockState(pos);
                    if (state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST)
                            || state.is(Blocks.BARREL) || state.is(Blocks.CRAFTING_TABLE)
                            || state.is(Blocks.FURNACE) || state.is(Blocks.BLAST_FURNACE)
                            || state.is(Blocks.SMOKER) || state.is(BlockTags.BEDS)
                            || state.is(Blocks.OAK_DOOR) || state.is(Blocks.IRON_DOOR)
                            || state.is(Blocks.OAK_TRAPDOOR) || state.is(Blocks.GLASS)
                            || state.is(Blocks.GLASS_PANE) || state.hasBlockEntity()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
    /**
     * Разрешает строительство только в пустой безопасной клетке вне отмеченной
     * игроком постройки. Используется короткими временными мостами при сопровождении.
     */
    public static boolean isSafeToBuild(ServerLevel level, BlockPos position) {
        if (!level.hasChunkAt(position)) return false;
        var state = level.getBlockState(position);
        if (!state.isAir() && !state.canBeReplaced()) return false;
        if (!state.getFluidState().isEmpty() || state.hasBlockEntity()) return false;

        OrstedWorldMemory memory = get(level);
        if (memory.isPlayerPlaced(position) || memory.isNearPlayerPlacedBlock(position, 2)) return false;
        return !looksLikeBuiltArea(level, position, 2);
    }

}
