package ca.atlasengine.pathfinding.internal.search;

import ca.atlasengine.pathfinding.terrain.TerrainClassification;
import ca.atlasengine.pathfinding.internal.terrain.TerrainClassifier;
import ca.atlasengine.pathfinding.terrain.TerrainType;
import net.minestom.server.instance.block.Block;
import org.junit.jupiter.api.Test;

import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroundHazardsTest {
    @Test
    void repeatedLookupsReuseReadsAndEvictedCoordinatesAreReclassified() {
        int[] reads = {0};
        Block.Getter world = (x, y, z, condition) -> {
            reads[0]++;
            if (x == -1 && y == 1 && z == 0) return Block.CACTUS;
            if (x == 255 && y == 1 && z == 0) return Block.WATER;
            return Block.AIR;
        };
        var hazards = new GroundHazards(Integer.MIN_VALUE, Integer.MAX_VALUE, 0);
        var profile = TerrainClassification.NONE;
        assertEquals(TerrainType.DAMAGING_IN_NEIGHBOR, hazards.at(world, 0, 1, 0, TerrainType.WALKABLE, profile));
        int firstReads = reads[0];
        assertEquals(TerrainType.DAMAGING_IN_NEIGHBOR, hazards.at(world, 0, 1, 0, TerrainType.WALKABLE, profile));
        assertEquals(firstReads, reads[0]);
        assertEquals(TerrainType.WATER_BORDER, hazards.at(world, 256, 1, 0, TerrainType.WALKABLE, profile));
        assertEquals(TerrainType.DAMAGING_IN_NEIGHBOR, hazards.at(world, 0, 1, 0, TerrainType.WALKABLE, profile));
    }

    @Test
    void matchesCanonicalNeighborTypeAcrossMixedHazardsAndChunkletBoundaries() {
        Block[] palette = {
                Block.AIR, Block.AIR, Block.AIR, Block.STONE,
                Block.CACTUS, Block.FIRE, Block.LAVA, Block.WATER, Block.WITHER_ROSE
        };
        Block[][][] grid = new Block[12][10][12];
        var random = new SplittableRandom(0x5EED);
        for (int x = 0; x < grid.length; x++) {
            for (int y = 0; y < grid[x].length; y++) {
                for (int z = 0; z < grid[x][y].length; z++) {
                    grid[x][y][z] = palette[random.nextInt(palette.length)];
                }
            }
        }
        int offsetX = -6, offsetY = -3, offsetZ = -6;
        Block.Getter world = (x, y, z, condition) -> {
            int gx = x - offsetX, gy = y - offsetY, gz = z - offsetZ;
            if (gx < 0 || gx >= grid.length || gy < 0 || gy >= grid[0].length || gz < 0 || gz >= grid[0][0].length) {
                return Block.AIR;
            }
            return grid[gx][gy][gz];
        };
        var hazards = new GroundHazards(Integer.MIN_VALUE, Integer.MAX_VALUE, 0);
        for (int x = offsetX + 1; x < offsetX + grid.length - 1; x++) {
            for (int y = offsetY + 1; y < offsetY + grid[0].length - 1; y++) {
                for (int z = offsetZ + 1; z < offsetZ + grid[0][0].length - 1; z++) {
                    TerrainType expected = TerrainClassifier.neighborType(
                            world, x, y, z, TerrainType.OPEN, TerrainClassification.NONE);
                    TerrainType actual = hazards.at(
                            world, x, y, z, TerrainType.OPEN, TerrainClassification.NONE);
                    int fx = x, fy = y, fz = z;
                    assertEquals(expected, actual, () -> "mismatch at (" + fx + "," + fy + "," + fz + ")");
                }
            }
        }
    }

    @Test
    void buildHeightBoundsPreventOutOfWorldReadsAtExtremeCoordinates() {
        for (int minY : new int[]{Integer.MIN_VALUE + 1, -64, Integer.MAX_VALUE - 3}) {
            int maxY = minY + 2;
            Block.Getter world = (x, y, z, condition) -> {
                assertTrue(y >= minY && y <= maxY, () -> "out of bounds read at y=" + y);
                return Block.AIR;
            };
            var hazards = new GroundHazards(minY, maxY, minY);
            for (int x : new int[]{Integer.MIN_VALUE, 0, Integer.MAX_VALUE}) {
                for (int y = minY; y <= maxY; y++) {
                    assertEquals(TerrainType.WALKABLE,
                            hazards.at(world, x, y, 0, TerrainType.WALKABLE, TerrainClassification.NONE));
                }
            }
        }
    }

    @Test
    void recenteringAcrossTallVerticalSpanPreservesExactHazardResults() {
        Block.Getter world = (x, y, z, condition) -> {
            if (x == 1 && y == 1 && z == 0) return Block.CACTUS;
            if (x == 1 && y == 90 && z == 0) return Block.LAVA;
            if (x == 1 && y == -50 && z == 0) return Block.WATER;
            return Block.AIR;
        };
        var hazards = new GroundHazards(-64, 319, 1);
        assertEquals(TerrainType.DAMAGING_IN_NEIGHBOR,
                hazards.at(world, 0, 1, 0, TerrainType.WALKABLE, TerrainClassification.NONE));
        assertEquals(TerrainType.FIRE_IN_NEIGHBOR,
                hazards.at(world, 0, 90, 0, TerrainType.WALKABLE, TerrainClassification.NONE));
        assertEquals(TerrainType.WATER_BORDER,
                hazards.at(world, 0, -50, 0, TerrainType.WALKABLE, TerrainClassification.NONE));
        assertEquals(TerrainType.WALKABLE,
                hazards.at(world, 0, 120, 0, TerrainType.WALKABLE, TerrainClassification.NONE));
    }

    @Test
    void evictionAcrossWideGridMatchesCanonicalNeighborType() {
        Block[] palette = {
                Block.AIR, Block.AIR, Block.AIR, Block.STONE,
                Block.CACTUS, Block.FIRE, Block.LAVA, Block.WATER, Block.WITHER_ROSE
        };
        Block[][][] grid = new Block[24][6][24];
        var random = new SplittableRandom(0xCAFE);
        for (int x = 0; x < grid.length; x++) {
            for (int y = 0; y < grid[x].length; y++) {
                for (int z = 0; z < grid[x][y].length; z++) {
                    grid[x][y][z] = palette[random.nextInt(palette.length)];
                }
            }
        }
        Block.Getter world = (x, y, z, condition) -> {
            if (x < 0 || x >= grid.length || y < 0 || y >= grid[0].length || z < 0 || z >= grid[0][0].length) {
                return Block.AIR;
            }
            return grid[x][y][z];
        };
        var hazards = new GroundHazards(0, 64, 2);
        for (int x = 1; x < grid.length - 1; x++) {
            for (int y = 1; y < grid[0].length - 1; y++) {
                for (int z = 1; z < grid[0][0].length - 1; z++) {
                    TerrainType expected = TerrainClassifier.neighborType(
                            world, x, y, z, TerrainType.WALKABLE, TerrainClassification.NONE);
                    TerrainType actual = hazards.at(
                            world, x, y, z, TerrainType.WALKABLE, TerrainClassification.NONE);
                    int fx = x, fy = y, fz = z;
                    assertEquals(expected, actual, () -> "wide mismatch at (" + fx + "," + fy + "," + fz + ")");
                }
            }
        }
    }
}
