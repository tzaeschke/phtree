/*
 * Copyright 2011-2016 ETH Zurich. All Rights Reserved.
 * Copyright 2016-2026 Tilmann Zäschke. All Rights Reserved.
 *
 * This software is the proprietary information of ETH Zurich.
 * Use is subject to license terms.
 */
package ch.ethz.globis.phtree.test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.junit.Test;
import org.zoodb.index.critbit.BitTools;

import ch.ethz.globis.phtree.PhTree;
import ch.ethz.globis.phtree.test.util.TestSuper;
import ch.ethz.globis.phtree.test.util.TestUtil;
import ch.ethz.globis.phtree.v13.PhTree13;
import ch.ethz.globis.phtree.v13SynchedPool.PhTree13SP;
import ch.ethz.globis.phtree.v16.PhTree16;
import ch.ethz.globis.phtree.v16hd.PhTree16HD;

public class TestIndexUpdate extends TestSuper {

	private <T> PhTree<T> create(int dim) {
		return TestUtil.newTree(dim);
	}
	
	@Test
	public void testSmokeTest() {
		PhTree<long[]> t = create(3);
		long[] p1 = new long[]{2,3,4};
		long[] p2 = new long[]{5,6,7};
		assertNull(t.update(p1, p2));
		assertFalse(t.contains(p1));
		assertFalse(t.contains(p2));
		
		t.put(p1, p1);
		assertNotNull(t.update(p1, p2));
		assertFalse(t.contains(p1));
		assertTrue(t.contains(p2));
		
		assertNull(t.update(p1, p2));
		assertFalse(t.contains(p1));
		assertTrue(t.contains(p2));
	}
	
	@Test
	public void testSmokeTest2() {
		Random R = new Random(0);
		int N = 100000;
		int K = 3;
		double MIN = 0;
		double MAX = 1000;
		double BOX_LEN = 1;
		long[][] data = new long[N][K];
		for (int i = 0; i < N; i++) {
			for (int k = 0; k < K; k++) {
				data[i][k] = BitTools.toSortableLong(R.nextDouble()*(MAX-MIN));
			}
		}
		
		PhTree<long[]> tree = create(K);
		for (long[] r: data) {
			//System.out.println("Inserting: " + r);
			tree.put(r, r);
			assertTrue(tree.contains(r));
		}
		
		//update
		for (int repeat = 0; repeat < 10; repeat++) {
			for (int i = 0; i < 10000; i++) {
				long[] r = data[i];
				//System.out.println("Updating: " + BitsLong.toBinary(r));
				double delta = R.nextDouble() * BOX_LEN/10.;
				long[] rNew = r.clone();
				Arrays.setAll(rNew, x -> BitTools.toSortableLong(BitTools.toDouble(x)+delta));
				assertTrue(tree.contains(r));
				assertNotNull(tree.update(r, rNew));
				data[i] = rNew;
				assertFalse(tree.contains(r));
				assertTrue(tree.contains(rNew));
			}
		}
		
		for (long[] r: data) {
			tree.remove(r);
			assertFalse(tree.contains(r));
		}
	}
	
	@Test
	public void testSmokeTest2b() {
		Random R = new Random(0);
		int N = 100000;
		int K = 15;
		double MIN = 0;
		double MAX = 1.000;
		double BOX_LEN = MAX/1000.0;
		long[][] data = new long[N][K];
		for (int i = 0; i < N; i++) {
			for (int k = 0; k < K; k++) {
				data[i][k] = BitTools.toSortableLong(R.nextDouble()*(MAX-MIN));
			}
		}
		
		PhTree<long[]> tree = create(K);
		for (long[] r: data) {
			//System.out.println("Inserting: " + r);
			tree.put(r, r);
			assertTrue(tree.contains(r));
		}
		
		//update
		for (int repeat = 0; repeat < 10; repeat++) {
			for (int i = 0; i < 10000; i++) {
				long[] r = data[i];
				//System.out.println("Updating: " + BitsLong.toBinary(r));
				double delta = R.nextDouble() * BOX_LEN/10.;
				long[] rNew = r.clone();
				Arrays.setAll(rNew, x -> BitTools.toSortableLong(BitTools.toDouble(x)+delta));
				assertTrue(tree.contains(r));
				assertNotNull(tree.update(r, rNew));
				data[i] = rNew;
				assertFalse(tree.contains(r));
				assertTrue(tree.contains(rNew));
			}
		}
		
		for (long[] r: data) {
			tree.remove(r);
			assertFalse(tree.contains(r));
		}
	}
	
	@Test
	public void testBug0() {
		int MUL = 100*1000*1000;
		double maxD = 0.00001;
		//int DELTA = (int) (0.00001 * MUL); 
		Random R = new Random(0);
		int N = 20;
		int K = 2;
		double MIN = 0;
		double MAX = 1.000;
		//double BOX_LEN = MAX/1000.0;
		long[][] data = new long[N][K];
		for (int i = 0; i < N; i++) {
			for (int k = 0; k < K; k++) {
				data[i][k] = (long) (R.nextDouble()*(MAX-MIN) * MUL);
			}
		}
		
		PhTree<long[]> tree = create(K);
		for (long[] r: data) {
			//System.out.println("Inserting: " + r + " / " + Arrays.toString(r));
			tree.put(r, r);
			assertTrue(tree.contains(r));
		}
		
		//update
		for (int repeat = 0; repeat < 10; repeat++) {
			for (int i = 0; i < N; i++) {
				long[] r = data[i];
				//System.out.println("Updating: " + Arrays.toString(r) + " / " + BitsLong.toBinary(r));
				double delta = (R.nextDouble()*2*maxD-maxD) * MUL;
				//double delta = R.nextDouble() * BOX_LEN/10.;
				long[] rNew = new long[K];
				Arrays.setAll(rNew, x -> (r[x] + (long)(delta)));
				assertTrue("r="+ repeat + "  i=" + i, tree.contains(r));
				assertNotNull(tree.update(r, rNew));
				data[i] = rNew;
				assertFalse("r="+ repeat + "  i=" + i,tree.contains(r));
				assertTrue(tree.contains(rNew));
			}
		}
		
		for (long[] r: data) {
			tree.remove(r);
			assertFalse(tree.contains(r));
		}
	}

	@Test
	public void testBug0_20_2() {
		int MUL = 100*1000*1000;
		double maxD = 0.00001;
		Random R = new Random(3);
		int N = 10000;
		int K = 3;
		double MIN = 0;
		double MAX = 1.000;
		long[][] data = new long[N][K];
		for (int i = 0; i < N; i++) {
			for (int k = 0; k < K; k++) {
				data[i][k] = (long) (R.nextDouble()*(MAX-MIN) * MUL);
			}
		}
		
		PhTree<long[]> tree = create(K);
		for (long[] r: data) {
			//System.out.println("Inserting: " + r);
			tree.put(r, r);
			assertTrue(tree.contains(r));
		}
		
		//update
		for (int repeat = 0; repeat < 10; repeat++) {
			for (int i = 0; i < N; i++) {
				long[] r = data[i];
				double delta = R.nextDouble()*2*maxD-maxD;
				long lDelta = (long) (delta*MUL);
				long[] rNew = new long[K];
				Arrays.setAll(rNew, x -> r[x] + lDelta);
				assertNotNull(tree.update(r, rNew));
				data[i] = rNew;
				if (lDelta > 0) {
					assertFalse("r="+ repeat + "  i=" + i, tree.contains(r));
					assertTrue(tree.contains(rNew));
				}
			}
		}
		
		for (long[] r: data) {
			tree.remove(r);
			assertFalse(tree.contains(r));
		}
	}
	
    @Test
    public void testUpdateKey() {
		PhTree<String> phTree = create(2);
        long[] key = {1, 2};
        long[] key2 = {-1, -2};
        String value = "Hello, world";
        phTree.put(key, value);
        assertEquals(value, phTree.get(key));
        assertNull(phTree.get(key2));
        phTree.update(key, key2);
        assertEquals(value, phTree.get(key2));
        assertNull(phTree.get(key));
    }
	
    @Test
    public void testUpdateKey2() {
		PhTree<Integer> phTree = create(2);
        long[] key01 = {0, 1};
        long[] key10 = {1, 0};
        long[] key2a = {0, 0};
        long[] key2b = {1, 1};
        phTree.put(key01, 1);
        phTree.put(key10, 2);
        phTree.put(key2a, 5);
        phTree.update(key2a, key2b);
        assertEquals(5, (int)phTree.get(key2b));
        assertNull(phTree.get(key2a));
    }

    @Test
    public void testUpdateInPlaceKeepsSize() {
        // a and a2 differ only in a low bit, so update() rewrites the key in place.
        for (PhTree<String> t : Arrays.<PhTree<String>>asList(
                new PhTree13<>(10), new PhTree13SP<>(10), new PhTree16<>(10), new PhTree16HD<>(10))) {
            long[] a = new long[10];
            long[] b = new long[10];
            b[0] = 1000;
            t.put(a, "a");
            t.put(b, "b");
            long[] a2 = a.clone();
            a2[0] = 1;
            assertEquals("a", t.update(a, a2));
            assertEquals(t.getClass().getSimpleName(), 2, t.size());
            assertEquals("a", t.get(a2));
            assertFalse(t.contains(a));
        }
    }

    @Test
    public void testUpdateWithinLeafThatGetsMerged() {
        // A and B form a leaf node below the root (postLen 2, they differ in bit 2). C lies in another
        // slot of that leaf. Moving A to C removes A, so the leaf is merged into the root; C must then
        // be inserted from the root, not from the discarded leaf. F keeps the root from being the leaf.
        long[] a = {4, 0};
        long[] b = {0, 0};
        long[] c = {0, 4};
        long[] f = {-1, -1};
        for (PhTree<Integer> t : Arrays.<PhTree<Integer>>asList(
                new PhTree13<>(2), new PhTree13SP<>(2), new PhTree16<>(2), new PhTree16HD<>(2))) {
            String msg = t.getClass().getSimpleName();
            t.put(a, 1);
            t.put(b, 5);
            t.put(f, 7);

            assertEquals(msg, 1, (int) t.update(a, c));

            assertFalse(msg, t.contains(a));
            assertEquals(msg, 1, (int) t.get(c));
            assertEquals(msg, 5, (int) t.get(b));
            assertEquals(msg, 7, (int) t.get(f));
            assertEquals(msg, 3, t.size());
            assertEquals(msg, 2, t.getStats().getNodeCount());
        }
    }

    @Test
    public void testUpdateNullValue() {
        for (PhTree<Integer> t : Arrays.<PhTree<Integer>>asList(
                new PhTree13<>(3), new PhTree13SP<>(3), new PhTree16<>(3), new PhTree16HD<>(3))) {
            String msg = t.getClass().getSimpleName();
            long[] a = {1, 2, 3};
            long[] b = {1000, 2, 3};
            t.put(a, null);
            t.put(new long[]{7, 7, 7}, 7);

            assertNull(msg, t.update(a, b));
            assertFalse(msg, t.contains(a));
            assertTrue(msg, t.contains(b));
            assertNull(msg, t.get(b));
            assertEquals(msg, 2, t.size());

            assertNull(msg, t.put(b, null));
            assertNull(msg, t.remove(b));
            assertFalse(msg, t.contains(b));
            assertEquals(msg, 1, t.size());
        }
    }

    @Test
    public void testUpdateKeepsSize() {
        // Small moves are mostly rewritten in place, large moves are removed and re-inserted.
        // Some values are null.
        for (int dim : new int[]{2, 3, 10}) {
            for (PhTree<Integer> t : Arrays.<PhTree<Integer>>asList(
                    new PhTree13<>(dim), new PhTree13SP<>(dim), new PhTree16<>(dim),
                    new PhTree16HD<>(dim))) {
                String msg = t.getClass().getSimpleName() + " dim=" + dim;
                Random r = new Random(dim);
                List<long[]> keys = new ArrayList<>();
                Set<List<Long>> ref = new HashSet<>();
                while (keys.size() < 1000) {
                    long[] k = r.longs(dim, 0, 1000).toArray();
                    if (ref.add(asList(k))) {
                        t.put(k, valueOrNullOf(keys.size()));
                        keys.add(k);
                    }
                }
                for (int i = 0; i < 10_000; i++) {
                    int id = r.nextInt(keys.size());
                    long[] oldKey = keys.get(id);
                    long[] newKey;
                    if (r.nextBoolean()) {
                        newKey = oldKey.clone();
                        newKey[r.nextInt(dim)] += r.nextBoolean() ? 1 : -1;
                    } else {
                        newKey = r.longs(dim, 0, 1000).toArray();
                    }
                    if (ref.contains(asList(newKey))) {
                        continue;
                    }
                    assertEquals(msg, valueOrNullOf(id), t.update(oldKey, newKey));
                    ref.remove(asList(oldKey));
                    ref.add(asList(newKey));
                    keys.set(id, newKey);
                    assertEquals(msg, ref.size(), t.size());
                }
                for (int id = 0; id < keys.size(); id++) {
                    assertEquals(msg, valueOrNullOf(id), t.get(keys.get(id)));
                    assertTrue(msg, t.contains(keys.get(id)));
                }
                for (int id = 0; id < keys.size(); id++) {
                    assertEquals(msg, valueOrNullOf(id), t.remove(keys.get(id)));
                    assertEquals(msg, keys.size() - id - 1, t.size());
                }
            }
        }
    }

    private static Integer valueOrNullOf(int id) {
        return id % 3 == 0 ? null : (Integer) id;
    }

    private static List<Long> asList(long[] key) {
        List<Long> list = new ArrayList<>(key.length);
        for (long k : key) {
            list.add(k);
        }
        return list;
    }
}
