/*
 * Copyright 2011-2016 ETH Zurich. All Rights Reserved.
 *
 * This software is the proprietary information of ETH Zurich.
 * Use is subject to license terms.
 */
package ch.ethz.globis.phtree.test;

import ch.ethz.globis.phtree.PhDistanceF;
import ch.ethz.globis.phtree.PhEntryDistF;
import ch.ethz.globis.phtree.PhEntryF;
import ch.ethz.globis.phtree.PhFilter;
import ch.ethz.globis.phtree.PhTreeMultiMapF2;
import ch.ethz.globis.phtree.PhTreeMultiMapF2.*;
import ch.ethz.globis.phtree.pre.PreProcessorPointF;
import ch.ethz.globis.phtree.util.BitTools;
import ch.ethz.globis.phtree.util.Bits;
import ch.ethz.globis.phtree.util.PhTreeStats;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

public class TestMultiMapF2 {

    private <T> PhTreeMultiMapF2<T> newTree(int DIM) {
        return PhTreeMultiMapF2.create(DIM);
    }

    @Test
    public void testCRUD() {
        Random R = new Random(0);
        int DIM = 2;
        int DX = 3;
        int N = 1000;
        PhTreeMultiMapF2<Integer> idx = newTree(DIM);
        HashMap<Integer, double[]> map = new HashMap<>();

        int id = 1;
        for (int i = 0; i < N; i++) {
            double[] v = new double[DIM];
            for (int j = 0; j < DIM; j++) {
                v[j] = R.nextDouble();
            }
            for (int x = 0; x < DX; x++) {
                map.put(id, v);
                assertTrue(Bits.toBinary(v), idx.put(v, id));
                assertTrue(idx.contains(v, id));
                ArrayList<Integer> list = new ArrayList<>();
                idx.get(v).forEach(list::add);
                for (int x2 = 0; x2 <= x; x2++) {
                    assertTrue(list.contains(id - x2));
                }
                id++;
            }
        }

        assertEquals(N * DX, map.size());
        assertEquals(N * DX, idx.size());

        // replace values
        for (Map.Entry<Integer, double[]> e : map.entrySet()) {
            assertTrue(idx.replace(e.getValue(), e.getKey(), -e.getKey()));
        }

        assertEquals(N * DX, idx.size());

        // update keys
        for (Map.Entry<Integer, double[]> e : map.entrySet()) {
            double[] v2 = new double[DIM];
            for (int j = 0; j < DIM; j++) {
                // preserve duplicates
                v2[j] = e.getValue()[j] + 0.1;
            }
            assertTrue(idx.update(e.getValue(), -e.getKey(), v2));
            assertFalse(idx.update(e.getValue(), -e.getKey(), v2));
            map.put(e.getKey(), v2);
        }

        assertEquals(N * DX, idx.size());

        // remove
        for (Map.Entry<Integer, double[]> e : map.entrySet()) {
            if (idx.size() < N * DX / 2) {
                // The key may have already been removed
                if (idx.get(e.getValue()).iterator().hasNext()) {
                    assertEquals(-e.getKey(), (int) idx.remove(e.getValue()).iterator().next());
                }
                assertFalse(idx.remove(e.getValue()).iterator().hasNext());
                assertFalse(idx.remove(e.getValue(), -e.getKey()));
            } else {
                assertTrue(idx.remove(e.getValue(), -e.getKey()));
                assertFalse(idx.remove(e.getValue(), -e.getKey()));
            }
        }

        assertEquals(0, idx.size());
    }

    /**
     * Test CRUD operations with new JDK 8 functions: putIfAbsent(), computeIfAbsent(), compute(), computeIfPresent().
     */
    @Test
    public void testCRUD_JDK8() {
        Random R = new Random(0);
        int DIM = 2;
        int DX = 3;
        int N = 1000;
        PhTreeMultiMapF2<Integer> idx = newTree(DIM);
        HashMap<Integer, double[]> map = new HashMap<>();

        int id = 1;
        for (int i = 0; i < N; i++) {
            double[] v = new double[DIM];
            for (int j = 0; j < DIM; j++) {
                v[j] = R.nextDouble();
            }
            for (int x = 0; x < DX; x++) {
                map.put(id, v);
                switch (R.nextInt(3)) {
                    case 0:
                        assertNull(idx.putIfAbsent(v, id));
                        assertEquals(id, (int) idx.putIfAbsent(v, id));
                        break;
                    case 1: {
                        final int id2 = id;
                        assertEquals(id2, (int) idx.computeIfAbsent(v, id2, v2 -> id2));
                        assertNull(idx.computeIfAbsent(v, id2, v2 -> id2));
                        break;
                    }
                    case 2:
                        final int id2 = id;
                        assertEquals(id2, (int) idx.compute(v, id, (v2, idNull2) -> id2));
                        // idempotent operation:
                        assertEquals(id2, (int) idx.compute(v, id, (v2, idNull2) -> id2));
                        break;
                    default:
                        throw new IllegalStateException();
                }
                assertTrue(idx.contains(v, id));
                assertTrue(idx.get(v).iterator().hasNext());
                id++;
            }
        }

        assertEquals(N * DX, map.size());
        assertEquals(N * DX, idx.size());

        for (Map.Entry<Integer, double[]> e : map.entrySet()) {
            assertTrue(idx.contains(e.getValue(), e.getKey()));
        }

        // replace values
        for (Map.Entry<Integer, double[]> e : map.entrySet()) {
            if (R.nextBoolean()) {
                assertEquals(-e.getKey(), (int) idx.compute(e.getValue(), e.getKey(), (v2, id2) -> -id2));
            } else {
                assertEquals(-e.getKey(), (int) idx.computeIfPresent(e.getValue(), e.getKey(), (v2, id2) -> -id2));
            }
        }

        assertEquals(N * DX, idx.size());

        // remove
        for (Map.Entry<Integer, double[]> e : map.entrySet()) {
            if (idx.size() <= N * DX / 2) {
                assertNull(idx.compute(e.getValue(), -e.getKey(), (v2, id2) -> null));
                assertNull(idx.compute(e.getValue(), -e.getKey(), (v2, id2) -> null));
            } else {
                assertNull(idx.computeIfPresent(e.getValue(), -e.getKey(), (v2, id2) -> null));
                assertNull(idx.computeIfPresent(e.getValue(), -e.getKey(), (v2, id2) -> null));
            }
            assertFalse(idx.contains(e.getValue(), e.getKey()));
        }

        assertEquals(0, idx.size());
    }


    /**
     * With more than 60 dimensions the multimap uses a PhTree16HD, which needs compute().
     */
    @Test
    public void testCRUD_HighDim() {
        final int DIM = 70;
        PhTreeMultiMapF2<Integer> idx = newTree(DIM);
        Random R = new Random(0);
        List<double[]> keys = new ArrayList<>();
        int id = 0;
        for (int i = 0; i < 200; i++) {
            double[] v = new double[DIM];
            for (int j = 0; j < DIM; j++) {
                v[j] = R.nextInt(4);
            }
            keys.add(v);
            for (int x = 0; x < 3; x++) {
                assertTrue(idx.put(v, id++));
            }
        }
        assertEquals(keys.size() * 3, idx.size());
        id = 0;
        for (double[] v : keys) {
            for (int x = 0; x < 3; x++) {
                assertTrue(idx.contains(v, id));
                assertTrue(idx.remove(v, id++));
            }
        }
        assertEquals(0, idx.size());
    }

    /**
     * Queries and update() on a multimap that uses a PhTree16HD.
     */
    @Test
    public void testQueriesAndUpdate_HighDim() {
        final int DIM = 70;
        final int N = 600;
        PhTreeMultiMapF2<Integer> idx = newTree(DIM);
        Random R = new Random(0);
        double[][] keys = new double[N / 3][DIM];
        for (double[] v : keys) {
            for (int j = 0; j < DIM; j++) {
                v[j] = R.nextInt(4);
            }
        }
        for (int id = 0; id < N; id++) {
            idx.put(keys[id / 3], id);
        }

        double[] min = new double[DIM];
        double[] max = new double[DIM];
        Arrays.fill(max, 3);
        max[0] = 1;
        Set<Integer> expected = new HashSet<>();
        double[] distances = new double[N];
        for (int id = 0; id < N; id++) {
            if (keys[id / 3][0] <= 1) {
                expected.add(id);
            }
            distances[id] = dist(keys[0], keys[id / 3]);
        }
        Set<Integer> found = new HashSet<>();
        idx.query(min, max).forEachRemaining(found::add);
        assertEquals(expected, found);

        Arrays.sort(distances);
        PhKnnQueryF<Integer> knn = idx.nearestNeighbour(10, keys[0]);
        for (int i = 0; i < 10; i++) {
            assertEquals(distances[i], knn.nextEntryReuse().dist(), 0.0001);
        }

        for (int id = 0; id < N; id++) {
            double[] newKey = keys[(id * 7) % keys.length];
            assertTrue(idx.update(keys[id / 3], id, newKey));
            assertTrue(idx.contains(newKey, id));
            assertEquals(N, idx.size());
        }
    }

    /**
     * Compares all methods that change the multimap with a simple reference multimap. There are only
     * few keys and values, so that keys often have no value, a single value, or several values.
     */
    @Test
    public void testAgainstReference() {
        for (int dim : new int[]{2, 10, 70}) {
            PhTreeMultiMapF2<Integer> idx = newTree(dim);
            Random r = new Random(dim);
            final int nKeys = 20;
            double[][] keys = new double[nKeys][dim];
            for (int i = 0; i < nKeys; i++) {
                keys[i][0] = i;
                keys[i][dim - 1] = i % 3;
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
                        assertTrue(msg, idx.put(keys[id], v));
                        values.add(v);
                        break;
                    case 1:
                        assertEquals(msg, exists, idx.remove(keys[id], v));
                        values.remove(v);
                        break;
                    case 2:
                        List<Integer> removed = new ArrayList<>();
                        idx.remove(keys[id]).forEach(removed::add);
                        assertEquals(msg, sorted(values), sorted(removed));
                        values.clear();
                        break;
                    case 3:
                        assertEquals(msg, exists ? v : null, idx.putIfAbsent(keys[id], v));
                        if (!exists) {
                            values.add(v);
                        }
                        break;
                    case 4:
                        assertEquals(msg, exists, idx.replace(keys[id], v, v2));
                        if (exists) {
                            values.set(values.indexOf(v), v2);
                        }
                        break;
                    case 5:
                        assertEquals(msg, exists ? null : v2, idx.computeIfAbsent(keys[id], v, k -> v2));
                        if (!exists) {
                            values.add(v2);
                        }
                        break;
                    case 6:
                        assertNull(msg, idx.computeIfPresent(keys[id], v, (k, old) -> {
                            assertEquals(v, old);
                            return null;
                        }));
                        values.remove(v);
                        break;
                    case 7:
                        Integer newValue = r.nextInt(3) == 0 ? null : v2;
                        assertEquals(msg, newValue, idx.compute(keys[id], v, (k, old) -> {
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
                        assertEquals(msg, exists, idx.update(keys[id], v, keys[id2]));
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
                    idx.get(keys[j]).forEach(found::add);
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
        PhTreeMultiMapF2<Integer> idx = newTree(2);
        double[] key = {1, 2};
        assertThrows(NullPointerException.class, () -> idx.put(key, null));
        assertEquals(0, idx.size());
        idx.put(key, 1);
        assertThrows(NullPointerException.class, () -> idx.put(key, null));
        assertEquals(1, idx.size());
    }

    /** Keys with a wrong number of dimensions must be rejected before anything is changed. */
    @Test
    public void testWrongNumberOfDimensions() {
        for (int dim : new int[]{3, 10}) {
            PhTreeMultiMapF2<Integer> idx = newTree(dim);
            double[] key = new double[dim];
            idx.put(key, 1);
            for (double[] wrong : new double[][]{new double[dim - 1], new double[dim + 1]}) {
                Class<IllegalArgumentException> e = IllegalArgumentException.class;
                assertThrows(e, () -> idx.put(wrong, 2));
                assertThrows(e, () -> idx.putIfAbsent(wrong, 2));
                assertThrows(e, () -> idx.update(wrong, 1, key));
                assertThrows(e, () -> idx.update(key, 1, wrong));
                assertTrue(idx.contains(key, 1));
                assertEquals(1, idx.size());
            }
        }
    }

    @Test
    public void testRangeQuery() {
        PhTreeMultiMapF2<double[]> idx = newTree(2);
        idx.put(new double[]{2, 2}, new double[]{2, 2});
        idx.put(new double[]{2, 2}, new double[]{2, 2});
        idx.put(new double[]{2, 2}, new double[]{2, 2});
        idx.put(new double[]{1, 1}, new double[]{1, 1});
        idx.put(new double[]{1, 3}, new double[]{1, 3});
        idx.put(new double[]{3, 1}, new double[]{3, 1});

        List<double[]> result = toList(idx.rangeQuery(0, 3, 3));
        assertTrue(result.isEmpty());

        result = toList(idx.rangeQuery(1, 2, 2));
        assertEquals(3, result.size());
        check(result.get(0), 2, 2);
        check(result.get(1), 2, 2);
        check(result.get(2), 2, 2);

        result = toList(idx.rangeQuery(1, 1, 1));
        assertEquals(1, result.size());
        check(result.get(0), 1, 1);

        result = toList(idx.rangeQuery(1, 1, 3));
        assertEquals(1, result.size());
        check(result.get(0), 1, 3);

        result = toList(idx.rangeQuery(1, 3, 1));
        assertEquals(1, result.size());
        check(result.get(0), 3, 1);
    }

    @Test
    public void testKNN() {
        PhTreeMultiMapF2<double[]> idx = newTree(2);
        idx.put(new double[]{2, 2}, new double[]{2, 2});
        idx.put(new double[]{2, 2}, new double[]{2, 2});
        idx.put(new double[]{2, 2}, new double[]{2, 2});
        idx.put(new double[]{1, 1}, new double[]{1, 1});
        idx.put(new double[]{1, 3}, new double[]{1, 3});
        idx.put(new double[]{3, 1}, new double[]{3, 1});

        List<PhEntryDistF<double[]>> result = toList(idx.nearestNeighbour(0, 3, 3));
        assertTrue(result.isEmpty());

        result = toList(idx.nearestNeighbour(3, 2, 2));
        check(result.get(0).getKey(), 2, 2);
        check(result.get(1).getKey(), 2, 2);
        check(result.get(2).getKey(), 2, 2);
        assertTrue(3 <= result.size());

        result = toList(idx.nearestNeighbour(1, 1, 1));
        assertFalse(result.isEmpty());
        check(result.get(0).getKey(), 1, 1);

        result = toList(idx.nearestNeighbour(1, 1, 3));
        assertFalse(result.isEmpty());
        check(result.get(0).getKey(), 1, 3);

        result = toList(idx.nearestNeighbour(1, 3, 1));
        assertFalse(result.isEmpty());
        check(result.get(0).getKey(), 3, 1);
    }

    @Test
    public void testKnnLarge() {
        final int DIM = 3;
        final int LOOP = 10;
        final int N = 1000;
        final int N_DUPL = 3;
        final int NQ = 100;
        final int MAXV = 1000;
        final int MIN_RESULT = 10;
        final Random R = new Random(0);
        final ArrayList<EntryDist<Integer>> list = new ArrayList<>();
        for (int d = 0; d < LOOP; d++) {
            list.clear();
            int id = 0;
            PhTreeMultiMapF2<Integer> ind = newTree(DIM);
            for (int i = 0; i < N; i++) {
                double[] v = new double[DIM];
                for (int j = 0; j < DIM; j++) {
                    v[j] = R.nextDouble() * MAXV;
                }
                for (int dupl = 0; dupl <= i % N_DUPL; dupl++) {
                    ind.put(v, id);
                    list.add(new EntryDist<>(v, id, 0));
                    id++;
                }
            }
            assertEquals(id, ind.size());

            PhKnnQueryF<Integer> q = ind.nearestNeighbour(MIN_RESULT, new double[DIM]);
            for (int i = 0; i < NQ; i++) {
                double[] v = new double[DIM];
                for (int j = 0; j < DIM; j++) {
                    v[j] = R.nextDouble() * MAXV;
                }
                list.forEach(xx -> xx.dist = dist(v, xx.key));
                list.sort(Comparator.comparingDouble(o -> o.dist));
                List<PhEntryDistF<Integer>> nnList = toList(q.reset(MIN_RESULT, PhDistanceF.THIS, v));
                assertFalse("i=" + i + " d=" + d, nnList.isEmpty());
                for (int x = 0; x < MIN_RESULT; ++x) {
                    assertEquals(list.get(x).dist, nnList.get(x).dist(), 0.0);
                    assertArrayEquals(list.get(x).key, nnList.get(x).getKey(), 0.0);
                }
            }
        }
    }

    @Test
    public void testQueryFullExtent() {
        final int DIM = 5;
        final int N = 10000;
        Random R = new Random(0);

        for (int d = 0; d < DIM; d++) {
            PhTreeMultiMapF2<double[]> ind = newTree(DIM);
            for (int i = 0; i < N; i++) {
                double[] v = new double[DIM];
                for (int j = 0; j < DIM; j++) {
                    v[j] = R.nextDouble();
                }
                ind.put(v, v);
                ind.put(v, v);
            }

            //check full result
            int n = 0;
            PhExtentF<double[]> it = ind.queryExtent();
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
    public void testQuery() {
        final int MAX_DIM = 10;
        final int N = 1000;
        Random R = new Random(0);

        for (int DIM = 3; DIM <= MAX_DIM; DIM++) {
            PhTreeMultiMapF2<double[]> ind = newTree(DIM);
            for (int i = 0; i < N; i++) {
                double[] v = new double[DIM];
                for (int j = 0; j < DIM; j++) {
                    v[j] = R.nextDouble();
                }
                assertTrue(Bits.toBinary(v), ind.put(v, v));
                assertTrue(Bits.toBinary(v), ind.put(v, v));
            }

            double[] min = new double[DIM];
            double[] max = new double[DIM];
            for (int i = 0; i < DIM; i++) {
                min[i] = -0.5;
                max[i] = 0.5;
            }

            // query
            PhQueryF<double[]> it = ind.query(min, max);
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
    public void testRangeQueryWithDistanceFunction() {
        final int DIM = 3;
        final int LOOP = 10;
        final int N = 1000;
        final int NQ = 100;
        final int MAXV = 1000;
        final int range = MAXV / 2;
        final Random R = new Random(0);
        for (int d = 0; d < LOOP; d++) {
            PhTreeMultiMapF2<Integer> ind = newTree(DIM);
            PhRangeQueryF<Integer> q = ind.rangeQuery(1, PhDistanceF.THIS, new double[DIM]);
            for (int i = 0; i < N; i++) {
                double[] v = new double[DIM];
                for (int j = 0; j < DIM; j++) {
                    v[j] = R.nextDouble() * MAXV;
                }
                ind.put(v, 2 * i);
                ind.put(v, 2 * i + 1);
            }
            for (int i = 0; i < NQ; i++) {
                double[] v = new double[DIM];
                for (int j = 0; j < DIM; j++) {
                    v[j] = R.nextDouble() * MAXV;
                }
                double[] exp = rangeQuery(ind, range, v).get(0);
                List<double[]> nnList = toList(q.reset(range, v));
                assertFalse("i=" + i + " d=" + d, nnList.isEmpty());
                double[] nn = nnList.get(0);
                check(v, exp, nn);
            }
        }
    }

    private ArrayList<double[]> rangeQuery(PhTreeMultiMapF2<?> tree, double range, double[] q) {
        ArrayList<double[]> points = new ArrayList<>();
        PhIteratorF<?> i = tree.queryExtent();
        while (i.hasNext()) {
            double[] cand = i.nextEntry().getKey();
            double dNew = dist(q, cand);
            if (dNew < range) {
                points.add(cand);
            }
        }
        return points;
    }

    private void check(double[] v, double[] c1, double[] c2) {
        for (int i = 0; i < c1.length; i++) {
            if (c1[i] != c2[i]) {
                double d1 = dist(v, c1);
                double d2 = dist(v, c2);
                double maxEps = Math.abs(d2 - d1) / d1;
                if (maxEps >= 1) {
                    System.out.println("WARNING: different values found: " + d1 + "/" + d2);
                    System.out.println("c1=" + Arrays.toString(c1));
                    System.out.println("c2=" + Arrays.toString(c2));
                    fail();
                }
                break;
            }
        }
    }

    private double dist(double[] v1, double[] v2) {
        double d = 0;
        for (int i = 0; i < v1.length; i++) {
            double dl = v1[i] - v2[i];
            d += dl * dl;
        }
        return Math.sqrt(d);
    }

    private void check(double[] t, double... ints) {
        for (int i = 0; i < ints.length; i++) {
            assertEquals("i=" + i + " | " + toBinary(ints) + " / " + toBinary(t), ints[i], t[i], 0.0);
        }
    }

    private List<double[]> toList(PhRangeQueryF<?> q) {
        ArrayList<double[]> ret = new ArrayList<>();
        while (q.hasNext()) {
            ret.add(q.nextEntry().getKey());
        }
        return ret;
    }

    private <T> List<PhEntryDistF<T>> toList(PhKnnQueryF<T> q) {
        ArrayList<PhEntryDistF<T>> ret = new ArrayList<>();
        while (q.hasNext()) {
            if (ret.size() % 2 == 0) {
                ret.add(q.nextEntry());
            } else {
                PhEntryDistF<T> e = q.nextEntryReuse();
                ret.add(new PhEntryDistF<>(e.getKey().clone(), e.getValue(), e.dist()));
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
        double[] key;
        T value;
        double dist;

        public EntryDist(double[] key, T v, double dist) {
            this.key = key;
            this.value = v;
            this.dist = dist;
        }
    }

    @Test
    public void testGetReturnsImmutableList() {
        PhTreeMultiMapF2<Integer> ind = newTree(2);
        double[] key = {1, 2};
        assertFalse(ind.get(key).iterator().hasNext());
        ind.put(key, 1);
        checkImmutable(ind.get(key), 1);
        ind.put(key, 2);
        checkImmutable(ind.get(key), 1, 2);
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
    public void testQueryAll() {
        // These use different trees internally
        testQueryAll(2, new PreProcessorPointF.IEEE());
        testQueryAll(2, new PreProcessorPointF.Multiply(1000));
        testQueryAll(10, new PreProcessorPointF.IEEE());
        testQueryAll(62, new PreProcessorPointF.IEEE());
    }

    private void testQueryAll(int dim, PreProcessorPointF pre) {
        PhTreeMultiMapF2<Integer> ind = PhTreeMultiMapF2.create(dim, pre);
        double[] min = new double[dim];
        double[] max = new double[dim];
        Arrays.fill(max, 100);
        assertTrue(ind.queryAll(min, max).isEmpty());

        // Every key i has 1 to 3 values: 10 * i, 10 * i + 1, ...
        int nValues = 0;
        for (int i = 0; i < 100; i++) {
            double[] key = new double[dim];
            Arrays.fill(key, i);
            for (int j = 0; j <= i % 3; j++) {
                ind.put(key, 10 * i + j);
                nValues++;
            }
        }

        List<PhEntryF<Integer>> all = ind.queryAll(min, max);
        assertEquals(nValues, all.size());
        Set<Integer> values = new HashSet<>();
        for (PhEntryF<Integer> e : all) {
            assertTrue(values.add(e.getValue()));
            for (double d : e.getKey()) {
                assertEquals(e.getValue() / 10, d, 1e-9);
            }
        }

        // The limit applies to values, not to keys
        for (int limit : new int[]{0, 1, 2, 3, 10, nValues, nValues + 1}) {
            assertEquals(Math.min(limit, nValues), ind.queryAll(min, max, limit, null, e -> e).size());
        }

        // The limit applies after filtering
        long limit50 = pre.pre(50.);
        PhFilter filter = new PhFilter() {
            @Override
            public boolean isValid(long[] key) {
                return key[0] >= limit50;
            }

            @Override
            public boolean isValid(int bitsToIgnore, long[] prefix) {
                return true;
            }
        };
        List<Integer> filtered = ind.queryAll(min, max, Integer.MAX_VALUE, filter, e -> e.getValue());
        assertEquals(values.stream().filter(v -> v >= 500).count(), filtered.size());
        assertTrue(filtered.stream().allMatch(v -> v >= 500));
        filtered = ind.queryAll(min, max, 5, filter, e -> e.getValue());
        assertEquals(5, filtered.size());
        assertTrue(filtered.stream().allMatch(v -> v >= 500));
    }

    @Test
    public void testEmptyTreeStats() {
        testEmptyTreeStats(2);
        testEmptyTreeStats(60);
        testEmptyTreeStats(600);
    }

    private void testEmptyTreeStats(int dim) {
        PhTreeMultiMapF2<Integer> ind = newTree(dim);
        PhTreeStats stats = ind.getStats();
        assertEquals(0, stats.nNodes);
    }
}
