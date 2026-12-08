package ca.atlasengine.pathfinding.internal.search;

import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class TargetSelectionTest {
    @Test
    void multiTargetObserveMatchesBruteForceAcrossAllSpreadAxes() {
        var random = new SplittableRandom(0x12345);
        int[][] scales = {{200, 10, 10}, {10, 200, 10}, {10, 10, 200}};
        for (int[] scale : scales) {
            List<Point> targets = new ArrayList<>();
            for (int i = 0; i < 64; i++) {
                targets.add(new Vec(
                        random.nextInt(-scale[0], scale[0] + 1),
                        random.nextInt(-scale[1], scale[1] + 1),
                        random.nextInt(-scale[2], scale[2] + 1)));
            }
            var selection = new TargetSelection(targets);
            for (int q = 0; q < 200; q++) {
                int qx = random.nextInt(-scale[0] - 20, scale[0] + 21);
                int qy = random.nextInt(-scale[1] - 20, scale[1] + 21);
                int qz = random.nextInt(-scale[2] - 20, scale[2] + 21);
                SearchNode node = new SearchNode(qx, qy, qz);
                float actual = selection.observe(node);

                double bestSq = Double.POSITIVE_INFINITY;
                for (Point t : targets) {
                    double dx = (double) t.blockX() - qx;
                    double dy = (double) t.blockY() - qy;
                    double dz = (double) t.blockZ() - qz;
                    double sq = dx * dx + dy * dy + dz * dz;
                    if (sq < bestSq) bestSq = sq;
                }
                assertEquals((float) Math.sqrt(bestSq), actual);
            }
        }
    }

    @Test
    void selectReachedAndSelectUnreachedPreserveOriginalTargetOrderTieBreaking() {
        // Deliberately unsorted so AABB sorting permutes indices relative to input order.
        List<Point> targets = List.of(
                new Vec(50, 0, 0),
                new Vec(-50, 0, 0),
                new Vec(10, 0, 0),   // origIndex 2
                new Vec(-10, 0, 0),  // origIndex 3
                new Vec(30, 0, 0),
                new Vec(-30, 0, 0),
                new Vec(20, 0, 0),
                new Vec(-20, 0, 0),
                new Vec(40, 0, 0),
                new Vec(-40, 0, 0));
        var selection = new TargetSelection(targets);

        SearchNode nearPos10 = new SearchNode(9, 0, 0);
        nearPos10.depth = 5;
        SearchNode nearNeg10 = new SearchNode(-9, 0, 0);
        nearNeg10.depth = 5;
        SearchNode exactPos10 = new SearchNode(10, 0, 0);
        exactPos10.depth = 6;

        selection.observe(nearNeg10);
        selection.observe(nearPos10);

        // Both nearPos10 (for target origIndex=2) and nearNeg10 (for target origIndex=3)
        // have manhattan=1 and depth=5; origIndex=2 must win deterministically.
        assertSame(nearPos10, selection.selectUnreached());
        assertNull(selection.selectReached(nearPos10, 0));
        assertSame(nearPos10, selection.selectReached(nearPos10, 1));

        selection.observe(exactPos10);
        assertSame(exactPos10, selection.selectReached(exactPos10, 0));
    }
}
