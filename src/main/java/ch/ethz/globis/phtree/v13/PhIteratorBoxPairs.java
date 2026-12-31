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
package ch.ethz.globis.phtree.v13;

import ch.ethz.globis.phtree.PhTreeHelper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.function.Predicate;

/**
 * Iterates over all pairs of intersecting boxes. Every key must be a box that consists of the 'lower' corner followed
 * by the 'upper' corner. The tree must not be modified during the iteration.
 * <p>
 * The iterator traverses the whole tree. For every box, it goes from the current node up to the root, and executes a
 * window query on the remaining children of every node. This finds every pair only once.
 * <p>
 * Most boxes do not cross the middle of a (larger) node, i.e. they are completely inside one half for every dimension.
 * We call the children with these boxes 'inner' children. Boxes in different inner children cannot intersect.
 * The iterator visits the inner children last, so their boxes do not require any query in that node.
 *
 * @param <T> value type
 */
public class PhIteratorBoxPairs<T> implements Iterator<PhIteratorBoxPairs.Pair<T>> {

    /**
     * The values of two intersecting boxes.
     *
     * @param <T> value type
     */
    public static class Pair<T> {
        private T first;
        private T second;

        private Pair(T first, T second) {
            this.first = first;
            this.second = second;
        }

        /** @return the first value */
        public T first() {
            return first;
        }

        /** @return the second value */
        public T second() {
            return second;
        }
    }

    private final int keyLen;
    private final int dims;
    private final boolean includeTouching;
    private final Predicate<? super T> pairWithSelf;

    /** The nodes from the root to the current node. */
    private final ArrayList<Level> levels = new ArrayList<>();
    private int depth = -1;
    private final long[] prefix;
    private final long[] key;

    /** The query window for the current box, see calcMasks(). */
    private final long[] min;
    private final long[] max;
    private final long[] queryPrefix;
    private final long[] queryKey;
    /** Result of calcMasks(). */
    private long minPos;
    private long maxPos;

    /** All pairs of the current box. */
    private T box;
    private Object[] matches = new Object[8];
    private int nMatches = 0;
    private int nextMatch = 0;
    private final Pair<T> pair = new Pair<>(null, null);

    /**
     * @param tree            a tree with boxes as keys
     * @param includeTouching whether boxes intersect if they only touch each other, for example if one box ends at 5.0
     *                        and the other one starts at 5.0. If this is 'false', the boxes must overlap by more than
     *                        that in every dimension.
     * @param pairWithSelf    if this returns 'true' for a value, the iterator also returns a pair of the value with
     *                        itself. This is useful if a value represents several objects. Can be {@code null}.
     */
    public PhIteratorBoxPairs(PhTree13<T> tree, boolean includeTouching, Predicate<? super T> pairWithSelf) {
        this.keyLen = tree.getDim();
        if (keyLen % 2 != 0) {
            throw new IllegalArgumentException("The number of dimensions must be a multiple of 2");
        }
        this.dims = keyLen / 2;
        this.includeTouching = includeTouching;
        this.pairWithSelf = pairWithSelf;
        this.prefix = new long[keyLen];
        this.key = new long[keyLen];
        this.queryPrefix = new long[keyLen];
        this.queryKey = new long[keyLen];
        this.min = new long[keyLen];
        this.max = new long[keyLen];
        Arrays.fill(min, 0, dims, Long.MIN_VALUE);
        Arrays.fill(max, dims, keyLen, Long.MAX_VALUE);
        if (tree.getRoot() != null) {
            push(tree.getRoot());
            findNextBox();
        }
    }

    @Override
    public boolean hasNext() {
        return nextMatch < nMatches;
    }

    @Override
    public Pair<T> next() {
        Pair<T> p = nextReuse();
        return new Pair<>(p.first, p.second);
    }

    /**
     * Same as {@link #next()}, but avoids creating new objects.
     *
     * @return the next pair. It is only valid until the next call to the iterator.
     */
    public Pair<T> nextReuse() {
        if (!hasNext()) {
            throw new NoSuchElementException();
        }
        pair.first = box;
        pair.second = PhTreeHelper.unmaskNull(matches[nextMatch]);
        matches[nextMatch++] = null;
        if (nextMatch == nMatches) {
            findNextBox();
        }
        return pair;
    }

    private void push(Node node) {
        if (++depth == levels.size()) {
            levels.add(new Level());
        }
        levels.get(depth).init(node);
    }

    /** Find the next box that intersects with any of the remaining boxes. */
    private void findNextBox() {
        nextMatch = 0;
        nMatches = 0;
        while (depth >= 0) {
            Level level = levels.get(depth);
            if (!level.next()) {
                depth--;
                continue;
            }
            Object value = level.values[level.index];
            if (value instanceof Node) {
                System.arraycopy(level.keys, level.index * keyLen, prefix, 0, keyLen);
                push((Node) value);
                continue;
            }
            System.arraycopy(level.keys, level.index * keyLen, key, 0, keyLen);
            query(value);
            if (nMatches > 0) {
                box = PhTreeHelper.unmaskNull(value);
                return;
            }
        }
    }

    private void query(Object value) {
        boolean intersectsSelf = true;
        for (int d = 0; d < dims; d++) {
            long lower = key[d];
            long upper = key[dims + d];
            if (!includeTouching) {
                if (lower == Long.MAX_VALUE || upper == Long.MIN_VALUE) {
                    return;
                }
                intersectsSelf &= lower < upper;
                lower++;
                upper--;
            }
            // Other boxes must start before 'upper' and end after 'lower'
            max[d] = upper;
            min[dims + d] = lower;
        }
        if (intersectsSelf && pairWithSelf != null && pairWithSelf.test(PhTreeHelper.unmaskNull(value))) {
            addMatch(value);
        }
        for (int i = depth; i >= 0; i--) {
            Level level = levels.get(i);
            if (level.index < level.nCrossing && calcMasks(prefix, level.postLen)) {
                level.queryRemaining();
            }
        }
    }

    /** Execute the query on a node and all its sub-nodes. This requires calling calcMasks() first. */
    private void queryNode(Node node) {
        long lower = minPos;
        long upper = maxPos;
        if (node.isAHC()) {
            long pos = lower;
            do {
                check(node, (int) pos, pos);
                pos = PhTree13.inc(pos, lower, upper);
            } while (pos > lower);
        } else {
            int entryLen = Node.IK_WIDTH(keyLen) + keyLen * node.postLenStored();
            int offset = node.getBitPosIndex();
            for (int i = 0; i < node.getEntryCount(); i++) {
                long pos = Bits.readArray(node.ba(), offset, Node.IK_WIDTH(keyLen));
                offset += entryLen;
                if (pos > upper) {
                    break;
                }
                if (((pos | lower) & upper) == pos) {
                    check(node, i, pos);
                }
            }
        }
    }

    private void check(Node node, int pin, long pos) {
        Object o = node.checkAndGetEntryPIN(pin, pos, queryPrefix, queryKey, min, max);
        if (o instanceof Node) {
            Node sub = (Node) o;
            if (calcMasks(queryPrefix, sub.getPostLen())) {
                queryNode(sub);
            }
        } else if (o != null) {
            addMatch(o);
        }
    }

    private void addMatch(Object o) {
        if (nMatches == matches.length) {
            matches = Arrays.copyOf(matches, nMatches * 2);
        }
        matches[nMatches++] = o;
    }

    /**
     * Calculate which children of a node can intersect with the query window. This is the same as for normal window
     * queries, except that 'lower' has no minimum and 'upper' has no maximum.
     *
     * @return 'false' if no child can intersect
     */
    private boolean calcMasks(long[] prefix, int postLen) {
        long lower = 0;
        long upper = 0;
        if (postLen == 63) {
            // Here, hcPos represents the sign bit, i.e. 1 means 'smaller'.
            for (int d = 0; d < dims; d++) {
                lower = (lower << 1) | (max[d] >>> 63);
                upper = (upper << 1) | 1;
            }
            for (int d = dims; d < keyLen; d++) {
                lower <<= 1;
                upper = (upper << 1) | (min[d] >>> 63);
            }
        } else {
            long hcBit = 1L << postLen;
            long mask = -1L << (postLen + 1);
            for (int d = 0; d < dims; d++) {
                long p = prefix[d] & mask;
                if (max[d] < p) {
                    return false;
                }
                lower <<= 1;
                upper = (upper << 1) | (max[d] >= (p | hcBit) ? 1 : 0);
            }
            for (int d = dims; d < keyLen; d++) {
                long p = prefix[d] | ~mask;
                if (min[d] > p) {
                    return false;
                }
                lower = (lower << 1) | (min[d] > (p & ~hcBit) ? 1 : 0);
                upper = (upper << 1) | 1;
            }
        }
        minPos = lower;
        maxPos = upper;
        return true;
    }

    /** A node on the path from the root to the current node, with all its children. */
    private class Level {
        private int postLen;
        private int index;
        private int size;
        /** The number of children that are not 'inner' children. They are stored before the inner children. */
        private int nCrossing;
        private Object[] values = new Object[8];
        private long[] positions = new long[8];
        /** The keys of entries and the prefixes of sub-nodes. */
        private long[] keys = new long[8 * keyLen];

        void init(Node node) {
            postLen = node.getPostLen();
            index = -1;
            size = node.getEntryCount();
            if (size > values.length) {
                values = new Object[size];
                positions = new long[size];
                keys = new long[size * keyLen];
            }
            // There are no 'inner' children if 'lower' and 'upper' have different prefixes.
            boolean isDisjoint = true;
            long mask = postLen == 63 ? 0 : -1L << (postLen + 1);
            for (int d = 0; d < dims; d++) {
                isDisjoint &= ((prefix[d] ^ prefix[dims + d]) & mask) == 0;
            }

            nCrossing = 0;
            int nextInner = size;
            int nPos = node.isAHC() ? 1 << keyLen : size;
            int offset = node.getBitPosIndex();
            int entryLen = Node.IK_WIDTH(keyLen) + keyLen * node.postLenStored();
            for (int i = 0; i < nPos; i++) {
                long hcPos = i;
                if (!node.isAHC()) {
                    hcPos = Bits.readArray(node.ba(), offset, Node.IK_WIDTH(keyLen));
                    offset += entryLen;
                }
                Object value = node.getEntryPIN(i, hcPos, prefix, key);
                if (value == null) {
                    continue;
                }
                boolean isInner = isDisjoint && (hcPos >>> dims) == (hcPos & ((1L << dims) - 1));
                int pos = isInner ? --nextInner : nCrossing++;
                values[pos] = value;
                positions[pos] = hcPos;
                System.arraycopy(value instanceof Node ? prefix : key, 0, keys, pos * keyLen, keyLen);
            }
        }

        boolean next() {
            return ++index < size;
        }

        /** Execute the query on all children after the current child. */
        void queryRemaining() {
            long lower = minPos;
            long upper = maxPos;
            for (int i = index + 1; i < size; i++) {
                if (((positions[i] | lower) & upper) != positions[i]) {
                    continue;
                }
                int pos = i * keyLen;
                if (values[i] instanceof Node) {
                    Node sub = (Node) values[i];
                    System.arraycopy(keys, pos, queryPrefix, 0, keyLen);
                    if (calcMasks(queryPrefix, sub.getPostLen())) {
                        queryNode(sub);
                    }
                } else if (isInWindow(pos)) {
                    addMatch(values[i]);
                }
            }
        }

        private boolean isInWindow(int pos) {
            for (int d = 0; d < dims; d++) {
                if (keys[pos + d] > max[d] || keys[pos + dims + d] < min[dims + d]) {
                    return false;
                }
            }
            return true;
        }
    }
}
