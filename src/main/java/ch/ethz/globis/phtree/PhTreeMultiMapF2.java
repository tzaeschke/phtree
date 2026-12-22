/*
 * Copyright 2011-2016 ETH Zurich. All Rights Reserved.
 * Copyright 2016-2018 Tilmann Zäschke. All Rights Reserved.
 * Copyright 2019 Improbable Worlds Limited. All rights reserved.
 * Copyright 2022-2023 Tilmann Zäschke. All rights reserved.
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
package ch.ethz.globis.phtree;

import ch.ethz.globis.phtree.PhTree.PhExtent;
import ch.ethz.globis.phtree.PhTree.PhKnnQuery;
import ch.ethz.globis.phtree.PhTree.PhQuery;
import ch.ethz.globis.phtree.pre.PreProcessorPointF;
import ch.ethz.globis.phtree.util.*;
import ch.ethz.globis.phtree.util.unsynced.ObjectPool;

import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * k-dimensional index (quad-/oct-/n-tree). Supports key/value pairs.
 * <p>
 * The multimap allows, unlike plain PH-Trees, to store more than one value per
 * coordinate.
 * While this multimap allows multiple identical key/value pairs, the API is optimized for the assumption that
 * key/value pairs are unique, i.e. either the key or the value of any given pair is different.
 * The implication is that API methods that have to match key/value paris, such as `putIfAbsent()` or `update()` will
 * process (or return) at most one existing pair or value. This does not affect query methods which will always return
 * all matching pairs.
 * <p>
 * This PhTreeMultiMapF2 uses a different approach than PhTreeMultiMapF.
 * PhTreeMultiMapF2 stores either directly a value per coordinate or, if more than one value needs to be stored,
 * a collection (list) of value at a given coordinate.
 *
 * @param <T> The value type of the tree
 * @author ztilmann (Tilmann Zaeschke)
 */
public class PhTreeMultiMapF2<T> {

    public static final int DEFAULT_SIZE = 2;
    private final PhTree<Object> pht;
    private final PreProcessorPointF pre;
    private final ObjectPool<ArrayList<T>> pool = ObjectPool.create(10, () -> new ArrayList<>(DEFAULT_SIZE));
    private final MultiMapRelocateHandler<T> relocateHandler = new MultiMapRelocateHandler<>(pool);
    /** Reused by update(), because relocate() does not keep a reference to the old key. */
    private final long[] oldKeyBuffer;
    private int size = 0;

    protected PhTreeMultiMapF2(int dim, PreProcessorPointF pre) {
        this.pht = PhTree.create(dim);
        this.pre = pre;
        this.oldKeyBuffer = new long[dim];
    }

    protected PhTreeMultiMapF2(PhTree<Object> tree) {
        this.pht = tree;
        this.pre = new PreProcessorPointF.IEEE();
        this.oldKeyBuffer = new long[tree.getDim()];
    }

    /**
     * Create a new tree with the specified number of dimensions.
     *
     * @param dim number of dimensions
     * @param <T> value type of the tree
     * @return PhTreeMultiMapF2
     */
    public static <T> PhTreeMultiMapF2<T> create(int dim) {
        return new PhTreeMultiMapF2<>(dim, new PreProcessorPointF.IEEE());
    }

    /**
     * Create a new tree with the specified number of dimensions and a custom
     * preprocessor.
     *
     * @param dim number of dimensions
     * @param pre The preprocessor to be used
     * @param <T> value type of the tree
     * @return PhTreeMultiMapF2
     */
    public static <T> PhTreeMultiMapF2<T> create(int dim, PreProcessorPointF pre) {
        return new PhTreeMultiMapF2<>(dim, pre);
    }

    /**
     * @return the number of entries in the tree
     */
    public int size() {
        return size;
    }

    /**
     * Insert an entry associated with a k dimensional key + value.
     *
     * @param key   the key to store the value to store
     * @param value the value, must not be {@code null}
     * @return `true` (this implementation allows duplicate key/value entries)
     * @throws NullPointerException if the value is {@code null}
     * @throws IllegalArgumentException if a key has the wrong number of dimensions
     */
    public boolean put(double[] key, T value) {
        Objects.requireNonNull(value);
        pht.compute(pre(key), (keyInternal, entry) -> {
            if (entry == null) {
                return value;
            }
            ArrayList<T> list;
            if (entry instanceof ArrayList) {
                list = asList(entry);
            } else {
                list = newList();
                list.add(asT(entry));
            }
            list.add(value);
            return list;
        });
        size++;
        return true;
    }

    /**
     * @param key   key
     * @param value the value
     * @return true if the key exists in the tree
     */
    public boolean contains(double[] key, T value) {
        Object v = pht.get(pre(key));
        if (v != null) {
            if (v instanceof ArrayList) {
                return asList(v).contains(value);
            }
            return Objects.equals(value, v);
        }
        return false;
    }

    /**
     * @param key the key
     * @return an immutable list of the values associated with the key, empty if the key was not found.
     * The result is only valid until the next change to the tree.
     */
    public Iterable<T> get(double[] key) {
        Object v = pht.get(pre(key));
        if (v instanceof ArrayList) {
            return Collections.unmodifiableList(asList(v));
        } else if (v == null) {
            return Collections.emptyList();
        }
        return Collections.singletonList(asT(v));
    }

    /**
     * @param key key
     * @return {@code true} if the value was removed
     * @see Map#remove(Object)
     */
    public Iterable<T> remove(double[] key) {
        Object v = pht.remove(pre(key));
        if (v instanceof ArrayList) {
            ArrayList<T> list = asList(v);
            size -= list.size();
            return list;
        }
        if (v == null) {
            return Collections.emptyList();
        }
        size--;
        ArrayList<T> list = new ArrayList<>(1);
        list.add(asT(v));
        return list;
    }

    /**
     * @param key   key
     * @param value value
     * @return {@code true} if the value was removed
     * @see Map#remove(Object, Object)
     */
    public boolean remove(double[] key, T value) {
        MutableInt i = new MutableInt(0);
        pht.computeIfPresent(pre(key), (keyInternal, entry) -> {
            if (entry == null) {
                return null;
            }
            if (entry instanceof ArrayList) {
                ArrayList<T> list = asList(entry);
                if (list.remove(value)) {
                    i.inc();
                }
                if (list.size() == 1) {
                    T v = list.get(0);
                    list.clear();
                    pool.offer(list);
                    return v;
                }
                return list;
            } else {
                if (Objects.equals(value, entry)) {
                    i.inc();
                    return null;
                }
                return entry;
            }
        });
        size -= i.get();
        return i.get() > 0;
    }

    /**
     * @return an iterator over all elements in the tree
     */
    public PhExtentF<T> queryExtent() {
        return new PhExtentF<>(pht.queryExtent(), pht.getDim(), pre);
    }

    /**
     * Performs a rectangular window query. The parameters are the min and max keys
     * which contain the minimum respectively the maximum keys in every dimension.
     *
     * @param min Minimum values
     * @param max Maximum values
     * @return Result iterator.
     */
    public PhQueryF<T> query(double[] min, double[] max) {
        long[] lMin = new long[min.length];
        long[] lMax = new long[max.length];
        pre.pre(min, lMin);
        pre.pre(max, lMax);
        return new PhQueryF<>(pht.query(lMin, lMax), pht.getDim(), pre);
    }

    /**
     * Find all entries within a given distance from a center point.
     *
     * @param dist   Maximum distance
     * @param center Center point
     * @return All entries with at most distance `dist` from `center`.
     */
    public PhRangeQueryF<T> rangeQuery(double dist, double... center) {
        return rangeQuery(dist, PhDistanceF.THIS, center);
    }

    /**
     * Find all entries within a given distance from a center point.
     *
     * @param dist         Maximum distance
     * @param optionalDist Distance function, optional, can be `null`.
     * @param center       Center point
     * @return All entries with at most distance `dist` from `center`.
     */
    public PhRangeQueryF<T> rangeQuery(double dist, PhDistance optionalDist, double... center) {
        if (optionalDist == null) {
            optionalDist = PhDistanceF.THIS;
        }
        long[] lKey = new long[center.length];
        pre.pre(center, lKey);
        PhRangeQuery<Object> iter = pht.rangeQuery(dist, optionalDist, lKey);
        return new PhRangeQueryF<>(iter, pht, pre);
    }

    public int getDim() {
        return pht.getDim();
    }

    /**
     * Locate nearest neighbours for a given point in space.
     *
     * @param nMin number of entries to be returned. More entries may or may not be
     *             returned if several points have the same distance.
     * @param key  the center point
     * @return List of neighbours.
     */
    public PhKnnQueryF<T> nearestNeighbour(int nMin, double... key) {
        long[] lKey = new long[key.length];
        pre.pre(key, lKey);
        PhKnnQuery<Object> iter = pht.nearestNeighbour(nMin, PhDistanceF.THIS, null, lKey);
        return new PhKnnQueryF<>(iter, pht.getDim(), pre);
    }

    /**
     * Locate nearest neighbours for a given point in space.
     *
     * @param nMin number of entries to be returned. More entries may or may not be
     *             returned if several points have the same distance.
     * @param dist Distance function. Note that the distance function should be
     *             compatible with the preprocessor of the tree.
     * @param key  the center point
     * @return KNN query iterator.
     */
    public PhKnnQueryF<T> nearestNeighbour(int nMin, PhDistance dist, double... key) {
        long[] lKey = new long[key.length];
        pre.pre(key, lKey);
        PhKnnQuery<Object> iter = pht.nearestNeighbour(nMin, dist, null, lKey);
        return new PhKnnQueryF<>(iter, pht.getDim(), pre);
    }

    /**
     * Move a value from one key to another. Other values stored at the old key stay there,
     * and the value is added to any values that are already stored at the new key.
     *
     * @param oldKey old key
     * @param value  value
     * @param newKey new key
     * @return {@code true} if the value was found at the old key and moved, otherwise {@code false}.
     * @throws IllegalArgumentException if a key has the wrong number of dimensions
     */
    public boolean update(double[] oldKey, T value, double[] newKey) {
        return relocateHandler.relocate(pht, pre(oldKey, oldKeyBuffer), pre(newKey), value);
    }

    /**
     * Same as {@link #query(double[], double[])}, except that it returns a list
     * instead of an iterator. This may be faster for small result sets.
     *
     * @param min min values
     * @param max max values
     * @return List of query results
     */
    public List<PhEntryF<T>> queryAll(double[] min, double[] max) {
        return queryAll(min, max, Integer.MAX_VALUE, null, e -> new PhEntryF<>(pre.post(e.getKey()), e.getValue()));
    }

    /**
     * Same as {@link PhTreeMultiMapF2#queryAll(double[], double[])}, except that it
     * also accepts a limit for the result size, a filter and a mapper.
     *
     * @param min        min key
     * @param max        max key
     * @param maxResults maximum result count, i.e. the maximum number of values
     * @param filter     filter object (optional)
     * @param mapper     mapper object (optional)
     * @param <R>        value type
     * @return List of query results
     */
    public <R> List<R> queryAll(double[] min, double[] max, int maxResults, PhFilter filter, PhMapper<T, R> mapper) {
        long[] lUpp = new long[min.length];
        long[] lLow = new long[max.length];
        pre.pre(min, lLow);
        pre.pre(max, lUpp);

        ArrayList<R> list = new ArrayList<>();
        for (PhEntry<Object> entry : pht.queryAll(lLow, lUpp, maxResults, filter, PhMapper.PVENTRY())) {
            if (list.size() >= maxResults) {
                break;
            }
            if (entry.getValue() instanceof ArrayList) {
                for (T value : asList(entry.getValue())) {
                    if (list.size() >= maxResults) {
                        break;
                    }
                    list.add(mapper.map(new PhEntry<>(entry.getKey(), value)));
                }
            } else {
                list.add(mapper.map(new PhEntry<>(entry.getKey(), asT(entry.getValue()))));
            }
        }
        return list;
    }

    /**
     * Clear the tree.
     */
    public void clear() {
        pht.clear();
        size = 0;
    }

    /**
     * @return the internal PhTree that backs this PhTreeF.
     */
    public PhTree<Object> getInternalTree() {
        return pht;
    }

    /**
     * @return the preprocessor of this tree.
     */
    public PreProcessorPointF getPreprocessor() {
        return pre;
    }

    /**
     * @return A string tree view of all entries in the tree.
     * @see PhTree#toStringTree()
     */
    public String toStringTree() {
        return pht.toStringTree();
    }

    @Override
    public String toString() {
        return pht.toString();
    }

    public PhTreeStats getStats() {
        return pht.getStats();
    }

    /**
     * Insert key/value if key/value pair does not exist yet.
     *
     * @param key   key
     * @param value new value
     * @return current value or null if there was no association.
     * @see Map#putIfAbsent(Object, Object)
     */
    public T putIfAbsent(double[] key, T value) {
        MutableRef<T> ref = new MutableRef<>();
        compute(key, value, (k, v) -> v == null ? value : ref.set(v).get());
        return ref.get();
    }

    /**
     * Replaces an existing entry with a new value.
     *
     * @param key      key
     * @param oldValue old value
     * @param newValue new value
     * @return {@code true} if the value was replaced
     * @see Map#replace(Object, Object, Object)
     */
    public boolean replace(double[] key, T oldValue, T newValue) {
        return computeIfPresent(key, oldValue, (doubles, t) -> newValue) != null;
    }

    /**
     * @param key             key
     * @param value           value
     * @param mappingFunction mapping function
     * @return new value or null if none is associated
     * @see Map#computeIfAbsent(Object, Function)
     */
    public T computeIfAbsent(double[] key, T value, Function<double[], ? extends T> mappingFunction) {
        MutableRef<T> ref = new MutableRef<>();
        compute(key, value, (k, v) -> v == null ? ref.set(mappingFunction.apply(k)).get() : v);
        return ref.get();
    }

    /**
     * @param key               key
     * @param value             value
     * @param remappingFunction mapping function
     * @return new value or null if none is associated
     * @see Map#computeIfPresent(Object, BiFunction)
     */
    public T computeIfPresent(double[] key, T value, BiFunction<double[], ? super T, ? extends T> remappingFunction) {
        return compute(key, value, (k, v) -> v == null ? null : remappingFunction.apply(k, v));
    }

    /**
     * @param key               key
     * @param value             value
     * @param remappingFunction mapping function
     * @return new value or null if none is associated
     * @see Map#compute(Object, BiFunction)
     */
    public T compute(double[] key, T value, BiFunction<double[], ? super T, ? extends T> remappingFunction) {
        MutableRef<T> ref = new MutableRef<>();
        MutableInt delta = new MutableInt(0);
        pht.compute(pre(key), (keyInternal, entry) -> {
            if (entry instanceof ArrayList) {
                ArrayList<T> list = asList(entry);
                ListIterator<T> it = list.listIterator();
                while (it.hasNext()) {
                    T valueOld = it.next();
                    if (Objects.equals(value, valueOld)) {
                        T valueNew = remappingFunction.apply(key, valueOld);
                        if (valueNew != null) {
                            it.set(valueNew);
                            ref.set(valueNew);
                            return list;
                        }
                        it.remove();
                        delta.dec();
                        if (list.size() == 1) {
                            T v = list.get(0);
                            list.clear();
                            pool.offer(list);
                            return v;
                        }
                        return list;
                    }
                }
                T valueNew = remappingFunction.apply(key, null);
                if (valueNew != null) {
                    list.add(valueNew);
                    ref.set(valueNew);
                    delta.inc();
                }
                return list.isEmpty() ? null : list;
            } else {
                // The key has no value or a single value.
                boolean isMatch = entry != null && Objects.equals(value, entry);
                T valueNew = remappingFunction.apply(key, isMatch ? asT(entry) : null);
                ref.set(valueNew);
                if (isMatch) {
                    // Replace or remove the value.
                    if (valueNew == null) {
                        delta.dec();
                    }
                    return valueNew;
                }
                if (valueNew == null) {
                    return entry;
                }
                delta.inc();
                if (entry == null) {
                    return valueNew;
                }
                ArrayList<T> list = newList();
                list.add(asT(entry));
                list.add(valueNew);
                return list;
            }
        });
        this.size += delta.get();
        return ref.get();
    }

    private long[] pre(double[] key) {
        return pre(key, new long[oldKeyBuffer.length]);
    }

    private long[] pre(double[] key, long[] result) {
        if (key.length != result.length) {
            throw new IllegalArgumentException(
                    "Wrong number of dimensions: " + key.length + ", expected: " + result.length);
        }
        pre.pre(key, result);
        return result;
    }

    @SuppressWarnings("unchecked")
    private ArrayList<T> asList(Object obj) {
        return (ArrayList<T>) obj;
    }

    @SuppressWarnings("unchecked")
    private T asT(Object obj) {
        return (T) obj;
    }

    private ArrayList<T> newList() {
        return pool.get();
    }

    /**
     * Iterator class for floating point keys.
     *
     * @param <T> value type
     */
    public static class PhIteratorF<T> implements PhIteratorBase<T, PhEntryF<T>> {
        protected final PreProcessorPointF pre;
        private final PhIteratorBase<Object, ? extends PhEntry<Object>> iter;
        private final PhEntryF<T> buffer;
        // For storing non-list entries
        private final ArrayList<T> bufferList = new ArrayList<>();
        private PhEntry<Object> internalEntry;
        private ArrayList<T> currentList;
        private int pos = Integer.MAX_VALUE;

        protected PhIteratorF(PhIteratorBase<Object, ? extends PhEntry<Object>> iter, int dims, PreProcessorPointF pre) {
            this.iter = iter;
            this.pre = pre;
            this.buffer = new PhEntryF<>(new double[dims], null);
            this.bufferList.add(null); // empty entry
            findNextInternal();
        }

        private void findNext() {
            if (pos < currentList.size()) {
                return;
            }
            findNextInternal();
        }

        @SuppressWarnings("unchecked")
        private void findNextInternal() {
            if (iter.hasNext()) {
                internalEntry = iter.nextEntryReuse();
                pos = 0;
                if (internalEntry.getValue() instanceof ArrayList) {
                    currentList = (ArrayList<T>) internalEntry.getValue();
                } else {
                    bufferList.set(0, (T) internalEntry.getValue());
                    currentList = bufferList;
                }
                return;
            }
            pos = Integer.MAX_VALUE; // end of iterator
        }

        private T getNextValue() {
            return currentList.get(pos++);
        }

        @Override
        public boolean hasNext() {
            return pos < Integer.MAX_VALUE;
        }

        @Override
        public T next() {
            return nextValue();
        }

        @Override
        public PhEntryF<T> nextEntry() {
            checkNext();
            pre.post(internalEntry.getKey(), buffer.getKey());
            buffer.setValue(getNextValue());
            PhEntryF<T> ret = new PhEntryF<>(buffer.getKey().clone(), buffer.getValue());
            findNext();
            return ret;
        }

        @Override
        public PhEntryF<T> nextEntryReuse() {
            checkNext();
            pre.post(internalEntry.getKey(), buffer.getKey());
            buffer.setValue(getNextValue());
            findNext();
            return buffer;
        }

        @Override
        public T nextValue() {
            checkNext();
            T value = getNextValue();
            findNext();
            return value;
        }

        @Override
        public void remove() {
            throw new UnsupportedOperationException();
        }

        protected PhIteratorF<T> reset() {
            pos = Integer.MAX_VALUE;
            findNextInternal();
            return this;
        }

        private void checkNext() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
        }
    }

    /**
     * Extent iterator class for floating point keys.
     *
     * @param <T> value type
     */
    public static class PhExtentF<T> extends PhIteratorF<T> {
        private final PhExtent<Object> iter;

        protected PhExtentF(PhExtent<Object> iter, int dims, PreProcessorPointF pre) {
            super(iter, dims, pre);
            this.iter = iter;
        }

        /**
         * Restarts the extent iterator.
         *
         * @return this
         */
        @Override
        public PhExtentF<T> reset() {
            iter.reset();
            super.reset();
            return this;
        }
    }

    /**
     * Query iterator class for floating point keys.
     *
     * @param <T> value type
     */
    public static class PhQueryF<T> extends PhIteratorF<T> {
        private final long[] lMin;
        private final long[] lMax;
        private final PhQuery<Object> q;

        protected PhQueryF(PhQuery<Object> iter, int dims, PreProcessorPointF pre) {
            super(iter, dims, pre);
            q = iter;
            lMin = new long[dims];
            lMax = new long[dims];
        }

        /**
         * Restarts the query with a new query rectangle.
         *
         * @param lower minimum values of query rectangle
         * @param upper maximum values of query rectangle
         */
        public void reset(double[] lower, double[] upper) {
            pre.pre(lower, lMin);
            pre.pre(upper, lMax);
            q.reset(lMin, lMax);
            super.reset();
        }
    }

    /**
     * Nearest neighbor query iterator class for floating point keys.
     *
     * @param <T> value type
     */
    public static class PhKnnQueryF<T> implements PhIteratorBase<T, PhEntryDistF<T>> {
        private final PreProcessorPointF pre;
        private final PhKnnQuery<Object> iter;
        private final PhEntryDistF<T> buffer;
        private final ArrayList<T> bufferList = new ArrayList<>();
        private PhEntryDist<Object> internalEntry;
        private ArrayList<T> currentList;
        private int pos = Integer.MAX_VALUE;

        protected PhKnnQueryF(PhKnnQuery<Object> iter, int dims, PreProcessorPointF pre) {
            this.iter = iter;
            this.pre = pre;
            this.buffer = new PhEntryDistF<>(new double[dims], null, Double.NaN);
            this.bufferList.add(null);
            findNextInternal();
        }

        private void findNextKnn() {
            if (pos < currentList.size()) {
                return;
            }
            findNextInternal();
        }

        @SuppressWarnings("unchecked")
        private void findNextInternal() {
            if (iter.hasNext()) {
                internalEntry = iter.nextEntryReuse();
                pos = 0;
                if (internalEntry.getValue() instanceof ArrayList) {
                    currentList = (ArrayList<T>) internalEntry.getValue();
                } else {
                    bufferList.set(0, (T) internalEntry.getValue());
                    currentList = bufferList;
                }
                return;
            }
            pos = Integer.MAX_VALUE; // end of iterator
        }

        private T getNextValue() {
            return currentList.get(pos++);
        }

        @Override
        public boolean hasNext() {
            return pos < Integer.MAX_VALUE;
        }

        @Override
        public T next() {
            return nextValue();
        }

        @Override
        public PhEntryDistF<T> nextEntry() {
            checkNextKnn();
            pre.post(internalEntry.getKey(), buffer.getKey());
            buffer.setDist(internalEntry.dist());
            buffer.setValue(getNextValue());
            PhEntryDistF<T> ret = new PhEntryDistF<>(buffer.getKey().clone(), buffer.getValue(), buffer.dist());
            findNextKnn();
            return ret;
        }

        @Override
        public PhEntryDistF<T> nextEntryReuse() {
            checkNextKnn();
            pre.post(internalEntry.getKey(), buffer.getKey());
            buffer.setDist(internalEntry.dist());
            buffer.setValue(getNextValue());
            findNextKnn();
            return buffer;
        }

        @Override
        public T nextValue() {
            checkNextKnn();
            T value = getNextValue();
            findNextKnn();
            return value;
        }

        private void checkNextKnn() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
        }

        /**
         * Restarts the query with a new center point.
         *
         * @param nMin   new minimum result count, often called 'k'
         * @param dist   new distance function. Using 'null' will result in reusing the
         *               previous distance function.
         * @param center new center point
         * @return this
         */
        public PhKnnQueryF<T> reset(int nMin, PhDistance dist, double[] center) {
            pos = Integer.MAX_VALUE;
            long[] lCenter = new long[center.length];
            pre.pre(center, lCenter);
            iter.reset(nMin, dist, lCenter);
            findNextInternal();
            return this;
        }
    }

    /**
     * Range query iterator class for floating point keys.
     *
     * @param <T> value type
     */
    public static class PhRangeQueryF<T> extends PhIteratorF<T> {
        private final long[] lCenter;
        private final PhRangeQuery<Object> q;

        protected PhRangeQueryF(PhRangeQuery<Object> iter, PhTree<Object> tree, PreProcessorPointF pre) {
            super(iter, tree.getDim(), pre);
            this.q = iter;
            this.lCenter = new long[tree.getDim()];
        }

        /**
         * Restarts the query with a new center point and range.
         *
         * @param range  new range
         * @param center new center point
         * @return this
         */
        public PhRangeQueryF<T> reset(double range, double... center) {
            pre.pre(center, lCenter);
            q.reset(range, lCenter);
            super.reset();
            return this;
        }
    }
}
