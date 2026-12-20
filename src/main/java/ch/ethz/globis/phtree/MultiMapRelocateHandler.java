/*
 * Copyright 2016-2018 Tilmann Zäschke. All Rights Reserved.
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

import ch.ethz.globis.phtree.util.unsynced.ObjectPool;

import java.util.ArrayList;
import java.util.Objects;

/**
 * Moves a single value between entries of a multimap. An entry is either a single value or,
 * if a key has several values, an {@link ArrayList} of values.
 * <p>
 * One instance is reused for all relocations of a multimap to avoid garbage. Like the multimap,
 * it is not thread-safe.
 *
 * @param <T> value type of the multimap
 */
class MultiMapRelocateHandler<T> implements PhTree.RelocateHandler<Object> {

    private final ObjectPool<ArrayList<T>> pool;
    private T value;
    /** Position of the value in the old entry's list, found by canMove(). */
    private int index;

    MultiMapRelocateHandler(ObjectPool<ArrayList<T>> pool) {
        this.pool = pool;
    }

    boolean relocate(PhTree<Object> tree, long[] oldKey, long[] newKey, T value) {
        this.value = value;
        try {
            return tree.relocate(oldKey, newKey, this);
        } finally {
            this.value = null;
        }
    }

    @Override
    public boolean canMove(Object entry) {
        if (entry instanceof ArrayList) {
            index = ((ArrayList<?>) entry).indexOf(value);
            return index >= 0;
        }
        return Objects.equals(value, entry);
    }

    @Override
    public Object remainder(Object entry) {
        if (!(entry instanceof ArrayList)) {
            return null;
        }
        ArrayList<T> list = asList(entry);
        list.remove(index);
        if (list.size() > 1) {
            return list;
        }
        T last = list.get(0);
        list.clear();
        pool.offer(list);
        return last;
    }

    @SuppressWarnings("unchecked")
    @Override
    public Object merge(Object entry) {
        if (entry == null) {
            return value;
        }
        ArrayList<T> list;
        if (entry instanceof ArrayList) {
            list = asList(entry);
        } else {
            list = pool.get();
            list.add((T) entry);
        }
        list.add(value);
        return list;
    }

    @SuppressWarnings("unchecked")
    private ArrayList<T> asList(Object entry) {
        return (ArrayList<T>) entry;
    }
}
