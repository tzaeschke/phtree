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

import ch.ethz.globis.phtree.*;
import ch.ethz.globis.phtree.v13.PhTree13;
import ch.ethz.globis.phtree.v13SynchedPool.PhTree13SP;
import ch.ethz.globis.phtree.v16.PhTree16;
import ch.ethz.globis.phtree.v16hd.PhTree16HD;
import org.junit.Test;

import java.util.*;
import java.util.function.IntFunction;

import static org.junit.Assert.*;

/**
 * Test queryAll() with result limits and with filters that also reject whole nodes.
 * Also test queryAll() and query() with large keys.
 */
public class TestQueryAll {

    @Test
    public void testPhTree13() {
        run(PhTree13::new, 1, 2, 3, 7, 9);
    }

    @Test
    public void testPhTree13SP() {
        run(PhTree13SP::new, 1, 2, 3, 7, 8, 9, 10);
    }

    @Test
    public void testPhTree16() {
        run(PhTree16::new, 1, 2, 3, 7, 9);
    }

    @Test
    public void testPhTree16HD() {
        run(PhTree16HD::new, 1, 2, 3, 7, 65);
    }

    @Test
    public void testMaxResultsZero() {
        testMaxResultsZero(PhTree13::new);
        testMaxResultsZero(PhTree13SP::new);
        testMaxResultsZero(PhTree16::new);
        testMaxResultsZero(PhTree16HD::new);
    }

    private void testMaxResultsZero(IntFunction<PhTree<Integer>> factory) {
        // With 7 dimensions, PH-Tree v13 uses a different algorithm for sparse queries.
        Random r = new Random(0);
        PhTree<Integer> tree = factory.apply(7);
        for (int i = 0; i < 300; i++) {
            long[] key = r.longs(7).toArray();
            tree.put(key, i);
            assertTrue(tree.queryAll(key, key, 0, null, e -> e).isEmpty());
            assertEquals(1, tree.queryAll(key, key, 1, null, e -> e).size());
        }
    }

    /** These keys use all 64 bits, i.e. the root node can have children that have no infix. */
    @Test
    public void testLargeKeys() {
        for (int dim : new int[]{3, 8, 10}) {
            testLargeKeys(new PhTree13<>(dim));
            testLargeKeys(new PhTree13SP<>(dim));
            testLargeKeys(new PhTree16<>(dim));
            testLargeKeys(new PhTree16HD<>(dim));
        }
    }

    private void testLargeKeys(PhTree<Integer> tree) {
        int dim = tree.getDim();
        Random r = new Random(dim);
        List<long[]> keys = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            long[] key = r.longs(dim).toArray();
            tree.put(key, i);
            keys.add(key);
        }

        for (long[] key : keys) {
            checkQuery(tree, keys, key, key);
            long[] key2 = keys.get(r.nextInt(keys.size()));
            long[] min = new long[dim];
            long[] max = new long[dim];
            for (int d = 0; d < dim; d++) {
                min[d] = Math.min(key[d], key2[d]);
                max[d] = Math.max(key[d], key2[d]);
            }
            checkQuery(tree, keys, min, max);
        }
    }

    private void checkQuery(PhTree<Integer> tree, List<long[]> keys, long[] min, long[] max) {
        PhFilterWindow window = new PhFilterWindow();
        window.set(min, max);
        Set<Integer> expected = new HashSet<>();
        for (int i = 0; i < keys.size(); i++) {
            if (window.isValid(keys.get(i))) {
                expected.add(i);
            }
        }

        List<Integer> result = tree.queryAll(min, max, Integer.MAX_VALUE, null, PhEntry::getValue);
        assertEquals(expected.size(), result.size());
        assertEquals(expected, new HashSet<>(result));

        result = new ArrayList<>();
        tree.query(min, max).forEachRemaining(result::add);
        assertEquals(expected.size(), result.size());
        assertEquals(expected, new HashSet<>(result));
    }

    private void run(IntFunction<PhTree<Integer>> factory, int... dims) {
        for (int dim : dims) {
            Random r = new Random(dim);
            PhTree<Integer> tree = factory.apply(dim);
            List<long[]> keys = new ArrayList<>();
            for (int i = 0; i < 1000; i++) {
                long[] key = r.longs(dim, -1000, 1000).toArray();
                if (tree.put(key, i) == null) {
                    keys.add(key);
                }
            }

            for (int i = 0; i < 100; i++) {
                PhFilterWindow window = new PhFilterWindow();
                window.set(r.longs(dim, -1200, 0).toArray(), r.longs(dim, 0, 1200).toArray());
                check(tree, keys, r, window);

                PhFilterDistance distance = new PhFilterDistance();
                distance.set(keys.get(r.nextInt(keys.size())), PhDistanceL.THIS, 800 * Math.sqrt(dim));
                check(tree, keys, r, distance);
            }
        }
    }

    private void check(PhTree<Integer> tree, List<long[]> keys, Random r, PhFilter filter) {
        long[] min = r.longs(tree.getDim(), -1200, 0).toArray();
        long[] max = r.longs(tree.getDim(), 0, 1200).toArray();
        PhFilterWindow query = new PhFilterWindow();
        query.set(min, max);
        Set<String> expected = new HashSet<>();
        for (long[] key : keys) {
            if (query.isValid(key) && filter.isValid(key)) {
                expected.add(Arrays.toString(key));
            }
        }

        List<String> result = tree.queryAll(min, max, Integer.MAX_VALUE, filter, e -> Arrays.toString(e.getKey()));
        assertEquals(expected.size(), result.size());
        assertEquals(expected, new HashSet<>(result));

        // The limit applies after filtering
        int limit = 1 + r.nextInt(20);
        result = tree.queryAll(min, max, limit, filter, e -> Arrays.toString(e.getKey()));
        assertEquals(Math.min(limit, expected.size()), result.size());
        assertTrue(expected.containsAll(result));
    }
}
