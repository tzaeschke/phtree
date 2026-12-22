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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import ch.ethz.globis.phtree.PhTree;
import ch.ethz.globis.phtree.v13.PhTree13;
import ch.ethz.globis.phtree.v16.PhTree16;
import ch.ethz.globis.phtree.v16hd.PhTree16HD;

/**
 * Tests compute(), computeIfAbsent(), computeIfPresent(), putIfAbsent(), replace() and
 * remove(key, value) against a HashMap. The keys come from a small pool, so that entries are
 * inserted, replaced and removed many times, and nodes are split and merged.
 */
@RunWith(Parameterized.class)
public class TestCompute {

	private static final int N_KEYS = 500;
	private static final int N_OPS = 20_000;

	private final IntFunction<PhTree<Integer>> constructor;

	public TestCompute(String name, IntFunction<PhTree<Integer>> constructor) {
		this.constructor = constructor;
	}

	@Parameterized.Parameters(name = "{0}")
	public static List<Object[]> trees() {
		return Arrays.asList(new Object[][] {
			{ "PhTree13", (IntFunction<PhTree<Integer>>) PhTree13::new },
			{ "PhTree16", (IntFunction<PhTree<Integer>>) PhTree16::new },
			{ "PhTree16HD", (IntFunction<PhTree<Integer>>) PhTree16HD::new },
		});
	}

	@Test
	public void testCompute3D() {
		check(3);
	}

	@Test
	public void testCompute10D() {
		check(10);
	}

	@Test
	public void testCompute70D() {
		assumeTrue(constructor.apply(1) instanceof PhTree16HD);
		check(70);
	}

	@Test
	public void testNullValues3D() {
		checkNullValues(3);
	}

	@Test
	public void testNullValues10D() {
		checkNullValues(10);
	}

	@Test
	public void testNullValues70D() {
		assumeTrue(constructor.apply(1) instanceof PhTree16HD);
		checkNullValues(70);
	}

	/** remove(key, value) must not remove an entry with a non-matching {@code null} value. */
	@Test
	public void testRemoveWithNullValue() {
		PhTree<Integer> tree = constructor.apply(3);
		long[] key = {1, 2, 3};
		assertFalse(tree.remove(key, null));
		tree.put(key, null);
		assertFalse(tree.remove(key, 1));
		assertTrue(tree.contains(key));
		assertEquals(1, tree.size());
		assertTrue(tree.remove(key, null));
		assertFalse(tree.contains(key));
		assertEquals(0, tree.size());
	}

	/** The internal placeholder for {@code null} must not be returned. */
	@Test
	public void testOldNullValueIsReturnedAsNull() {
		PhTree<Integer> tree = constructor.apply(3);
		long[] key = {1, 2, 3};
		tree.put(key, null);
		assertNull(tree.put(key, null));
		assertNull(tree.put(key, 1));
		assertEquals(1, (int) tree.put(key, null));
		assertNull(tree.remove(key));
		assertEquals(0, tree.size());
	}

	@Test
	public void testReplaceNullValue() {
		PhTree<Integer> tree = constructor.apply(3);
		long[] key = {1, 2, 3};
		assertFalse(tree.replace(key, null, 1));
		tree.put(key, null);
		assertFalse(tree.replace(key, 2, 1));
		assertTrue(tree.replace(key, null, 1));
		assertEquals(1, (int) tree.get(key));
		assertTrue(tree.replace(key, 1, null));
		assertNull(tree.get(key));
		assertTrue(tree.contains(key));
	}

	/** Like in java.util.Map, a {@code null} value counts as absent. */
	@Test
	public void testIfAbsentWithNullValue() {
		PhTree<Integer> tree = constructor.apply(3);
		long[] key = {1, 2, 3};
		tree.put(key, null);
		assertNull(tree.computeIfAbsent(key, k -> null));
		assertTrue(tree.contains(key));
		assertEquals(5, (int) tree.computeIfAbsent(key, k -> 5));
		assertEquals(5, (int) tree.get(key));

		tree.put(key, null);
		assertNull(tree.putIfAbsent(key, null));
		assertTrue(tree.contains(key));
		assertNull(tree.putIfAbsent(key, 6));
		assertEquals(6, (int) tree.get(key));
		assertEquals(6, (int) tree.putIfAbsent(key, 7));
		assertEquals(1, tree.size());
	}

	/** Like in java.util.Map, the function is not called for a {@code null} value. */
	@Test
	public void testComputeIfPresentWithNullValue() {
		PhTree<Integer> tree = constructor.apply(3);
		long[] key = {1, 2, 3};
		tree.put(key, null);
		assertNull(tree.computeIfPresent(key, (k, v) -> {
			throw new AssertionError();
		}));
		assertTrue(tree.contains(key));
		assertNull(tree.get(key));
		assertEquals(1, tree.size());
	}

	@Test
	public void testComputeEmptyTree() {
		PhTree<Integer> tree = constructor.apply(3);
		long[] key = {1, 2, 3};
		assertNull(tree.computeIfPresent(key, (k, v) -> 1));
		assertNull(tree.compute(key, (k, v) -> null));
		assertEquals(0, tree.size());
		assertEquals(5, (int) tree.computeIfAbsent(key, k -> 5));
		assertEquals(5, (int) tree.computeIfAbsent(key, k -> 6));
		assertEquals(1, tree.size());
		assertNull(tree.compute(key, (k, v) -> null));
		assertEquals(0, tree.size());
		assertFalse(tree.contains(key));
	}

	private void check(int dim) {
		PhTree<Integer> tree = constructor.apply(dim);
		Random r = new Random(dim);
		long[][] keys = createKeys(r, dim);
		Map<Integer, Integer> ref = new HashMap<>();

		for (int i = 0; i < N_OPS; i++) {
			int keyId = r.nextInt(N_KEYS);
			long[] key = keys[keyId].clone();
			Integer old = ref.get(keyId);
			int newValue = i;
			Integer expected;
			Integer actual;
			switch (r.nextInt(5)) {
			case 0:
				expected = newValue;
				actual = tree.compute(key, (k, v) -> {
					assertEquals(old, v);
					return newValue;
				});
				break;
			case 1:
				expected = null;
				actual = tree.compute(key, (k, v) -> {
					assertEquals(old, v);
					return null;
				});
				break;
			case 2:
				expected = old != null ? old : newValue;
				actual = tree.computeIfAbsent(key, k -> newValue);
				break;
			case 3:
				expected = old != null ? -old : null;
				actual = tree.computeIfPresent(key, (k, v) -> {
					assertEquals(old, v);
					return -v;
				});
				break;
			default:
				expected = null;
				actual = tree.computeIfPresent(key, (k, v) -> {
					assertEquals(old, v);
					return null;
				});
			}
			assertEquals(expected, actual);
			if (expected == null) {
				ref.remove(keyId);
			} else {
				ref.put(keyId, expected);
			}
			assertEquals(ref.size(), tree.size());
		}

		for (int i = 0; i < N_KEYS; i++) {
			assertEquals(ref.get(i), tree.get(keys[i]));
		}

		// The nodes must be the same as in a new tree with the same entries.
		PhTree<Integer> newTree = constructor.apply(dim);
		ref.forEach((id, v) -> newTree.put(keys[id], v));
		assertEquals(newTree.getStats().getNodeCount(), tree.getStats().getNodeCount());
	}

	/** The other Map methods, with small values so that they often match, and many {@code null}. */
	private void checkNullValues(int dim) {
		PhTree<Integer> tree = constructor.apply(dim);
		Random r = new Random(dim);
		long[][] keys = createKeys(r, dim);
		Map<Integer, Integer> ref = new HashMap<>();

		for (int i = 0; i < N_OPS; i++) {
			int id = r.nextInt(N_KEYS);
			long[] key = keys[id].clone();
			Integer v = r.nextInt(3) == 0 ? null : (Integer) r.nextInt(2);
			switch (r.nextInt(9)) {
			case 0:
				assertEquals(ref.put(id, v), tree.put(key, v));
				break;
			case 1:
				assertEquals(ref.putIfAbsent(id, v), tree.putIfAbsent(key, v));
				break;
			case 2:
				assertEquals(ref.computeIfAbsent(id, k -> v), tree.computeIfAbsent(key, k -> v));
				break;
			case 3:
				assertEquals(ref.compute(id, (k, old) -> v), tree.compute(key, (k, old) -> v));
				break;
			case 4:
				assertEquals(ref.replace(id, v), tree.replace(key, v));
				break;
			case 5:
				Integer old = r.nextBoolean() ? null : 1;
				assertEquals(ref.replace(id, old, v), tree.replace(key, old, v));
				break;
			case 6:
				assertEquals(ref.remove(id), tree.remove(key));
				break;
			case 7:
				Integer expected = ref.computeIfPresent(id, (k, old2) -> old2 == 0 ? v : null);
				assertEquals(expected, tree.computeIfPresent(key, (k, old2) -> old2 == 0 ? v : null));
				break;
			default:
				assertEquals(ref.remove(id, v), tree.remove(key, v));
			}
			assertEquals(ref.containsKey(id), tree.contains(key));
			assertEquals(ref.get(id), tree.get(key));
			assertEquals(ref.size(), tree.size());
		}

		for (int i = 0; i < N_KEYS; i++) {
			assertEquals(ref.containsKey(i), tree.contains(keys[i]));
			assertEquals(ref.get(i), tree.get(keys[i]));
		}
	}

	private static long[][] createKeys(Random r, int dim) {
		long[][] keys = new long[N_KEYS][dim];
		Set<List<Long>> unique = new HashSet<>();
		for (long[] key : keys) {
			do {
				// Two clusters, far apart, with many keys sharing prefixes.
				long offset = r.nextBoolean() ? 0 : 1L << 30;
				for (int d = 0; d < dim; d++) {
					key[d] = offset + r.nextInt(16);
				}
			} while (!unique.add(Arrays.stream(key).boxed().collect(Collectors.toList())));
		}
		return keys;
	}
}
