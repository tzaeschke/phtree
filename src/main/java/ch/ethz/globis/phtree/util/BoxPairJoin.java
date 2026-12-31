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
package ch.ethz.globis.phtree.util;

import ch.ethz.globis.phtree.PhEntry;
import ch.ethz.globis.phtree.PhTree;

import java.util.Arrays;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Finds all pairs of intersecting boxes. The keys of the tree must consist of the 'lower' corner of a box followed by
 * the 'upper' corner. This works with any tree and is best for boxes with four or more dimensions.
 * <p>
 * All boxes are copied into one group. The group is divided into two halves. The boxes in each half are compared with
 * each other in the same way (recursively), and then the two halves are compared with each other as follows:
 * <ul>
 * <li>Remove all boxes that do not intersect with the bounding box of the other group.</li>
 * <li>If few boxes remain, compare each box with each other box.</li>
 * <li>Otherwise, divide the larger group into two halves and compare each half with the other group.</li>
 * </ul>
 * Removing boxes in every step is important with many dimensions. Bounding boxes are large there, so each of them
 * excludes only some boxes.
 *
 * @param <T> value type
 */
public class BoxPairJoin<T> {

    /** Compare all boxes with each other if a group is not larger than this. */
    private static final int MAX_LEAF_SIZE = 16;
    /** Compare all boxes of two groups with each other if this does not require more comparisons than this. */
    private static final int MAX_COMPARISONS = 1000;
    /** Number of boxes that are used to decide how to divide a group. */
    private static final int SAMPLE_SIZE = 16;

    private final int keyLen;
    private final int dims;
    private final BiConsumer<? super T, ? super T> onPair;
    private final long[] boxes;
    private final Object[] values;

    /** Groups are ranges in this array. It contains the positions of the boxes and is used as a stack. */
    private int[] index;
    private int size = 0;
    /** Bounding box of a group. */
    private final long[] bounds;

    private BoxPairJoin(int keyLen, int nBoxes, BiConsumer<? super T, ? super T> onPair) {
        this.keyLen = keyLen;
        this.dims = keyLen / 2;
        this.onPair = onPair;
        this.boxes = new long[nBoxes * keyLen];
        this.values = new Object[nBoxes];
        this.index = new int[2 * nBoxes];
        this.bounds = new long[keyLen];
    }

    /**
     * @param tree            a tree with boxes as keys. It must not be modified while this method is running.
     * @param includeTouching whether boxes intersect if they only touch each other
     * @param onSelf          called once for every entry whose box intersects itself. This is true for all boxes, but if
     *                        includeTouching is 'false', only for boxes with a volume.
     * @param onPair          called once for every pair of entries whose boxes intersect
     * @param <T>             value type
     */
    public static <T> void findAll(PhTree<T> tree, boolean includeTouching, Consumer<? super T> onSelf,
                                   BiConsumer<? super T, ? super T> onPair) {
        if (tree.getDim() % 2 != 0) {
            throw new IllegalArgumentException("The number of dimensions must be a multiple of 2");
        }
        BoxPairJoin<T> join = new BoxPairJoin<>(tree.getDim(), tree.size(), onPair);
        PhTree.PhExtent<T> extent = tree.queryExtent();
        while (extent.hasNext()) {
            PhEntry<T> entry = extent.nextEntryReuse();
            join.add(entry, includeTouching, onSelf);
        }
        join.findInGroup(0, join.size);
    }

    private void add(PhEntry<T> entry, boolean includeTouching, Consumer<? super T> onSelf) {
        int pos = size * keyLen;
        System.arraycopy(entry.getKey(), 0, boxes, pos, keyLen);
        if (includeTouching || shrink(boxes, pos, dims)) {
            if (includeTouching || intersectsSelf(boxes, pos, dims)) {
                onSelf.accept(entry.getValue());
            }
            values[size] = entry.getValue();
            index[size] = size;
            size++;
        }
    }

    /**
     * Makes a box smaller by the smallest possible step, so that it does not intersect anymore with boxes that only
     * touch it. This works only if the other box is also made smaller.
     *
     * @param boxes array that contains the box
     * @param pos   position of the box in the array
     * @param dims  number of dimensions of the box
     * @return 'false' if the box cannot intersect with any other box
     */
    public static boolean shrink(long[] boxes, int pos, int dims) {
        for (int i = pos + dims; i < pos + 2 * dims; i++) {
            if (boxes[i]-- == Long.MIN_VALUE) {
                return false;
            }
        }
        return true;
    }

    /**
     * @param boxes array that contains the box
     * @param pos   position of the box in the array
     * @param dims  number of dimensions of the box
     * @return 'false' if the box had no volume before calling {@link #shrink(long[], int, int)}
     */
    public static boolean intersectsSelf(long[] boxes, int pos, int dims) {
        for (int i = pos; i < pos + dims; i++) {
            if (boxes[i] > boxes[i + dims]) {
                return false;
            }
        }
        return true;
    }

    private void findInGroup(int start, int end) {
        if (end - start <= MAX_LEAF_SIZE) {
            for (int i = start; i < end; i++) {
                checkBoxes(index[i], i + 1, end);
            }
            return;
        }
        int mid = divide(start, end);
        findInGroup(start, mid);
        findInGroup(mid, end);
        findBetweenGroups(start, mid, mid, end);
    }

    /**
     * Compares all boxes of the first group with all boxes of the second group.
     */
    private void findBetweenGroups(int start1, int end1, int start2, int end2) {
        if (end1 - start1 > end2 - start2) {
            findBetweenGroups(start2, end2, start1, end1);
            return;
        }
        if (start1 == end1) {
            return;
        }
        // Ignore boxes that do not intersect with the bounding box of the other group
        int first2 = size;
        calcBounds(start1, end1);
        addIntersecting(start2, end2);
        int first1 = size;
        if (first1 > first2) {
            calcBounds(first2, first1);
            addIntersecting(start1, end1);
            findBetweenFiltered(first1, size, first2, first1);
        }
        size = first2;
    }

    private void findBetweenFiltered(int start1, int end1, int start2, int end2) {
        int n1 = end1 - start1;
        int n2 = end2 - start2;
        if ((long) n1 * n2 <= MAX_COMPARISONS) {
            for (int i = start1; i < end1; i++) {
                checkBoxes(index[i], start2, end2);
            }
        } else if (n1 > n2) {
            int mid = divide(start1, end1);
            findBetweenGroups(start1, mid, start2, end2);
            findBetweenGroups(mid, end1, start2, end2);
        } else {
            int mid = divide(start2, end2);
            findBetweenGroups(start1, end1, start2, mid);
            findBetweenGroups(start1, end1, mid, end2);
        }
    }

    /**
     * Adds all boxes of the group that intersect with 'bounds' to the end of 'index'.
     */
    private void addIntersecting(int start, int end) {
        if (size + end - start > index.length) {
            index = Arrays.copyOf(index, Math.max(2 * index.length, size + end - start));
        }
        for (int i = start; i < end; i++) {
            if (intersects(bounds, 0, index[i])) {
                index[size++] = index[i];
            }
        }
    }

    private void calcBounds(int start, int end) {
        System.arraycopy(boxes, index[start] * keyLen, bounds, 0, keyLen);
        for (int i = start + 1; i < end; i++) {
            int pos = index[i] * keyLen;
            for (int d = 0; d < dims; d++) {
                bounds[d] = Math.min(bounds[d], boxes[pos + d]);
                bounds[dims + d] = Math.max(bounds[dims + d], boxes[pos + dims + d]);
            }
        }
    }

    /**
     * Divides a group into two halves, in the dimension in which the centers of the boxes are the furthest apart.
     *
     * @return Start of the second half.
     */
    private int divide(int start, int end) {
        int mid = (start + end) >>> 1;
        int dim = findWidestDimension(start, end);
        // Quickselect
        int from = start;
        int to = end - 1;
        while (from < to) {
            long pivot = getCenter(index[(from + to) >>> 1], dim);
            int i = from;
            int j = to;
            while (i <= j) {
                while (getCenter(index[i], dim) < pivot) {
                    i++;
                }
                while (getCenter(index[j], dim) > pivot) {
                    j--;
                }
                if (i <= j) {
                    int box = index[i];
                    index[i++] = index[j];
                    index[j--] = box;
                }
            }
            if (mid <= j) {
                to = j;
            } else if (mid >= i) {
                from = i;
            } else {
                break;
            }
        }
        return mid;
    }

    private int findWidestDimension(int start, int end) {
        int step = 1 + (end - start) / SAMPLE_SIZE;
        int widest = 0;
        double maxWidth = -1;
        for (int d = 0; d < dims; d++) {
            long min = Long.MAX_VALUE;
            long max = Long.MIN_VALUE;
            for (int i = start; i < end; i += step) {
                long center = getCenter(index[i], d);
                min = Math.min(min, center);
                max = Math.max(max, center);
            }
            // The difference may be larger than Long.MAX_VALUE
            double width = (double) max - min;
            if (width > maxWidth) {
                maxWidth = width;
                widest = d;
            }
        }
        return widest;
    }

    private long getCenter(int box, int dim) {
        int pos = box * keyLen + dim;
        return (boxes[pos] >> 1) + (boxes[pos + dims] >> 1);
    }

    @SuppressWarnings("unchecked")
    private void checkBoxes(int box, int start, int end) {
        for (int i = start; i < end; i++) {
            if (intersects(boxes, box * keyLen, index[i])) {
                onPair.accept((T) values[box], (T) values[index[i]]);
            }
        }
    }

    private boolean intersects(long[] box1, int pos1, int box2) {
        int pos2 = box2 * keyLen;
        for (int d = 0; d < dims; d++) {
            if (box1[pos1 + d] > boxes[pos2 + dims + d] || boxes[pos2 + d] > box1[pos1 + dims + d]) {
                return false;
            }
        }
        return true;
    }
}
