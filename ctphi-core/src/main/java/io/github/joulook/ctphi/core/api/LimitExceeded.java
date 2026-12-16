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
 * Thrown when a computation stops because a limit of its {@link Budget} is reached: too many
 * states, too much accounted memory, or the deadline. It is one of the two exceptions that the
 * algorithms of ctphi raise on purpose; the other is {@link Interrupted}.
 */
public final class LimitExceeded extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The kinds of limit. */
    public enum Kind {
        /** The number of states. */
        STATES,
        /** The accounted memory, or a size that does not fit the storage of a graph. */
        MEMORY,
        /** The deadline. */
        TIME
    }

    /** The limit that was reached. */
    private final Kind kind;

    /**
     * Creates the exception.
     *
     * @param kind the limit that was reached
     * @param message the detail message
     * @throws NullPointerException if {@code kind} is null
     */
    public LimitExceeded(Kind kind, String message) {
        super(message);
        if (kind == null) {
            throw new NullPointerException("kind");
        }
        this.kind = kind;
    }

    /**
     * Returns the limit that was reached.
     *
     * @return the kind of limit
     */
    public Kind kind() {
        return kind;
    }
}
