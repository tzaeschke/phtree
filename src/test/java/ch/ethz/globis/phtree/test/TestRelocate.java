/*
 * Copyright 2016-2018 Tilmann Zäschke. All Rights Reserved.
 *
 * This file is part of the PH-Tree project.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ch.ethz.globis.phtree.test;

import ch.ethz.globis.phtree.PhTree;
import ch.ethz.globis.phtree.PhTree.RelocateHandler;
import ch.ethz.globis.phtree.PhTreeMultiMapF2;
import ch.ethz.globis.phtree.PhTreeMultiMapSF2;
import ch.ethz.globis.phtree.v13.PhTree13;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

public class TestRelocate {

    /**
     * Values are counters. A relocation moves part of the counter to the new key and adds it to
     * the counter there. This exercises both the "remainder stays" and "old key removed" paths.
     */
    private static class SplitHandler implements RelocateHandler<Integer> {
        int moved;

        @Override
        public Integer remainder(Integer oldEntry) {
            int keep = oldEntry / 2;
            moved = oldEntry - keep;
            return keep == 0 ? null : keep;
        }

        @Override
        public Integer merge(Integer newEntry) {
            return newEntry == null ? moved : newEntry + moved;
        }
    }

    private static long[] randomKey(Random r, int dim, int range) {
        long[] key = new long[dim];
        for (int d = 0; d < dim; d++) {
            // include negative values to hit differences in the sign bit
            key[d] = r.nextInt(2 * range) - range;
        }
        return key;
    }

    private static void checkTree(PhTree<Integer> tree, Map<List<Long>, Integer> ref) {
        assertEquals(ref.size(), tree.size());
        for (Map.Entry<List<Long>, Integer> e : ref.entrySet()) {
            long[] key = e.getKey().stream().mapToLong(Long::longValue).toArray();
            assertEquals(e.getValue(), tree.get(key));
        }
    }

    private static List<Long> asList(long[] key) {
        List<Long> list = new ArrayList<>(key.length);
        for (long k : key) {
            list.add(k);
        }
        return list;
    }

    private void runRelocate(PhTree<Integer> tree, int dim, int range, long seed) {
        Random r = new Random(seed);
        Map<List<Long>, Integer> ref = new HashMap<>();
        for (int i = 0; i < 300; i++) {
            long[] key = randomKey(r, dim, range);
            int value = 1 + r.nextInt(8);
            tree.put(key, value);
            ref.put(asList(key), value);
        }
        checkTree(tree, ref);

        SplitHandler handler = new SplitHandler();
        for (int i = 0; i < 3000; i++) {
            long[] oldKey = randomKey(r, dim, range);
            long[] newKey = r.nextInt(10) == 0 ? oldKey.clone() : randomKey(r, dim, range);
            if (r.nextInt(50) == 0) {
                // occasionally move into a far away area to change the tree structure
                newKey[r.nextInt(dim)] += (long) range << 20;
            }
            Integer oldValue = ref.get(asList(oldKey));
            boolean moved = tree.relocate(oldKey, newKey, handler);
            assertEquals(oldValue != null, moved);
            if (moved) {
                int keep = oldValue / 2;
                int move = oldValue - keep;
                if (Arrays.equals(oldKey, newKey)) {
                    ref.put(asList(oldKey), keep + move);
                } else {
                    if (keep == 0) {
                        ref.remove(asList(oldKey));
                    } else {
                        ref.put(asList(oldKey), keep);
                    }
                    ref.merge(asList(newKey), move, Integer::sum);
                }
            }
            if (i % 100 == 0) {
                checkTree(tree, ref);
            }
        }
        checkTree(tree, ref);
    }

    @Test
    public void testRelocatePhTree13() {
        for (int dim = 1; dim <= 6; dim++) {
            for (int range : new int[]{2, 10, 1000}) {
                runRelocate(new PhTree13<>(dim), dim, range, dim * 1000L + range);
            }
        }
    }

    @Test
    public void testRelocateDefaultImplementation() {
        // PhTree.create() returns a tree without a fast relocate() for dim >= 8
        for (int dim : new int[]{8, 10}) {
            runRelocate(PhTree.create(dim), dim, 3, dim);
        }
    }

    @Test
    public void testRelocateEmptyTree() {
        PhTree<Integer> tree = new PhTree13<>(2);
        assertFalse(tree.relocate(new long[]{1, 2}, new long[]{3, 4}, new SplitHandler()));
        assertEquals(0, tree.size());
    }

    @Test
    public void testRelocateAbort() {
        PhTree<Integer> tree = new PhTree13<>(2);
        tree.put(new long[]{1, 2}, 5);
        RelocateHandler<Integer> abort = new RelocateHandler<Integer>() {
            @Override
            public boolean canMove(Integer oldEntry) {
                return false;
            }

            @Override
            public Integer remainder(Integer oldEntry) {
                throw new AssertionError();
            }

            @Override
            public Integer merge(Integer newEntry) {
                throw new AssertionError();
            }
        };
        assertFalse(tree.relocate(new long[]{1, 2}, new long[]{3, 4}, abort));
        assertEquals(5, (int) tree.get(1, 2));
        assertNull(tree.get(3, 4));
        assertEquals(1, tree.size());
    }

    private static double[] randomPoint(Random r, int dim, int range) {
        double[] p = new double[dim];
        for (int d = 0; d < dim; d++) {
            p[d] = r.nextInt(range) - range / 2.0;
        }
        return p;
    }

    private static int count(Iterable<?> it) {
        int n = 0;
        for (Object ignored : it) {
            n++;
        }
        return n;
    }

    @Test
    public void testMultiMapF2Update() {
        for (int dim : new int[]{1, 2, 3, 10}) {
            Random r = new Random(dim);
            int range = 4;
            PhTreeMultiMapF2<Integer> idx = PhTreeMultiMapF2.create(dim);
            Map<Integer, double[]> ref = new HashMap<>();
            for (int id = 0; id < 200; id++) {
                double[] p = randomPoint(r, dim, range);
                idx.put(p, id);
                ref.put(id, p);
            }

            for (int i = 0; i < 2000; i++) {
                int id = r.nextInt(ref.size());
                double[] oldP = ref.get(id);
                double[] newP = r.nextInt(10) == 0 ? oldP.clone() : randomPoint(r, dim, range);
                // the value is not stored at a different point
                double[] wrongP = randomPoint(r, dim, range);
                if (!Arrays.equals(wrongP, oldP)) {
                    assertFalse(idx.update(wrongP, id, newP));
                }
                assertTrue(idx.update(oldP, id, newP));
                ref.put(id, newP);
                assertTrue(idx.contains(newP, id));
                if (!Arrays.equals(oldP, newP)) {
                    assertFalse(idx.contains(oldP, id));
                }
                assertEquals(ref.size(), idx.size());
            }

            // every point holds exactly the expected values
            Map<List<Double>, Integer> counts = new HashMap<>();
            for (double[] p : ref.values()) {
                List<Double> key = new ArrayList<>();
                for (double d : p) {
                    key.add(d);
                }
                counts.merge(key, 1, Integer::sum);
            }
            for (Map.Entry<Integer, double[]> e : ref.entrySet()) {
                assertTrue(idx.contains(e.getValue(), e.getKey()));
            }
            for (Map.Entry<List<Double>, Integer> e : counts.entrySet()) {
                double[] p = e.getKey().stream().mapToDouble(Double::doubleValue).toArray();
                assertEquals((int) e.getValue(), count(idx.get(p)));
            }
            assertEquals(counts.size(), idx.getInternalTree().size());
        }
    }

    @Test
    public void testMultiMapSF2Update() {
        for (int dim : new int[]{1, 2, 3}) {
            Random r = new Random(dim);
            int range = 3;
            PhTreeMultiMapSF2<Integer> idx = PhTreeMultiMapSF2.create(dim);
            Map<Integer, double[][]> ref = new HashMap<>();
            for (int id = 0; id < 200; id++) {
                double[] lo = randomPoint(r, dim, range);
                double[] up = lo.clone();
                for (int d = 0; d < dim; d++) {
                    up[d] += r.nextInt(2);
                }
                idx.put(lo, up, id);
                ref.put(id, new double[][]{lo, up});
            }

            for (int i = 0; i < 2000; i++) {
                int id = r.nextInt(ref.size());
                double[][] oldBox = ref.get(id);
                double[] lo = randomPoint(r, dim, range);
                double[] up = lo.clone();
                for (int d = 0; d < dim; d++) {
                    up[d] += r.nextInt(2);
                }
                assertTrue(idx.update(oldBox[0], oldBox[1], id, lo, up));
                assertFalse(idx.update(oldBox[0], oldBox[1], -1, lo, up));
                ref.put(id, new double[][]{lo, up});
                assertTrue(idx.contains(lo, up, id));
                if (!Arrays.equals(oldBox[0], lo) || !Arrays.equals(oldBox[1], up)) {
                    assertFalse(idx.contains(oldBox[0], oldBox[1], id));
                }
                assertEquals(ref.size(), idx.size());
            }
            for (Map.Entry<Integer, double[][]> e : ref.entrySet()) {
                assertTrue(idx.contains(e.getValue()[0], e.getValue()[1], e.getKey()));
            }
        }
    }
}
