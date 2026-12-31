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

import java.util.Arrays;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Finds all pairs of intersecting boxes. The keys of the tree must consist of the 'lower' corner of a box followed by
 * the 'upper' corner. This is best for boxes with up to three dimensions, see also {@link BoxPairJoin}.
 * <p>
 * The tree is only traversed down to nodes with at most 300 boxes. All boxes below such a node are
 * unpacked into one group, small nodes with the same parent share a group. Larger nodes are processed as follows:
 * <ul>
 * <li>Boxes that cross the middle of the node (in any dimension) are unpacked first. They form one group.</li>
 * <li>All other boxes are in 'inner' children. Boxes in different inner children cannot intersect. They only need to be
 * compared with boxes in the same child and with the 'candidates'. These are the boxes that cross the middle of this
 * node or of any node above it.</li>
 * <li>An inner child gets only those candidates that can intersect with it.</li>
 * </ul>
 * For every group, we build a small binary tree of bounding boxes. It is used to compare the boxes in the group with
 * each other and with the candidates.
 *
 * @param <T> value type
 */
public class BoxPairGroupFinder<T> {

    private static final int MAX_GROUP_SIZE = 300;
    /** Maximum number of boxes in a leaf of the binary tree. */
    private static final int MAX_LEAF_SIZE = 8;

    private final int keyLen;
    private final int dims;
    private final boolean includeTouching;
    private final Consumer<? super T> onSelf;
    private final BiConsumer<? super T, ? super T> onPair;
    private final long[] prefix;
    private final long[] key;

    /** The current group at the end, before that all boxes that cross the middle of a node on the current path. */
    private long[] boxes;
    private Object[] values;
    private int nBoxes = 0;

    /** Positions of the candidates in 'boxes'. The candidates of the current node are at the end. */
    private int[] candidates = new int[64];
    private int nCandidates = 0;

    /** Binary tree for the current group. The children of node 'n' are '2n+1' and '2n+2'. */
    private long[] bounds = new long[0];
    private int firstLeaf;

    private BoxPairGroupFinder(int keyLen, int capacity, boolean includeTouching, Consumer<? super T> onSelf,
                               BiConsumer<? super T, ? super T> onPair) {
        this.keyLen = keyLen;
        this.dims = keyLen / 2;
        this.includeTouching = includeTouching;
        this.onSelf = onSelf;
        this.onPair = onPair;
        this.prefix = new long[keyLen];
        this.key = new long[keyLen];
        this.boxes = new long[capacity * keyLen];
        this.values = new Object[capacity];
    }

    /**
     * @param tree            a tree with boxes as keys. It must not be modified while this method is running.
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
            int capacity = Math.min(MAX_GROUP_SIZE, tree.size());
            new BoxPairGroupFinder<T>(tree.getDim(), capacity, includeTouching, onSelf, onPair)
                    .processNode(tree.getRoot(), 0);
        }
    }

    /**
     * Finds all pairs with at least one box in the node.
     */
    private void processNode(Node node, int firstCandidate) {
        int firstBox = nBoxes;
        long[] positions = getPositions(node);
        for (int i = 0; i < positions.length; i++) {
            if (!isInner(positions[i])) {
                addChild(node, i, positions[i]);
            }
        }
        processGroup(firstBox, firstCandidate);
        // From here on, the crossing boxes are also candidates.
        for (int i = firstBox; i < nBoxes; i++) {
            addCandidate(i);
        }

        int start = nBoxes;
        for (int i = 0; i < positions.length; i++) {
            Object child = node.values()[i];
            if (child == null || !isInner(positions[i])) {
                continue;
            }
            int n = child instanceof Node ? count((Node) child, MAX_GROUP_SIZE) : 1;
            if (nBoxes - start + n > MAX_GROUP_SIZE) {
                processGroup(start, firstCandidate);
                nBoxes = start;
            }
            if (n <= MAX_GROUP_SIZE) {
                addChild(node, i, positions[i]);
            } else {
                node.getEntryPIN(i, positions[i], prefix, key);
                int end = nCandidates;
                addCandidates((Node) child, firstCandidate, end);
                processNode((Node) child, end);
                nCandidates = end;
            }
        }
        processGroup(start, firstCandidate);
        nBoxes = firstBox;
    }

    /**
     * @return 'true' if no box in the child crosses the center of the node, i.e. if all bits for the lower corner are
     * equal to those for the upper corner.
     */
    private boolean isInner(long hcPos) {
        return (hcPos >>> dims) == (hcPos & ((1L << dims) - 1));
    }

    private long[] getPositions(Node node) {
        long[] positions = new long[node.values().length];
        int offset = node.getBitPosIndex();
        for (int i = 0; i < positions.length; i++) {
            if (node.isAHC()) {
                positions[i] = i;
            } else if (i < node.getEntryCount()) {
                positions[i] = Bits.readArray(node.ba(), offset, Node.IK_WIDTH(keyLen));
                offset += Node.IK_WIDTH(keyLen) + keyLen * node.postLenStored();
            }
        }
        return positions;
    }

    /**
     * @return The number of entries below the node, or any number larger than 'limit' if there are more.
     */
    private static int count(Node node, int limit) {
        int n = 0;
        for (Object value : node.values()) {
            if (value != null) {
                n += value instanceof Node ? count((Node) value, limit - n) : 1;
                if (n > limit) {
                    break;
                }
            }
        }
        return n;
    }

    private void addAll(Node node) {
        int offset = node.getBitPosIndex();
        for (int i = 0; i < node.values().length; i++) {
            if (node.isAHC()) {
                addChild(node, i, i);
            } else if (i < node.getEntryCount()) {
                addChild(node, i, Bits.readArray(node.ba(), offset, Node.IK_WIDTH(keyLen)));
                offset += Node.IK_WIDTH(keyLen) + keyLen * node.postLenStored();
            }
        }
    }

    private void addChild(Node node, int pin, long hcPos) {
        Object value = node.values()[pin];
        if (value != null) {
            node.getEntryPIN(pin, hcPos, prefix, key);
            if (value instanceof Node) {
                addAll((Node) value);
            } else {
                add(PhTreeHelper.unmaskNull(value));
            }
        }
    }

    private void add(T value) {
        if (nBoxes == values.length) {
            boxes = Arrays.copyOf(boxes, 2 * boxes.length);
            values = Arrays.copyOf(values, 2 * nBoxes);
        }
        int pos = nBoxes * keyLen;
        System.arraycopy(key, 0, boxes, pos, keyLen);
        if (includeTouching || BoxPairJoin.shrink(boxes, pos, dims)) {
            if (includeTouching || BoxPairJoin.intersectsSelf(boxes, pos, dims)) {
                onSelf.accept(value);
            }
            values[nBoxes++] = value;
        }
    }

    private void addCandidate(int box) {
        if (nCandidates == candidates.length) {
            candidates = Arrays.copyOf(candidates, 2 * nCandidates);
        }
        candidates[nCandidates++] = box;
    }

    /**
     * Adds all candidates between 'start' and 'end' that can intersect with boxes in the node.
     */
    private void addCandidates(Node node, int start, int end) {
        // The bounding box of the node
        long postMask = ~(-1L << node.getPostLen() << 1);
        for (int d = 0; d < dims; d++) {
            key[d] = prefix[d] & ~postMask;
            key[dims + d] = prefix[dims + d] | postMask;
        }
        for (int i = start; i < end; i++) {
            if (intersects(boxes, candidates[i] * keyLen, key, 0)) {
                addCandidate(candidates[i]);
            }
        }
    }

    /**
     * Compares all boxes from 'start' to the end with each other and with the candidates.
     */
    private void processGroup(int start, int firstCandidate) {
        int n = nBoxes - start;
        if (n == 0) {
            return;
        }
        int nLeaves = 1;
        while (nLeaves * MAX_LEAF_SIZE < n) {
            nLeaves *= 2;
        }
        firstLeaf = nLeaves - 1;
        if (bounds.length < (2 * nLeaves - 1) * keyLen) {
            bounds = new long[(2 * nLeaves - 1) * keyLen];
        }
        calcBounds(0, start, nBoxes);
        findInNode(0, start, nBoxes);
        for (int i = firstCandidate; i < nCandidates; i++) {
            findWithBox(candidates[i], 0, start, nBoxes);
        }
    }

    private void calcBounds(int node, int start, int end) {
        int pos = node * keyLen;
        if (node >= firstLeaf) {
            System.arraycopy(boxes, start * keyLen, bounds, pos, keyLen);
            for (int i = start + 1; i < end; i++) {
                extendBounds(pos, boxes, i * keyLen);
            }
            return;
        }
        int mid = (start + end) >>> 1;
        calcBounds(2 * node + 1, start, mid);
        calcBounds(2 * node + 2, mid, end);
        System.arraycopy(bounds, (2 * node + 1) * keyLen, bounds, pos, keyLen);
        extendBounds(pos, bounds, (2 * node + 2) * keyLen);
    }

    private void extendBounds(int pos, long[] box, int boxPos) {
        for (int d = 0; d < dims; d++) {
            bounds[pos + d] = Math.min(bounds[pos + d], box[boxPos + d]);
            bounds[pos + dims + d] = Math.max(bounds[pos + dims + d], box[boxPos + dims + d]);
        }
    }

    private void findInNode(int node, int start, int end) {
        if (node >= firstLeaf) {
            for (int i = start; i < end; i++) {
                checkBoxes(i, i + 1, end);
            }
            return;
        }
        int mid = (start + end) >>> 1;
        findInNode(2 * node + 1, start, mid);
        findInNode(2 * node + 2, mid, end);
        findBetweenNodes(2 * node + 1, start, mid, 2 * node + 2, mid, end);
    }

    /**
     * Compares two nodes with the same depth.
     */
    private void findBetweenNodes(int node1, int start1, int end1, int node2, int start2, int end2) {
        if (!intersects(bounds, node1 * keyLen, bounds, node2 * keyLen)) {
            return;
        }
        if (node1 >= firstLeaf) {
            for (int i = start1; i < end1; i++) {
                if (intersects(boxes, i * keyLen, bounds, node2 * keyLen)) {
                    checkBoxes(i, start2, end2);
                }
            }
            return;
        }
        int mid1 = (start1 + end1) >>> 1;
        int mid2 = (start2 + end2) >>> 1;
        findBetweenNodes(2 * node1 + 1, start1, mid1, 2 * node2 + 1, start2, mid2);
        findBetweenNodes(2 * node1 + 1, start1, mid1, 2 * node2 + 2, mid2, end2);
        findBetweenNodes(2 * node1 + 2, mid1, end1, 2 * node2 + 1, start2, mid2);
        findBetweenNodes(2 * node1 + 2, mid1, end1, 2 * node2 + 2, mid2, end2);
    }

    private void findWithBox(int box, int node, int start, int end) {
        if (!intersects(boxes, box * keyLen, bounds, node * keyLen)) {
            return;
        }
        if (node >= firstLeaf) {
            checkBoxes(box, start, end);
            return;
        }
        int mid = (start + end) >>> 1;
        findWithBox(box, 2 * node + 1, start, mid);
        findWithBox(box, 2 * node + 2, mid, end);
    }

    @SuppressWarnings("unchecked")
    private void checkBoxes(int box, int start, int end) {
        for (int i = start; i < end; i++) {
            if (intersects(boxes, box * keyLen, boxes, i * keyLen)) {
                onPair.accept((T) values[box], (T) values[i]);
            }
        }
    }

    private boolean intersects(long[] boxes1, int pos1, long[] boxes2, int pos2) {
        for (int d = 0; d < dims; d++) {
            if (boxes1[pos1 + d] > boxes2[pos2 + dims + d] || boxes2[pos2 + d] > boxes1[pos1 + dims + d]) {
                return false;
            }
        }
        return true;
    }
}
