/*
 * Copyright 2026 The ctphi Authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */


package io.github.joulook.ctphi.graph.api;

import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Reservation;

/**
 * The strongly connected components of a graph. Components are numbered from 0 in the order in
 * which the search of {@link Graphs#scc} completes them, so that an edge between two different
 * components always leads to the component with the smaller number.
 *
 * <p>The component numbers, 4 bytes per state, are {@link Accounted} with the budget given to
 * {@link Graphs#scc}; the object has one holder, which closes it. It is immutable apart from its
 * accounting and safe to read from several threads.
 */
public final class Components implements Accounted {

    private final int count;
    private final int[] componentOf;
    private final Reservation storage;

    /**
     * Creates the components; takes ownership of {@code componentOf} and of {@code storage}, which
     * holds its 4 bytes per state.
     *
     * @param count the number of components
     * @param componentOf the component of each state
     * @param storage the reservation of {@code componentOf}
     */
    Components(int count, int[] componentOf, Reservation storage) {
        this.count = count;
        this.componentOf = componentOf;
        this.storage = storage;
    }

    @Override
    public long accountedBytes() {
        return storage.accountedBytes();
    }

    @Override
    public boolean isClosed() {
        return storage.isClosed();
    }

    @Override
    public void close() {
        storage.close();
    }

    /**
     * Returns the number of components.
     *
     * @return the number of components
     */
    public int count() {
        return count;
    }

    /**
     * Returns the number of states of the graph.
     *
     * @return the number of states
     */
    public int stateCount() {
        return componentOf.length;
    }

    /**
     * Returns the component of {@code state}.
     *
     * @param state a state
     * @return its component number, from 0 to {@code count() - 1}
     * @throws IndexOutOfBoundsException if {@code state} is not a state
     */
    public int component(int state) {
        if (state < 0 || state >= componentOf.length) {
            throw new IndexOutOfBoundsException("state " + state + " of a graph with " + componentOf.length
                    + " states");
        }
        return componentOf[state];
    }
}
