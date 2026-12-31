package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.internal.terrain.TerrainClassifier;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.instance.block.Block;

import java.util.Arrays;

/**
 * Search-local vertical-bitset column cache for the 24 neighboring blocks
 * inspected by {@link TerrainClassifier#neighborType}.
 *
 * <p>Uses a compact 8x8 (64-slot) toroidal horizontal grid where each column
 * stores 64 vertical blocks in {@code long} bitmasks ({@code known},
 * {@code hazard}, {@code cleanCell}). Repeated lookups of overlapping wide-mob
 * footprints hit {@code cleanCell} in a single array access, while new cells
 * inspect 8 vertical 3-bit masks instead of 24 individual block lookups. Exact
 * hazard kinds are allocated lazily only when a hazard is encountered,
 * preserving canonical {@code (dx, dy, dz)} tie-breaking.</p>
 */
final class GroundHazards {
    private static final int SLOTS = 64;
    private static final int COORD_MASK = 7;
    private static final int X_SHIFT = 3;
    private static final TerrainType[] HAZARD_RESULTS = {
            null,
            TerrainType.DAMAGING_IN_NEIGHBOR,
            TerrainType.FIRE_IN_NEIGHBOR,
            TerrainType.WATER_BORDER,
            TerrainType.DAMAGE_CAUTIOUS
    };
    private static final int[] COLUMN_DX = {-1, -1, -1, 0, 0, 1, 1, 1};
    private static final int[] COLUMN_DZ = {-1, 0, 1, -1, 1, -1, 0, 1};

    private final int minY;
    private final int maxY;
    private int yOrigin;
    private int windowLowY;
    private int windowHighY;

    private final long[] colKeys = new long[SLOTS];
    private final long[] known = new long[SLOTS];
    private final long[] hazard = new long[SLOTS];
    private final long[] cleanCell = new long[SLOTS];
    private byte[][] kinds;

    GroundHazards(int minY, int maxY, int centerY) {
        this.minY = minY;
        this.maxY = maxY;
        recenter(centerY);
    }

    private void recenter(int centerY) {
        long base = Math.clamp((long) centerY - 32L,
                Integer.MIN_VALUE, (long) Integer.MAX_VALUE - 63L);
        this.yOrigin = (int) base;
        this.windowLowY = Math.max(minY, yOrigin);
        this.windowHighY = (int) Math.min((long) maxY, base + 63L);
    }

    TerrainType at(Block.Getter blocks, int x, int y, int z,
                   TerrainType fallback, TerrainClassification classification) {
        if (y <= windowLowY || y >= windowHighY) {
            if (y > minY && y < maxY) {
                recenter(y);
                // Every bit is relative to the window origin, so a moved window keeps nothing.
                Arrays.fill(known, 0L);
                Arrays.fill(hazard, 0L);
                Arrays.fill(cleanCell, 0L);
            } else {
                return fallbackNeighborType(blocks, x, y, z, fallback, classification);
            }
        }
        int ly = y - yOrigin;
        int centerSlot = slot(x, z);
        long centerKey = key(x, z);
        long centerBit = 1L << ly;
        if (colKeys[centerSlot] == centerKey && (cleanCell[centerSlot] & centerBit) != 0L) {
            return fallback;
        }
        long colMask = 7L << (ly - 1);
        int yLow = y - 1;
        for (int i = 0; i < 8; i++) {
            int bx = x + COLUMN_DX[i];
            int bz = z + COLUMN_DZ[i];
            int slot = slot(bx, bz);
            long k = claim(slot, key(bx, bz));
            if ((k & colMask) == colMask) {
                if ((hazard[slot] & colMask) != 0L) {
                    return exactScanWindow(blocks, x, y, z, ly, fallback, classification);
                }
                continue;
            }
            for (int dy = 0; dy < 3; dy++) {
                int bitIdx = ly - 1 + dy;
                long bit = 1L << bitIdx;
                if ((k & bit) == 0L) {
                    byte kind = hazardKind(TerrainClassifier.raw(
                            blocks.getBlock(bx, yLow + dy, bz, Block.Getter.Condition.TYPE), classification));
                    k |= bit;
                    known[slot] = k;
                    if (kind != 0) {
                        recordHazard(slot, bitIdx, bit, kind);
                        return exactScanWindow(blocks, x, y, z, ly, fallback, classification);
                    }
                } else if ((hazard[slot] & bit) != 0L) {
                    return exactScanWindow(blocks, x, y, z, ly, fallback, classification);
                }
            }
        }
        claim(centerSlot, centerKey);
        cleanCell[centerSlot] |= centerBit;
        return fallback;
    }

    private static int slot(int x, int z) {
        return ((x & COORD_MASK) << X_SHIFT) | (z & COORD_MASK);
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFF_FFFFL);
    }

    /** The known bits of the column held in this slot, evicting whichever other column was there. */
    private long claim(int slot, long key) {
        if (colKeys[slot] == key) return known[slot];
        colKeys[slot] = key;
        known[slot] = 0L;
        hazard[slot] = 0L;
        cleanCell[slot] = 0L;
        return 0L;
    }

    private TerrainType exactScanWindow(
            Block.Getter blocks, int x, int y, int z, int ly,
            TerrainType fallback, TerrainClassification classification) {
        for (int dx = -1; dx <= 1; dx++) {
            int bx = x + dx;
            for (int dy = -1; dy <= 1; dy++) {
                int by = y + dy;
                int bitIdx = ly + dy;
                long bit = 1L << bitIdx;
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    int bz = z + dz;
                    int slot = slot(bx, bz);
                    long k = claim(slot, key(bx, bz));
                    if ((k & bit) == 0L) {
                        byte kind = hazardKind(TerrainClassifier.raw(
                                blocks.getBlock(bx, by, bz, Block.Getter.Condition.TYPE), classification));
                        known[slot] = k | bit;
                        if (kind != 0) {
                            recordHazard(slot, bitIdx, bit, kind);
                            return HAZARD_RESULTS[kind];
                        }
                    } else if ((hazard[slot] & bit) != 0L) {
                        return HAZARD_RESULTS[kinds[slot][bitIdx]];
                    }
                }
            }
        }
        return fallback;
    }

    private TerrainType fallbackNeighborType(
            Block.Getter blocks, int x, int y, int z,
            TerrainType fallback, TerrainClassification classification) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                long byLong = (long) y + dy;
                if (byLong < minY || byLong > maxY) continue;
                int by = (int) byLong;
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    byte kind = hazardKind(TerrainClassifier.raw(
                            blocks.getBlock(x + dx, by, z + dz, Block.Getter.Condition.TYPE), classification));
                    if (kind != 0) return HAZARD_RESULTS[kind];
                }
            }
        }
        return fallback;
    }

    private void recordHazard(int slot, int bitIdx, long bit, byte kind) {
        hazard[slot] |= bit;
        if (kinds == null) kinds = new byte[colKeys.length][];
        byte[] table = kinds[slot];
        if (table == null) {
            table = new byte[64];
            kinds[slot] = table;
        }
        table[bitIdx] = kind;
    }

    private static byte hazardKind(TerrainType type) {
        return switch (type) {
            case DAMAGING -> 1;
            case FIRE, LAVA -> 2;
            case WATER -> 3;
            case DAMAGE_CAUTIOUS -> 4;
            default -> 0;
        };
    }
}
