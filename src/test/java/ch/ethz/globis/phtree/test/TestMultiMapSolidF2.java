/*
 * Copyright 2011-2016 ETH Zurich. All Rights Reserved.
 *
 * This software is the proprietary information of ETH Zurich.
 * Use is subject to license terms.
 */
package ch.ethz.globis.phtree.test;

import ch.ethz.globis.phtree.*;
import ch.ethz.globis.phtree.PhTreeMultiMapSF2.PhExtentSF;
import ch.ethz.globis.phtree.PhTreeMultiMapSF2.PhIteratorSF;
import ch.ethz.globis.phtree.PhTreeMultiMapSF2.PhKnnQuerySF;
import ch.ethz.globis.phtree.PhTreeMultiMapSF2.PhQuerySF;
import ch.ethz.globis.phtree.util.BitTools;
import ch.ethz.globis.phtree.util.Bits;
import ch.ethz.globis.phtree.pre.PreProcessorRangeF;
import ch.ethz.globis.phtree.util.PhTreeStats;
import org.junit.Test;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import static org.junit.Assert.*;

public class TestMultiMapSolidF2 {

    private <T> PhTreeMultiMapSF2<T> newTree(int dim) {
        return PhTreeMultiMapSF2.create(dim);
    }

    /**
     * With more than 30 dimensions the multimap uses a PhTree16HD, which needs compute().
     */
    @Test
    public void testCRUD_HighDim() {
        final int DIM = 31;
        PhTreeMultiMapSF2<Integer> idx = newTree(DIM);
        Random rnd = new Random(0);
        List<double[]> keys = new ArrayList<>();
        int id = 0;
        for (int i = 0; i < 200; i++) {
            double[] vLo = new double[DIM];
            for (int j = 0; j < DIM; j++) {
                vLo[j] = rnd.nextInt(4);
            }
            keys.add(vLo);
            for (int x = 0; x < 3; x++) {
                assertTrue(idx.put(vLo, vLo, id++));
            }
        }
        assertEquals(keys.size() * 3, idx.size());
        id = 0;
        for (double[] v : keys) {
            for (int x = 0; x < 3; x++) {
                assertTrue(idx.contains(v, v, id));
                assertTrue(idx.remove(v, v, id++));
            }
        }
        assertEquals(0, idx.size());
    }

    /**
     * Queries and update() on a multimap that uses a PhTree16HD.
     */
    @Test
    public void testQueriesAndUpdate_HighDim() {
        final int DIM = 31;
        final int N = 600;
        PhTreeMultiMapSF2<Integer> idx = newTree(DIM);
        Random rnd = new Random(0);
        double[][] lower = new double[N / 3][DIM];
        double[][] upper = new double[N / 3][DIM];
        for (int i = 0; i < lower.length; i++) {
            for (int j = 0; j < DIM; j++) {
                lower[i][j] = rnd.nextInt(4);
                upper[i][j] = lower[i][j] + rnd.nextInt(3);
            }
        }
        Set<Integer> expected = new HashSet<>();
        for (int id = 0; id < N; id++) {
            idx.put(lower[id / 3], upper[id / 3], id);
            if (lower[id / 3][0] <= 1) {
                expected.add(id);
            }
        }

        double[] min = new double[DIM];
        double[] max = new double[DIM];
        Arrays.fill(max, 9);
        max[0] = 1;
        Set<Integer> found = new HashSet<>();
        idx.queryIntersect(min, max).forEachRemaining(found::add);
        assertEquals(expected, found);

        for (int id = 0; id < N; id++) {
            int to = (id * 7) % lower.length;
            assertTrue(idx.update(lower[id / 3], upper[id / 3], id, lower[to], upper[to]));
            assertTrue(idx.contains(lower[to], upper[to], id));
            assertEquals(N, idx.size());
        }
    }

    /**
     * Compares all methods that change the multimap with a simple reference multimap. There are only
     * few keys and values, so that keys often have no value, a single value, or several values.
     */
    @Test
    public void testAgainstReference() {
        for (int dim : new int[]{2, 10, 31}) {
            PhTreeMultiMapSF2<Integer> idx = newTree(dim);
            Random r = new Random(dim);
            final int nKeys = 20;
            double[][] lower = new double[nKeys][dim];
            double[][] upper = new double[nKeys][dim];
            for (int i = 0; i < nKeys; i++) {
                lower[i][0] = i / 2;
                upper[i][0] = i;
                upper[i][dim - 1] += i % 3;
            }
            List<List<Integer>> ref = new ArrayList<>();
            for (int i = 0; i < nKeys; i++) {
                ref.add(new ArrayList<>());
            }

            for (int i = 0; i < 20_000; i++) {
                int id = r.nextInt(nKeys);
                List<Integer> values = ref.get(id);
                Integer v = r.nextInt(4);
                Integer v2 = r.nextInt(4);
                boolean exists = values.contains(v);
                String msg = "dim=" + dim + " i=" + i;
                switch (r.nextInt(10)) {
                    case 0:
                        assertTrue(msg, idx.put(lower[id], upper[id], v));
                        values.add(v);
                        break;
                    case 1:
                        assertEquals(msg, exists, idx.remove(lower[id], upper[id], v));
                        values.remove(v);
                        break;
                    case 2:
                        List<Integer> removed = new ArrayList<>();
                        idx.remove(lower[id], upper[id]).forEach(removed::add);
                        assertEquals(msg, sorted(values), sorted(removed));
                        values.clear();
                        break;
                    case 3:
                        assertEquals(msg, exists ? v : null, idx.putIfAbsent(lower[id], upper[id], v));
                        if (!exists) {
                            values.add(v);
                        }
                        break;
                    case 4:
                        assertEquals(msg, exists, idx.replace(lower[id], upper[id], v, v2));
                        if (exists) {
                            values.set(values.indexOf(v), v2);
                        }
                        break;
                    case 5:
                        assertEquals(msg, exists ? null : v2,
                                idx.computeIfAbsent(lower[id], upper[id], v, (lo, up) -> v2));
                        if (!exists) {
                            values.add(v2);
                        }
                        break;
                    case 6:
                        assertNull(msg, idx.computeIfPresent(lower[id], upper[id], v, (lo, up, old) -> {
                            assertEquals(v, old);
                            return null;
                        }));
                        values.remove(v);
                        break;
                    case 7:
                        Integer newValue = r.nextInt(3) == 0 ? null : v2;
                        assertEquals(msg, newValue, idx.compute(lower[id], upper[id], v, (lo, up, old) -> {
                            assertEquals(exists ? v : null, old);
                            return newValue;
                        }));
                        if (exists) {
                            values.remove(v);
                        }
                        if (newValue != null) {
                            values.add(newValue);
                        }
                        break;
                    case 8:
                        int id2 = r.nextInt(nKeys);
                        assertEquals(msg, exists, idx.update(lower[id], upper[id], v, lower[id2], upper[id2]));
                        if (exists) {
                            values.remove(v);
                            ref.get(id2).add(v);
                        }
                        break;
                    default:
                        if (r.nextInt(100) == 0) {
                            idx.clear();
                            ref.forEach(List::clear);
                        }
                }

                int size = 0;
                for (int j = 0; j < nKeys; j++) {
                    List<Integer> found = new ArrayList<>();
                    idx.get(lower[j], upper[j]).forEach(found::add);
                    assertEquals(msg, sorted(ref.get(j)), sorted(found));
                    size += found.size();
                }
                assertEquals(msg, size, idx.size());
            }
        }
    }

    private static List<Integer> sorted(List<Integer> list) {
        List<Integer> result = new ArrayList<>(list);
        // Fails for null, which must never be returned.
        Collections.sort(result);
        for (Integer i : result) {
            assertNotNull(i);
        }
        return result;
    }

    @Test
    public void testPutNull() {
        PhTreeMultiMapSF2<Integer> idx = newTree(2);
        double[] key = {1, 2};
        assertThrows(NullPointerException.class, () -> idx.put(key, key, null));
        assertEquals(0, idx.size());
        idx.put(key, key, 1);
        assertThrows(NullPointerException.class, () -> idx.put(key, key, null));
        assertEquals(1, idx.size());
    }

    /** Keys with a wrong number of dimensions must be rejected before anything is changed. */
    @Test
    public void testWrongNumberOfDimensions() {
        for (int dim : new int[]{3, 10}) {
            PhTreeMultiMapSF2<Integer> idx = newTree(dim);
            double[] key = new double[dim];
            idx.put(key, key, 1);
            for (double[] wrong : new double[][]{new double[dim - 1], new double[dim + 1]}) {
                Class<IllegalArgumentException> e = IllegalArgumentException.class;
                assertThrows(e, () -> idx.put(wrong, wrong, 2));
                assertThrows(e, () -> idx.putIfAbsent(wrong, wrong, 2));
                assertThrows(e, () -> idx.update(wrong, wrong, 1, key, key));
                assertThrows(e, () -> idx.update(key, key, 1, wrong, wrong));
                assertThrows(e, () -> idx.put(key, wrong, 2));
                assertThrows(e, () -> idx.update(key, wrong, 1, key, key));
                assertThrows(e, () -> idx.update(key, key, 1, key, wrong));
                assertTrue(idx.contains(key, key, 1));
                assertEquals(1, idx.size());
            }
        }
    }

    @Test
    public void testCRUD() {
        final Random rnd = new Random(0);
        final int DIM = 2;
        final int DX = 3;
        final int N = 1000;
        PhTreeMultiMapSF2<Integer> idx = newTree(DIM);
        HashMap<Integer, PhEntrySF<Integer>> map = new HashMap<>();

        int id = 1;
        for (int i = 0; i < N; i++) {
            double[] vLo = new double[DIM];
            double[] vUp = new double[DIM];
            for (int j = 0; j < DIM; j++) {
                vLo[j] = rnd.nextDouble();
                vUp[j] = vLo[j] + 0.1 * rnd.nextDouble();
            }
            for (int x = 0; x < DX; x++) {
                map.put(id, new PhEntrySF<>(vLo, vUp, id));
                assertTrue(idx.put(vLo, vUp, id));
                assertTrue(idx.contains(vLo, vUp, id));
                ArrayList<Integer> list = new ArrayList<>();
                idx.get(vLo, vUp).forEach(list::add);
                for (int x2 = 0; x2 <= x; x2++) {
                    assertTrue(list.contains(id - x2));
                }
                id++;
            }
        }

        assertEquals(N * DX, map.size());
        assertEquals(N * DX, idx.size());

        // replace values
        for (Map.Entry<Integer, PhEntrySF<Integer>> e2 : map.entrySet()) {
            PhEntrySF<Integer> e = e2.getValue();
            assertTrue(idx.replace(e.lower(), e.upper(), e2.getKey(), -e2.getKey()));
        }

        assertEquals(N * DX, idx.size());

        // update keys
        for (Map.Entry<Integer, PhEntrySF<Integer>> e2 : map.entrySet()) {
            PhEntrySF<Integer> e = e2.getValue();
            double[] vLo2 = new double[DIM];
            double[] vUp2 = new double[DIM];
            for (int j = 0; j < DIM; j++) {
                // preserve duplicates
                vLo2[j] = e.lower()[j] + 0.1;
                vUp2[j] = e.upper()[j] + 0.1;
            }
            assertTrue(idx.update(e.lower(), e.upper(), -e2.getKey(), vLo2, vUp2));
            assertFalse(idx.update(e.lower(), e.upper(), -e2.getKey(), vLo2, vUp2));
            map.put(e2.getKey(), new PhEntrySF<>(vLo2, vUp2, e2.getKey()));
        }

        assertEquals(N * DX, idx.size());

        // remove
        for (Map.Entry<Integer, PhEntrySF<Integer>> e2 : map.entrySet()) {
            PhEntrySF<Integer> e = e2.getValue();
            if (idx.size() < N * DX / 2) {
                // The key may have already been removed
                if (idx.get(e.lower(), e.upper()).iterator().hasNext()) {
                    assertEquals(-e2.getKey(), (int) idx.remove(e.lower(), e.upper()).iterator().next());
                }
                assertFalse(idx.remove(e.lower(), e.upper()).iterator().hasNext());
                assertFalse(idx.remove(e.lower(), e.upper(), -e2.getKey()));
            } else {
                assertTrue(idx.remove(e.lower(), e.upper(), -e2.getKey()));
                assertFalse(idx.remove(e.lower(), e.upper(), -e2.getKey()));
            }
        }

        assertEquals(0, idx.size());
    }

    /**
     * Test CRUD operations with new JDK 8 functions: putIfAbsent(), computeIfAbsent(), compute(), computeIfPresent().
     */
    @Test
    public void testCRUD_JDK8() {
        final Random rnd = new Random(0);
        final int DIM = 2;
        final int DX = 3;
        final int N = 1000;
        PhTreeMultiMapSF2<Integer> idx = newTree(DIM);
        HashMap<Integer, PhEntrySF<Integer>> map = new HashMap<>();

        int id = 1;
        for (int i = 0; i < N; i++) {
            double[] vLo = new double[DIM];
            double[] vUp = new double[DIM];
            for (int j = 0; j < DIM; j++) {
                vLo[j] = rnd.nextDouble();
                vUp[j] = vLo[j] + 0.1 * rnd.nextDouble();
            }
            for (int x = 0; x < DX; x++) {
                map.put(id, new PhEntrySF<>(vLo, vUp, id));
                switch (rnd.nextInt(3)) {
                    case 0:
                        assertNull(idx.putIfAbsent(vLo, vUp, id));
                        assertEquals(id, (int) idx.putIfAbsent(vLo, vUp, id));
                        break;
                    case 1: {
                        final int id2 = id;
                        assertEquals(id2, (int) idx.computeIfAbsent(vLo, vUp, id2, (l2, u2) -> id2));
                        assertNull(idx.computeIfAbsent(vLo, vUp, id2, (l2, u2) -> id2));
                        break;
                    }
                    case 2:
                        final int id2 = id;
                        assertEquals(id2, (int) idx.compute(vLo, vUp, id, (l2, u2, idNull2) -> id2));
                        // idempotent operation:
                        assertEquals(id2, (int) idx.compute(vLo, vUp, id, (l2, u2, idNull2) -> id2));
                        break;
                    default:
                        throw new IllegalStateException();
                }
                assertTrue(idx.contains(vLo, vUp, id));
                assertTrue(idx.get(vLo, vUp).iterator().hasNext());
                id++;
            }
        }

        assertEquals(N * DX, map.size());
        assertEquals(N * DX, idx.size());

        for (Map.Entry<Integer, PhEntrySF<Integer>> e2 : map.entrySet()) {
            PhEntrySF<Integer> e = e2.getValue();
            assertTrue(idx.contains(e.lower(), e.upper(), e2.getKey()));
        }

        // replace values
        for (Map.Entry<Integer, PhEntrySF<Integer>> e2 : map.entrySet()) {
            PhEntrySF<Integer> e = e2.getValue();
            if (rnd.nextBoolean()) {
                assertEquals(-e2.getKey(), (int) idx.compute(e.lower(), e.upper(), e2.getKey(), (up, lo, id2) -> -id2));
            } else {
                assertEquals(-e2.getKey(), (int) idx.computeIfPresent(e.lower(), e.upper(), e2.getKey(), (lo, up, id2) -> -id2));
            }
        }

        assertEquals(N * DX, idx.size());

        // remove
        for (Map.Entry<Integer, PhEntrySF<Integer>> e2 : map.entrySet()) {
            PhEntrySF<Integer> e = e2.getValue();
            if (idx.size() <= N * DX / 2) {
                assertNull(idx.compute(e.lower(), e.upper(), -e2.getKey(), (lo, up, id2) -> null));
                assertNull(idx.compute(e.lower(), e.upper(), -e2.getKey(), (lo, up, id2) -> null));
            } else {
                assertNull(idx.computeIfPresent(e.lower(), e.upper(), -e2.getKey(), (lo, up, id2) -> null));
                assertNull(idx.computeIfPresent(e.lower(), e.upper(), -e2.getKey(), (lo, up, id2) -> null));
            }
            assertFalse(idx.contains(e.lower(), e.upper(), e2.getKey()));
        }

        assertEquals(0, idx.size());
    }


    @Test
    public void testQueryIntersectMini() {
        PhTreeMultiMapSF2<double[]> idx = newTree(2);
        idx.put(new double[]{1.9, 1.9}, new double[]{2.1, 2.1}, new double[]{2, 2});
        idx.put(new double[]{1.9, 1.9}, new double[]{2.1, 2.1}, new double[]{2, 2});
        idx.put(new double[]{1.9, 1.9}, new double[]{2.1, 2.1}, new double[]{2, 2});
        idx.put(new double[]{0.9, 0.9}, new double[]{1.1, 1.1}, new double[]{1, 1});
        idx.put(new double[]{0.9, 2.9}, new double[]{1.1, 3.1}, new double[]{1, 3});
        idx.put(new double[]{2.9, 0.9}, new double[]{3.1, 1.1}, new double[]{3, 1});

        List<PhEntrySF<double[]>> result;
        result = toList(idx.queryIntersect(new double[]{3, 3}, new double[]{3, 3}));
        assertTrue(result.isEmpty());

        result = toList(idx.queryIntersect(new double[]{2, 2}, new double[]{2, 2}));
        assertEquals(3, result.size());
        check(result.get(0).value(), 2, 2);
        check(result.get(1).value(), 2, 2);
        check(result.get(2).value(), 2, 2);

        result = toList(idx.queryIntersect(new double[]{1, 1}, new double[]{1, 1}));
        assertEquals(1, result.size());
        check(result.get(0).value(), 1, 1);

        result = toList(idx.queryIntersect(new double[]{1, 3}, new double[]{1, 3}));
        assertEquals(1, result.size());
        check(result.get(0).value(), 1, 3);

        result = toList(idx.queryIntersect(new double[]{3, 1}, new double[]{3, 1}));
        assertEquals(1, result.size());
        check(result.get(0).value(), 3, 1);
    }

    @Test
    public void testQueryIncludeMini() {
        PhTreeMultiMapSF2<double[]> idx = newTree(2);
        idx.put(new double[]{1.9, 1.9}, new double[]{2.1, 2.1}, new double[]{2, 2});
        idx.put(new double[]{1.9, 1.9}, new double[]{2.1, 2.1}, new double[]{2, 2});
        idx.put(new double[]{1.9, 1.9}, new double[]{2.1, 2.1}, new double[]{2, 2});
        idx.put(new double[]{0.9, 0.9}, new double[]{1.1, 1.1}, new double[]{1, 1});
        idx.put(new double[]{0.9, 2.9}, new double[]{1.1, 3.1}, new double[]{1, 3});
        idx.put(new double[]{2.9, 0.9}, new double[]{3.1, 1.1}, new double[]{3, 1});

        List<PhEntrySF<double[]>> result;
        result = toList(idx.queryInclude(new double[]{3, 3}, new double[]{3, 3}));
        assertTrue(result.isEmpty());

        result = toList(idx.queryInclude(new double[]{2, 2}, new double[]{2, 2}));
        assertTrue(result.isEmpty());
        result = toList(idx.queryInclude(new double[]{1.9, 1.9}, new double[]{2.1, 2.1}));
        assertEquals(3, result.size());
        check(result.get(0).value(), 2, 2);
        check(result.get(1).value(), 2, 2);
        check(result.get(2).value(), 2, 2);

        result = toList(idx.queryInclude(new double[]{0.8, 0.8}, new double[]{1.2, 1.2}));
        assertEquals(1, result.size());
        check(result.get(0).value(), 1, 1);

        result = toList(idx.queryInclude(new double[]{0.8, 2.8}, new double[]{1.2, 3.2}));
        assertEquals(1, result.size());
        check(result.get(0).value(), 1, 3);

        result = toList(idx.queryInclude(new double[]{2.8, 0.8}, new double[]{3.2, 1.2}));
        assertEquals(1, result.size());
        check(result.get(0).value(), 3, 1);
    }

    @Test
    public void testKNN() {
        PhTreeMultiMapSF2<double[]> idx = newTree(2);
        idx.put(new double[]{1.9, 1.9}, new double[]{2.1, 2.1}, new double[]{2, 2});
        idx.put(new double[]{1.9, 1.9}, new double[]{2.1, 2.1}, new double[]{2, 2});
        idx.put(new double[]{1.9, 1.9}, new double[]{2.1, 2.1}, new double[]{2, 2});
        idx.put(new double[]{0.9, 0.9}, new double[]{1.1, 1.1}, new double[]{1, 1});
        idx.put(new double[]{0.9, 2.9}, new double[]{1.1, 3.1}, new double[]{1, 3});
        idx.put(new double[]{2.9, 0.9}, new double[]{3.1, 1.1}, new double[]{3, 1});

        List<PhEntryDistSF<double[]>> result = toList(idx.nearestNeighbour(0, 3, 3));
        assertTrue(result.isEmpty());

        result = toList(idx.nearestNeighbour(3, 2, 2));
        check(result.get(0).lower(), 1.9, 1.9);
        check(result.get(0).upper(), 2.1, 2.1);
        check(result.get(1).lower(), 1.9, 1.9);
        check(result.get(1).upper(), 2.1, 2.1);
        check(result.get(2).lower(), 1.9, 1.9);
        check(result.get(2).upper(), 2.1, 2.1);
        assertTrue(3 <= result.size());

        result = toList(idx.nearestNeighbour(1, 1, 1));
        assertFalse(result.isEmpty());
        check(result.get(0).lower(), 0.9, 0.9);
        check(result.get(0).upper(), 1.1, 1.1);
        check(result.get(0).value(), 1, 1);

        result = toList(idx.nearestNeighbour(1, 1, 3));
        assertFalse(result.isEmpty());
        check(result.get(0).lower(), 0.9, 2.9);
        check(result.get(0).upper(), 1.1, 3.1);
        check(result.get(0).value(), 1, 3);

        result = toList(idx.nearestNeighbour(1, 3, 1));
        assertFalse(result.isEmpty());
        check(result.get(0).lower(), 2.9, 0.9);
        check(result.get(0).upper(), 3.1, 1.1);
        check(result.get(0).value(), 3, 1);
    }

    @Test
    public void testKnnLarge_distEdge() {
        PhDistanceSF distSF = new PhDistanceSFEdgeDist(new PreProcessorRangeF.IEEE(3), 3);
        testKnnLarge(distSF, (p, entry) -> distEdge(p, entry.lo, entry.up));
    }

    @Test
    public void testKnnLarge_distCenter() {
        PhDistanceSF distSF = new PhDistanceSFCenterDist(new PreProcessorRangeF.IEEE(3), 3);
        testKnnLarge(distSF, (p, entry) -> distCenter(p, entry.lo, entry.up));
    }

    private void testKnnLarge(PhDistanceSF distSF, BiFunction<double[], EntryDist<Integer>, Double> controlDist) {
        final int DIM = 3;
        final int LOOP = 10;
        final int N = 1000;
        final int N_DUPL = 3;
        final int NQ = 100;
        final int MAXV = 1000;
        final int MIN_RESULT = 10;
        final Random rnd = new Random(0);
        final ArrayList<EntryDist<Integer>> list = new ArrayList<>();
        for (int d = 0; d < LOOP; d++) {
            list.clear();
            int id = 0;
            PhTreeMultiMapSF2<Integer> ind = newTree(DIM);
            for (int i = 0; i < N; i++) {
                double[] vLo = new double[DIM];
                double[] vUp = new double[DIM];
                for (int j = 0; j < DIM; j++) {
                    vLo[j] = rnd.nextDouble() * MAXV;
                    vUp[j] = vLo[j] + 0.1 * rnd.nextDouble() * MAXV;
                }
                for (int dupl = 0; dupl <= i % N_DUPL; dupl++) {
                    ind.put(vLo, vUp, id);
                    list.add(new EntryDist<>(vLo, vUp, id, 0));
                    id++;
                }
            }
            assertEquals(id, ind.size());

            PhKnnQuerySF<Integer> q = ind.nearestNeighbour(MIN_RESULT, new double[DIM]);
            for (int i = 0; i < NQ; i++) {
                double[] v = new double[DIM];
                for (int j = 0; j < DIM; j++) {
                    v[j] = rnd.nextDouble() * MAXV;
                }
                list.forEach(entry -> entry.dist = controlDist.apply(v, entry));
                list.sort(Comparator.comparingDouble(o -> o.dist));
                List<PhEntryDistSF<Integer>> nnList = toList(q.reset(MIN_RESULT, distSF, v));
                assertFalse("i=" + i + " d=" + d, nnList.isEmpty());
                for (int x = 0; x < MIN_RESULT; ++x) {
                    assertEquals(list.get(x).dist, nnList.get(x).dist(), 0.0000001);
                    if (list.get(x).dist > 0) {
                        // Ignore for dist=0 (==overlap with box), it is likely that we have multiple matching boxes
                        assertArrayEquals(list.get(x).lo, nnList.get(x).lower(), 0.0);
                        assertArrayEquals(list.get(x).up, nnList.get(x).upper(), 0.0);
                    }
                }
            }
        }
    }

    @Test
    public void testQueryFullExtent() {
        final int DIM = 5;
        final int N = 10000;
        Random rnd = new Random(0);

        for (int d = 0; d < DIM; d++) {
            PhTreeMultiMapSF2<double[]> ind = newTree(DIM);
            for (int i = 0; i < N; i++) {
                double[] vLo = new double[DIM];
                double[] vUp = new double[DIM];
                for (int j = 0; j < DIM; j++) {
                    vLo[j] = rnd.nextDouble();
                    vUp[j] = vLo[j] + 0.1 * rnd.nextDouble();
                }
                ind.put(vLo, vUp, vLo);
                ind.put(vLo, vUp, vLo);
            }

            //check full result
            int n = 0;
            PhExtentSF<double[]> it = ind.queryExtent();
            for (int i = 0; i < N * 2; i++) {
                it.next();
                n++;
            }
            assertFalse(it.hasNext());
            assertEquals(N * 2, n);

            it.reset();
            assertTrue(it.hasNext());
        }
    }

    @Test
    public void testQueryIntersect() {
        testQuery(true);
    }

    @Test
    public void testQueryInclude() {
        testQuery(false);
    }

    private void testQuery(boolean intersect) {
        final int MAX_DIM = 10;
        final int N = 10000;
        Random rnd = new Random(0);

        for (int DIM = 3; DIM <= MAX_DIM; DIM++) {
            PhTreeMultiMapSF2<double[]> ind = newTree(DIM);
            for (int i = 0; i < N; i++) {
                double[] vLo = new double[DIM];
                double[] vUp = new double[DIM];
                for (int j = 0; j < DIM; j++) {
                    vLo[j] = rnd.nextDouble() * 2 - 1;
                    vUp[j] = vLo[j] + 0.1 * rnd.nextDouble();
                }
                assertTrue(ind.put(vLo, vUp, vLo));
                assertTrue(ind.put(vLo, vUp, vLo));
            }

            double[] min = new double[DIM];
            double[] max = new double[DIM];
            for (int i = 0; i < DIM; i++) {
                min[i] = -0.5;
                max[i] = 0.5;
            }

            // query
            PhQuerySF<double[]> it = intersect ? ind.queryIntersect(min, max) : ind.queryInclude(min, max);
            int n = 0;
            while (it.hasNext()) {
                n++;
                it.next();
            }
            assertTrue(n > 0);
            assertTrue(n < N);
            assertEquals(0, n % 2);

            // reset
            it.reset(min, max);
            n = 0;
            while (it.hasNext()) {
                n++;
                it.next();
            }
            assertTrue(n > 0);
            assertTrue(n < N);
            assertEquals(0, n % 2);
        }
    }

    @Test
    public void testQueryIntersectWithDistanceFunction() {
        testQueryWithDistanceFunction(true);
    }

    @Test
    public void testQueryIncludeWithDistanceFunction() {
        testQueryWithDistanceFunction(false);
    }

    private void testQueryWithDistanceFunction(boolean intersect) {
        final int DIM = 3;
        final int LOOP = 10;
        final int N = 1000;
        final int NQ = 100;
        final int MAXV = 1000;
        final Random rnd = new Random(0);
        for (int d = 0; d < LOOP; d++) {
            PhTreeMultiMapSF2<Integer> ind = newTree(DIM);
            PhQuerySF<Integer> q;
            if (intersect) {
                q = ind.queryIntersect(new double[DIM], new double[DIM]);
            } else {
                q = ind.queryInclude(new double[DIM], new double[DIM]);
            }
            for (int i = 0; i < N; i++) {
                double[] vLo = new double[DIM];
                double[] vUp = new double[DIM];
                for (int j = 0; j < DIM; j++) {
                    vLo[j] = rnd.nextDouble() * MAXV;
                    vUp[j] = vLo[j] + 0.01 * rnd.nextDouble() * MAXV;
                }
                ind.put(vLo, vUp, 2 * i);
                ind.put(vLo, vUp, 2 * i + 1);
            }
            for (int i = 0; i < NQ; i++) {
                double[] min = new double[DIM];
                double[] max = new double[DIM];
                for (int j = 0; j < DIM; j++) {
                    double v = rnd.nextDouble() * MAXV;
                    min[j] = v - MAXV * 0.25;
                    max[j] = v + MAXV * 0.25;
                }
                List<PhEntrySF<Integer>> expList = query(ind, min, max, intersect);
                List<PhEntrySF<Integer>> nnList = toList(q.reset(min, max));
                assertFalse("i=" + i + " d=" + d, nnList.isEmpty());
                expList.sort(new EntrySFComparator<>());
                nnList.sort(new EntrySFComparator<>());
                for (int j = 0; j < expList.size(); j++) {
                    assertEquals(expList.get(j), nnList.get(j));
                }
                assertEquals(expList.size(), nnList.size());
            }
        }
    }

    private static class EntrySFComparator<T> implements Comparator<PhEntrySF<T>> {
        @Override
        public int compare(PhEntrySF<T> o1, PhEntrySF<T> o2) {
            for (int i = 0; i < o1.lower().length; i++) {
                int c = Double.compare(o1.lower()[i], o2.lower()[i]);
                if (c != 0) {
                    return c;
                }
            }
            for (int i = 0; i < o1.upper().length; i++) {
                int c = Double.compare(o1.upper()[i], o2.upper()[i]);
                if (c != 0) {
                    return c;
                }
            }
            return 0;
        }
    }

    private <T> ArrayList<PhEntrySF<T>> query(PhTreeMultiMapSF2<T> tree, double[] min, double[] max, boolean intersect) {
        ArrayList<PhEntrySF<T>> points = new ArrayList<>();
        PhIteratorSF<T> i = tree.queryExtent();
        while (i.hasNext()) {
            PhEntrySF<T> e = i.nextEntry();
            double[] lo = e.lower();
            double[] up = e.upper();
            boolean match = true;
            for (int j = 0; j < lo.length; j++) {
                if (intersect) {
                    if (lo[j] > max[j] || up[j] < min[j]) {
                        match = false;
                        break;
                    }
                } else {
                    if (lo[j] < min[j] || up[j] > max[j]) {
                        match = false;
                        break;
                    }
                }
            }
            if (match) {
                points.add(new PhEntrySF<>(lo.clone(), up.clone(), e.value()));
            }
        }
        return points;
    }

    private double distCenter(double[] p, double[] lo, double[] hi) {
        double d = 0;
        for (int i = 0; i < p.length; i++) {
            double dx = (hi[i] + lo[i]) / 2;
            double dl = p[i] - dx;
            d += dl * dl;
        }
        return Math.sqrt(d);
    }

    private double distEdge(double[] p, double[] lo, double[] hi) {
        double d = 0;
        for (int i = 0; i < p.length; i++) {
            double dOnAxis = 0;
            if (p[i] < lo[i]) {
                dOnAxis = lo[i] - p[i];
            } else if (p[i] > hi[i]) {
                dOnAxis = p[i] - hi[i];
            }
            d += dOnAxis * dOnAxis;
        }
        return Math.sqrt(d);
    }

    private void check(double[] t, double... ints) {
        for (int i = 0; i < ints.length; i++) {
            assertEquals("i=" + i + " | " + toBinary(ints) + " / " + toBinary(t), ints[i], t[i], 0.0);
        }
    }

    private <T> List<PhEntrySF<T>> toList(PhQuerySF<T> q) {
        ArrayList<PhEntrySF<T>> ret = new ArrayList<>();
        while (q.hasNext()) {
            PhEntrySF<T> e = q.nextEntry();
            ret.add(new PhEntrySF<>(e.lower(), e.upper(), e.value()));
        }
        return ret;
    }

    private <T> List<PhEntryDistSF<T>> toList(PhKnnQuerySF<T> q) {
        ArrayList<PhEntryDistSF<T>> ret = new ArrayList<>();
        while (q.hasNext()) {
            if (ret.size() % 2 == 0) {
                ret.add(q.nextEntry());
            } else {
                PhEntryDistSF<T> e = q.nextEntryReuse();
                ret.add(new PhEntryDistSF<>(e.lower().clone(), e.upper().clone(), e.value(), e.dist()));
            }
        }
        return ret;
    }

    private String toBinary(double[] d) {
        long[] l = new long[d.length];
        for (int i = 0; i < l.length; i++) {
            l[i] = BitTools.toSortableLong(d[i]);
        }
        return Bits.toBinary(l);
    }

    private static class EntryDist<T> {
        double[] lo;
        double[] up;
        T value;
        double dist;

        public EntryDist(double[] lo, double[] up, T v, double dist) {
            this.lo = lo;
            this.up = up;
            this.value = v;
            this.dist = dist;
        }
    }

    @Test
    public void testGetReturnsImmutableList() {
        PhTreeMultiMapSF2<Integer> ind = newTree(2);
        double[] lo = {1, 2};
        double[] up = {3, 4};
        assertFalse(ind.get(lo, up).iterator().hasNext());
        ind.put(lo, up, 1);
        checkImmutable(ind.get(lo, up), 1);
        ind.put(lo, up, 2);
        checkImmutable(ind.get(lo, up), 1, 2);
        assertEquals(2, ind.size());
    }

    private void checkImmutable(Iterable<Integer> values, Integer... expected) {
        assertEquals(Arrays.asList(expected), values);
        Iterator<Integer> it = values.iterator();
        it.next();
        assertThrows(UnsupportedOperationException.class, it::remove);
        assertEquals(Arrays.asList(expected), values);
    }

    @Test
    public void testGetAllPairs() {
        // The internal tree has 2 * dim dimensions, this covers PH-Tree v13, v16 and v16hd.
        for (int dim : new int[]{1, 2, 3, 5, 31}) {
            testGetAllPairs(newTree(dim));
            testGetAllPairs(PhTreeMultiMapSF2.create(dim, new PreProcessorRangeF.Multiply(dim, 1000)));
        }
    }

    private void testGetAllPairs(PhTreeMultiMapSF2<Integer> tree) {
        int dim = tree.getDim();
        Random r = new Random(dim);
        List<double[]> lower = new ArrayList<>();
        List<double[]> upper = new ArrayList<>();
        Set<String> all = new HashSet<>();
        Set<String> active = new HashSet<>();
        Set<String> overlapping = new HashSet<>();
        checkAllPairs(tree, all, all);

        for (int i = 0; i < 1000; i++) {
            if (i % 5 == 4) {
                // identical box
                int other = r.nextInt(i);
                lower.add(lower.get(other));
                upper.add(upper.get(other));
            } else {
                // Integer coordinates, so many boxes only touch each other.
                // Mostly positive, so that some nodes below the root are larger than a group in BoxPairGroupFinder.
                double[] lo = r.ints(dim, -10, 90).asDoubleStream().toArray();
                lower.add(lo);
                upper.add(Arrays.stream(lo).map(x -> x + r.nextInt(dim < 5 ? 10 : 100)).toArray());
            }
            tree.put(lower.get(i), upper.get(i), i);
            for (int j = 0; j < i; j++) {
                if (intersects(lower.get(i), upper.get(i), lower.get(j), upper.get(j))) {
                    all.add(j + "/" + i);
                    if (i % 10 == 0 || j % 10 == 0) {
                        active.add(j + "/" + i);
                    }
                    if (overlaps(lower.get(i), upper.get(i), lower.get(j), upper.get(j))) {
                        overlapping.add(j + "/" + i);
                    }
                }
            }
        }
        assertFalse(active.isEmpty());
        assertTrue(overlapping.size() < all.size());

        checkAllPairs(tree, all, overlapping);
        assertEquals(all, collectPairs(callback -> tree.getAllPairs(x -> true, callback)));
        assertEquals(active, collectPairs(callback -> tree.getAllPairs(x -> x % 10 == 0, callback)));
        assertEquals(Collections.emptySet(), collectPairs(callback -> tree.getAllPairs(x -> false, callback)));
    }

    private void checkAllPairs(PhTreeMultiMapSF2<Integer> tree, Set<String> all, Set<String> overlapping) {
        for (boolean includeTouching : new boolean[]{true, false}) {
            Set<String> expected = includeTouching ? all : overlapping;
            assertEquals(expected, collectPairs(callback -> tree.getAllPairsCombined(includeTouching, callback)));
            assertEquals(expected, collectPairs(callback -> tree.getAllPairsTraversal(includeTouching, callback)));
            assertEquals(expected, collectPairs(callback -> tree.getAllPairsIterator(includeTouching, callback)));
        }
    }

    private Set<String> collectPairs(Consumer<BiConsumer<Integer, Integer>> getAllPairs) {
        Set<String> pairs = new HashSet<>();
        getAllPairs.accept((a, b) ->
                assertTrue("Duplicate: " + a + "/" + b, pairs.add(Math.min(a, b) + "/" + Math.max(a, b))));
        return pairs;
    }

    /** Same as intersects(), but touching is not sufficient. */
    private static boolean overlaps(double[] lower1, double[] upper1, double[] lower2, double[] upper2) {
        for (int d = 0; d < lower1.length; d++) {
            if (lower1[d] >= upper2[d] || lower2[d] >= upper1[d]) {
                return false;
            }
        }
        return true;
    }

    private static boolean intersects(double[] lower1, double[] upper1, double[] lower2, double[] upper2) {
        for (int d = 0; d < lower1.length; d++) {
            if (lower1[d] > upper2[d] || lower2[d] > upper1[d]) {
                return false;
            }
        }
        return true;
    }

    @Test
    public void testEmptyTreeStats() {
        testEmptyTreeStats(2);
        testEmptyTreeStats(60);
        testEmptyTreeStats(600);
    }

    private void testEmptyTreeStats(int dim) {
        PhTreeMultiMapSF2<Integer> ind = newTree(dim);
        PhTreeStats stats = ind.getStats();
        assertEquals(0, stats.nNodes);
    }
}
