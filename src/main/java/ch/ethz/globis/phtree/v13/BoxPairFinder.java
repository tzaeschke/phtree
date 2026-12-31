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
import ch.ethz.globis.phtree.util.BoxPairJoin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Finds all pairs of intersecting boxes with a single traversal of the tree. Every key must be a box that consists of
 * the 'lower' corner followed by the 'upper' corner.
 * <p>
 * Every node on the path from the root to the current node has a list of candidates. These are boxes that were already
 * visited and that may intersect with other children of that node. This works as follows:
 * <ul>
 * <li>For every candidate we store which children of the node can intersect with it. As in a window query, this
 * requires only two bit masks. Checking a child is then a simple bit operation.</li>
 * <li>When we enter a node, it gets those candidates of its parent that can intersect with it.</li>
 * <li>A new box is compared with the candidates of its node. Then it becomes a candidate itself, but only in those
 * nodes on the path that have remaining children that can intersect with it.</li>
 * <li>Most boxes do not cross the middle of a (larger) node. The traversal visits the children with boxes that do cross
 * it first, so that only these few boxes become candidates. The other children are visited last. Their boxes cannot
 * intersect with each other, so they do not become candidates.</li>
 * <li>A candidate is removed once the traversal has passed the last child that can intersect with it.</li>
 * </ul>
 *
 * @param <T> value type
 */
public class BoxPairFinder<T> {

    private final int keyLen;
    private final int dims;
    private final boolean includeTouching;
    private final Consumer<? super T> onSelf;
    private final BiConsumer<? super T, ? super T> onPair;
    private final ArrayList<Level> levels = new ArrayList<>();
    private final long[] prefix;
    private final long[] key;

    private BoxPairFinder(int keyLen, boolean includeTouching, Consumer<? super T> onSelf,
                          BiConsumer<? super T, ? super T> onPair) {
        this.keyLen = keyLen;
        this.dims = keyLen / 2;
        this.includeTouching = includeTouching;
        this.onSelf = onSelf;
        this.onPair = onPair;
        this.prefix = new long[keyLen];
        this.key = new long[keyLen];
    }

    /**
     * @param tree            a tree with boxes as keys. It must not be modified during the traversal.
     * @param includeTouching whether boxes intersect if they only touch each other
     * @param onSelf          called once for every entry whose box intersects itself. This is true for all boxes, but if
     *                        includeTouching is 'false', only for boxes with a volume.
     * @param onPair          called once for every pair of entries whose boxes intersect
     * @param <T>             value type
     */
    public static <T> void findAll(PhTree13<T> tree, boolean includeTouching, Consumer<? super T> onSelf,
                                   BiConsumer<? super T, ? super T> onPair) {
        if (tree.getDim() % 2 != 0) {
            throw new IllegalArgumentException("The number of dimensions must be a multiple of 2");
        }
        if (tree.getRoot() != null) {
            new BoxPairFinder<T>(tree.getDim(), includeTouching, onSelf, onPair).traverse(tree.getRoot(), 0);
        }
    }

    private void traverse(Node node, int depth) {
        if (depth == levels.size()) {
            levels.add(new Level());
        }
        Level level = levels.get(depth);
        level.init(node.getPostLen());
        if (depth > 0) {
            levels.get(depth - 1).copyCandidatesTo(level);
        }

        visitChildren(node, level, depth, false);
        if (level.isDisjoint) {
            visitChildren(node, level, depth, true);
        }
    }

    /**
     * Visit all children for which {@link Level#isInner(long)} returns 'inner'.
     */
    private void visitChildren(Node node, Level level, int depth, boolean inner) {
        level.isInnerPass = inner;
        if (node.isAHC()) {
            for (int i = 0; i < 1 << keyLen; i++) {
                if (level.isInner(i) == inner) {
                    visitChild(node, i, i, level, depth);
                }
            }
        } else {
            int offset = node.getBitPosIndex();
            int entryLen = Node.IK_WIDTH(keyLen) + keyLen * node.postLenStored();
            for (int i = 0; i < node.getEntryCount(); i++) {
                long hcPos = Bits.readArray(node.ba(), offset, Node.IK_WIDTH(keyLen));
                if (level.isInner(hcPos) == inner) {
                    visitChild(node, i, hcPos, level, depth);
                }
                offset += entryLen;
            }
        }
    }

    private void visitChild(Node node, int pin, long hcPos, Level level, int depth) {
        Object value = node.getEntryPIN(pin, hcPos, prefix, key);
        if (value == null) {
            return;
        }
        level.hcPos = hcPos;
        if (value instanceof Node) {
            traverse((Node) value, depth + 1);
            return;
        }
        if (!includeTouching && !BoxPairJoin.shrink(key, 0, dims)) {
            return;
        }
        if (includeTouching || BoxPairJoin.intersectsSelf(key, 0, dims)) {
            onSelf.accept(PhTreeHelper.unmaskNull(value));
        }
        level.reportPairs(value);
        for (int i = depth; i >= 0; i--) {
            Level l = levels.get(i);
            // Boxes in an 'inner' child cannot intersect with boxes in any of the remaining children.
            if (!l.isInnerPass) {
                // The remaining children may include all inner children, see visitChildren().
                l.addIfReachable(key, 0, value, l.isDisjoint ? 0 : l.hcPos + 1);
            }
        }
    }

    /**
     * A node on the path from the root to the current node.
     */
    private class Level {
        /** Position of the current child. */
        private long hcPos;
        private boolean isRoot64;
        /**
         * True if 'lower' and 'upper' have the same prefix, i.e. boxes in different 'inner' children never intersect.
         */
        private boolean isDisjoint;
        /** False while visiting children that are not 'inner', true while visiting the 'inner' children. */
        private boolean isInnerPass;
        /** 'lower' has to be compared with this to see whether a box can intersect with the upper/lower half. */
        private final long[] limitAll = new long[keyLen];
        private final long[] limitHalf = new long[keyLen];

        /** The candidates. Each has the key followed by two masks: the smallest and the largest possible hcPos. */
        private final int recordLen = keyLen + 2;
        private long[] records = new long[16 * recordLen];
        private Object[] values = new Object[16];
        private int size;

        /**
         * Calculate which values are possible in this node. For a box to intersect with any box in the node,
         * its 'upper' must reach the smallest 'lower' and its 'lower' must reach the largest 'upper'.
         */
        void init(int postLen) {
            // The previous node at this depth may have left some candidates
            Arrays.fill(values, 0, size, null);
            size = 0;
            // In the root, hcPos represents the sign bit, i.e. 1 means 'smaller'.
            isRoot64 = postLen == 63;
            long hcBit = 1L << postLen;
            long prefixMask = isRoot64 ? 0 : -1L << (postLen + 1);
            isDisjoint = true;
            for (int d = 0; d < dims; d++) {
                long min = prefix[d] & prefixMask;
                limitAll[d] = min;
                limitHalf[d] = min | hcBit;
                long max = prefix[dims + d] | ~prefixMask;
                limitAll[dims + d] = max;
                limitHalf[dims + d] = max & ~hcBit;
                isDisjoint &= min == (prefix[dims + d] & prefixMask);
            }
        }

        /**
         * @return 'true' if all boxes in the child are completely inside one half of this node, for every dimension.
         */
        boolean isInner(long hcPos) {
            return isDisjoint && (hcPos >>> dims) == (hcPos & ((1L << dims) - 1));
        }

        /**
         * Copy all candidates that can intersect with the current child.
         */
        void copyCandidatesTo(Level child) {
            for (int i = 0; i < size; ) {
                int pos = i * recordLen;
                long maxPos = records[pos + keyLen + 1];
                if (matches(records[pos + keyLen], maxPos)) {
                    child.addIfReachable(records, pos, values[i], 0);
                }
                i = removeIfPassed(i, maxPos);
            }
        }

        void reportPairs(Object value) {
            for (int i = 0; i < size; ) {
                int pos = i * recordLen;
                long maxPos = records[pos + keyLen + 1];
                if (matches(records[pos + keyLen], maxPos) && intersects(pos)) {
                    onPair.accept(PhTreeHelper.unmaskNull(values[i]), PhTreeHelper.unmaskNull(value));
                }
                i = removeIfPassed(i, maxPos);
            }
        }

        private boolean matches(long minPos, long maxPos) {
            return ((hcPos | minPos) & maxPos) == hcPos;
        }

        private boolean intersects(int pos) {
            for (int d = 0; d < dims; d++) {
                if (records[pos + d] > key[dims + d] || key[d] > records[pos + dims + d]) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Remove a candidate if no other child can intersect with it.
         * @return the index of the next candidate
         */
        private int removeIfPassed(int i, long maxPos) {
            if (maxPos > hcPos || (isDisjoint && !isInnerPass)) {
                return i + 1;
            }
            // Replace it with the last candidate, the order is not relevant.
            size--;
            System.arraycopy(records, size * recordLen, records, i * recordLen, recordLen);
            values[i] = values[size];
            values[size] = null;
            return i;
        }

        /**
         * Add a box as candidate if it can intersect with any child whose position is at least 'firstPos'.
         */
        void addIfReachable(long[] box, int boxPos, Object value, long firstPos) {
            long minPos = 0;
            long maxPos = 0;
            if (isRoot64) {
                for (int d = 0; d < dims; d++) {
                    minPos = (minPos << 1) | (box[boxPos + dims + d] >>> 63);
                }
                maxPos = (1L << dims) - 1;
                for (int d = 0; d < dims; d++) {
                    minPos <<= 1;
                    maxPos = (maxPos << 1) | (box[boxPos + d] >>> 63);
                }
            } else {
                for (int d = 0; d < dims; d++) {
                    long upper = box[boxPos + dims + d];
                    if (upper < limitAll[d]) {
                        return;
                    }
                    maxPos = (maxPos << 1) | (upper >= limitHalf[d] ? 1 : 0);
                }
                for (int d = dims; d < keyLen; d++) {
                    long lower = box[boxPos + d - dims];
                    if (lower > limitAll[d]) {
                        return;
                    }
                    minPos = (minPos << 1) | (lower > limitHalf[d] ? 1 : 0);
                    maxPos = (maxPos << 1) | 1;
                }
            }
            if (maxPos < firstPos) {
                return;
            }
            if (size == values.length) {
                values = Arrays.copyOf(values, size * 2);
                records = Arrays.copyOf(records, size * 2 * recordLen);
            }
            int pos = size * recordLen;
            System.arraycopy(box, boxPos, records, pos, keyLen);
            records[pos + keyLen] = minPos;
            records[pos + keyLen + 1] = maxPos;
            values[size++] = value;
        }
    }
}
