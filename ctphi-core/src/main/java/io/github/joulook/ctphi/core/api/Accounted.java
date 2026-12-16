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


package io.github.joulook.ctphi.core.api;

/**
 * An object that holds memory accounted with a {@link Budget}, through a {@link Reservation}.
 *
 * <p>It has one holder, which closes it exactly once when it drops it; {@link #close} gives the
 * bytes back to the budget. Others may borrow it to read it, and the holder closes it only after
 * they have finished. A closed object must not be used again: the computations that the contract
 * of {@link Budget} lists refuse a closed input with {@link IllegalStateException}, accessors and
 * the methods of {@link Object} do not check, and other operations check as each documents.
 * Closing is idempotent. For example:
 *
 * <pre>{@code
 * try (Dtg graph = builder.build(); StateSet divergent = Graphs.div(graph, budget)) {
 *     // read the graph and the set
 * }
 * }</pre>
 */
public interface Accounted extends AutoCloseable {

    /**
     * Returns the number of bytes this object holds accounted.
     *
     * @return the accounted bytes; 0 once closed
     */
    long accountedBytes();

    /**
     * Returns whether the object is closed.
     *
     * @return true once {@link #close} has been called
     */
    boolean isClosed();

    /** Gives the accounted bytes back to the budget. Does nothing if already closed. */
    @Override
    void close();
}
