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

package io.github.joulook.ctphi.frontend.internal;

import io.github.joulook.ctphi.core.api.LimitExceeded;

/** The largest length of an array, which also bounds everything that is numbered by an {@code int}. */
final class Lengths {

    /** The largest length. */
    static final int MAX = Integer.MAX_VALUE - 8;

    private Lengths() {
    }

    /**
     * Returns a length as an {@code int}.
     *
     * @param length the length, not negative
     * @param owner what has the length, with its verb, for the message
     * @param what what is counted, for the message
     * @return the length
     * @throws LimitExceeded of kind {@code MEMORY} if the length is larger than {@link #MAX}
     */
    static int limited(long length, String owner, String what) {
        if (length > MAX) {
            throw new LimitExceeded(LimitExceeded.Kind.MEMORY, owner + " more than " + MAX + " " + what);
        }
        return (int) length;
    }
}
