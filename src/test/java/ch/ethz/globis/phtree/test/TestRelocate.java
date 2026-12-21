/*
 * Copyright 2016-2026 Tilmann Zäschke. All Rights Reserved.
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
import ch.ethz.globis.phtree.v11.PhTree11;
import ch.ethz.globis.phtree.v13.PhTree13;
import ch.ethz.globis.phtree.v16.PhTree16;
import ch.ethz.globis.phtree.v16hd.PhTree16HD;
import org.junit.Test;

import java.util.*;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class TestRelocate {

    /**
     * Values are counters. A relocation moves half of the counter (rounded up) to the new key
     * and adds it to the counter there. This covers both "remainder stays" and "old key removed".
     */
    private static class SplitHandler implements RelocateHandler<Integer> {
        private int moved;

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

    /** Keys include negative values to cover differences in the sign bit. */
    private static long[] randomKey(Random r, int dim, int range) {
        return r.longs(dim, -range, range).toArray();
    }

    private static List<Long> asList(long[] key) {
        return Arrays.stream(key).boxed().collect(Collectors.toList());
    }

    private static void check(PhTree<Integer> tree, Map<List<Long>, Integer> ref) {
        assertEquals(ref.size(), tree.size());
        ref.forEach((k, v) -> assertEquals(v, tree.get(k.stream().mapToLong(Long::longValue).toArray())));
    }

    private static void runRelocate(IntFunction<PhTree<Integer>> factory, int... dims) {
        for (int dim : dims) {
            for (int range : new int[]{2, 10, 1000}) {
                Random r = new Random(dim * 1000L + range);
                PhTree<Integer> tree = factory.apply(dim);
                Map<List<Long>, Integer> ref = new HashMap<>();
                for (int i = 0; i < 300; i++) {
                    long[] key = randomKey(r, dim, range);
                    int value = 1 + r.nextInt(8);
                    tree.put(key, value);
                    ref.put(asList(key), value);
                }

                SplitHandler handler = new SplitHandler();
                for (int i = 0; i < 3000; i++) {
                    long[] oldKey = randomKey(r, dim, range);
                    long[] newKey = r.nextInt(10) == 0 ? oldKey.clone() : randomKey(r, dim, range);
                    if (r.nextInt(50) == 0) {
                        // move far away to change the tree structure
                        newKey[r.nextInt(dim)] += (long) range << 20;
                    }
                    Integer oldValue = ref.get(asList(oldKey));
                    assertEquals(oldValue != null, tree.relocate(oldKey, newKey, handler));
                    if (oldValue != null && !Arrays.equals(oldKey, newKey)) {
                        int keep = oldValue / 2;
                        ref.compute(asList(oldKey), (k, v) -> keep == 0 ? null : keep);
                        ref.merge(asList(newKey), oldValue - keep, Integer::sum);
                    }
                    if (i % 100 == 0) {
                        check(tree, ref);
                    }
                }
                check(tree, ref);
            }
        }
    }

    @Test
    public void testRelocatePhTree13() {
        runRelocate(PhTree13::new, 1, 2, 3, 4, 5, 6);
    }

    @Test
    public void testRelocatePhTree16() {
        runRelocate(PhTree16::new, 1, 2, 3, 4, 5, 6, 8, 10);
    }

    @Test
    public void testRelocatePhTree16HD() {
        runRelocate(PhTree16HD::new, 1, 2, 3, 10, 64, 70);
    }

    @Test
    public void testRelocateDefaultImplementation() {
        // PhTree11 does not override relocate() and does not support compute()
        runRelocate(PhTree11::new, 3, 10);
    }

    @Test
    public void testRelocateEmptyTreeAndAbort() {
        SplitHandler abort = new SplitHandler() {
            @Override
            public boolean canMove(Integer oldEntry) {
                return false;
            }
        };
        for (PhTree<Integer> tree : Arrays.<PhTree<Integer>>asList(
                new PhTree11<>(2), new PhTree13<>(2), new PhTree16<>(2), new PhTree16HD<>(2))) {
            assertFalse(tree.relocate(new long[]{1, 2}, new long[]{3, 4}, new SplitHandler()));
            assertEquals(0, tree.size());

            tree.put(new long[]{1, 2}, 5);
            assertFalse(tree.relocate(new long[]{1, 2}, new long[]{3, 4}, abort));
            assertEquals(5, (int) tree.get(1, 2));
            assertNull(tree.get(3, 4));
            assertEquals(1, tree.size());
        }
    }

    @Test
    public void testRelocateMergeReturningNull() {
        RelocateHandler<Integer> broken = new RelocateHandler<Integer>() {
            @Override
            public Integer remainder(Integer oldEntry) {
                return null;
            }

            @Override
            public Integer merge(Integer newEntry) {
                return null;
            }
        };
        for (PhTree<Integer> tree : Arrays.<PhTree<Integer>>asList(
                new PhTree11<>(2), new PhTree13<>(2), new PhTree16<>(2), new PhTree16HD<>(2))) {
            tree.put(new long[]{1, 2}, 5);
            try {
                tree.relocate(new long[]{1, 2}, new long[]{3, 4}, broken);
                fail(tree.getClass().getSimpleName());
            } catch (NullPointerException e) {
                // expected
            }
        }
    }

    @Test
    public void testRelocateWithinLeafThatGetsMerged() {
        // A and B form a leaf node below the root (postLen 2, they differ in bit 2). C lies in another
        // slot of that leaf. Moving A to C removes A, so the leaf is merged into the root; C must then
        // be inserted from the root, not from the discarded leaf. F keeps the root from being the leaf.
        long[] a = {4, 0};
        long[] b = {0, 0};
        long[] c = {0, 4};
        long[] f = {-1, -1};
        for (PhTree<Integer> tree : Arrays.<PhTree<Integer>>asList(
                new PhTree13<>(2), new PhTree16<>(2), new PhTree16HD<>(2))) {
            String msg = tree.getClass().getSimpleName();
            tree.put(a, 1);
            tree.put(b, 5);
            tree.put(f, 7);

            // SplitHandler moves all of a value of 1.
            assertTrue(msg, tree.relocate(a, c, new SplitHandler()));

            assertFalse(msg, tree.contains(a));
            assertEquals(msg, 1, (int) tree.get(c));
            assertEquals(msg, 5, (int) tree.get(b));
            assertEquals(msg, 7, (int) tree.get(f));
            assertEquals(msg, 3, tree.size());
            assertEquals(msg, 2, tree.getStats().getNodeCount());
        }
    }

    @Test
    public void testRelocateNullValues() {
        // Stored null values must count as existing entries, and as "no entry" for merge().
        RelocateHandler<Integer> handler = new RelocateHandler<Integer>() {
            @Override
            public Integer remainder(Integer oldEntry) {
                return oldEntry == null ? 7 : null;
            }

            @Override
            public Integer merge(Integer newEntry) {
                return newEntry == null ? 1 : newEntry + 1;
            }
        };
        List<PhTree<Integer>> trees = new ArrayList<>();
        for (int dim : new int[]{2, 10}) {
            trees.addAll(Arrays.asList(new PhTree11<>(dim), new PhTree13<>(dim), new PhTree16<>(dim)));
        }
        // Only v16hd supports more than 63 dimensions.
        for (int dim : new int[]{2, 10, 70}) {
            trees.add(new PhTree16HD<>(dim));
        }
        for (PhTree<Integer> tree : trees) {
            int dim = tree.getDim();
            long[] k1 = new long[dim];
            long[] k2 = k1.clone();
            k2[0] = 1;                  // close to k1
            long[] k3 = k1.clone();
            k3[dim - 1] = 1L << 40;     // far from k1 and k2
            tree.put(k1, null);
            tree.put(k2, null);

            // Old value is null: 7 stays, 1 moves to the new key.
            assertTrue(tree.relocate(k1, k3, handler));
            // Old value 1 moves completely; the null at the new key counts as no entry.
            assertTrue(tree.relocate(k3, k2, handler));

            String msg = tree.getClass().getSimpleName() + " dim=" + dim;
            assertEquals(msg, 7, (int) tree.get(k1));
            assertEquals(msg, 1, (int) tree.get(k2));
            assertFalse(msg, tree.contains(k3));
            assertEquals(msg, 2, tree.size());
        }
    }

    /** Grid points: a small range creates many keys with several values. */
    private static double[] randomPoint(Random r, int dim, int range) {
        return r.ints(dim, 0, range).asDoubleStream().toArray();
    }

    @Test
    public void testMultiMapF2Update() {
        // dim 10 uses PH-Tree v16, the others use v13. Multimaps don't work on v16hd (no compute()).
        for (int dim : new int[]{1, 2, 3, 10}) {
            Random r = new Random(dim);
            PhTreeMultiMapF2<Integer> idx = PhTreeMultiMapF2.create(dim);
            List<double[]> ref = new ArrayList<>();
            for (int id = 0; id < 200; id++) {
                ref.add(randomPoint(r, dim, 4));
                idx.put(ref.get(id), id);
            }

            for (int i = 0; i < 2000; i++) {
                int id = r.nextInt(ref.size());
                double[] oldP = ref.get(id);
                double[] newP = r.nextInt(10) == 0 ? oldP.clone() : randomPoint(r, dim, 4);
                assertFalse(idx.update(oldP, -1, newP));
                assertTrue(idx.update(oldP, id, newP));
                ref.set(id, newP);
                assertTrue(idx.contains(newP, id));
                assertEquals(Arrays.equals(oldP, newP), idx.contains(oldP, id));
                assertEquals(ref.size(), idx.size());
            }

            // Each point holds exactly the expected values, without duplicates.
            Map<List<Double>, List<Integer>> expected = new HashMap<>();
            for (int id = 0; id < ref.size(); id++) {
                List<Double> p = Arrays.stream(ref.get(id)).boxed().collect(Collectors.toList());
                expected.computeIfAbsent(p, k -> new ArrayList<>()).add(id);
            }
            expected.forEach((p, ids) -> {
                List<Integer> actual = new ArrayList<>();
                idx.get(p.stream().mapToDouble(Double::doubleValue).toArray()).forEach(actual::add);
                Collections.sort(actual);
                assertEquals(ids, actual);
            });
            assertEquals(expected.size(), idx.getInternalTree().size());
        }
    }

    @Test
    public void testMultiMapSF2Update() {
        // The backing tree has 2*dim dimensions: dim 5 uses PH-Tree v16, the others use v13.
        for (int dim : new int[]{1, 2, 3, 5}) {
            Random r = new Random(dim);
            PhTreeMultiMapSF2<Integer> idx = PhTreeMultiMapSF2.create(dim);
            List<double[][]> ref = new ArrayList<>();
            for (int id = 0; id < 200; id++) {
                double[] lo = randomPoint(r, dim, 3);
                ref.add(new double[][]{lo, Arrays.stream(lo).map(d -> d + r.nextInt(2)).toArray()});
                idx.put(ref.get(id)[0], ref.get(id)[1], id);
            }

            for (int i = 0; i < 2000; i++) {
                int id = r.nextInt(ref.size());
                double[][] oldB = ref.get(id);
                double[] lo = randomPoint(r, dim, 3);
                double[][] newB = {lo, Arrays.stream(lo).map(d -> d + r.nextInt(2)).toArray()};
                assertFalse(idx.update(oldB[0], oldB[1], -1, newB[0], newB[1]));
                assertTrue(idx.update(oldB[0], oldB[1], id, newB[0], newB[1]));
                ref.set(id, newB);
                assertTrue(idx.contains(newB[0], newB[1], id));
                assertEquals(Arrays.deepEquals(oldB, newB), idx.contains(oldB[0], oldB[1], id));
                assertEquals(ref.size(), idx.size());
            }
            for (int id = 0; id < ref.size(); id++) {
                assertTrue(idx.contains(ref.get(id)[0], ref.get(id)[1], id));
            }
        }
    }
}
