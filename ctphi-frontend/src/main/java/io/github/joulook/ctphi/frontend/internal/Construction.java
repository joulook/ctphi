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

import java.util.function.Consumer;

/** A hook by which tests make the construction of an object fail. */
public final class Construction {

    /** Called with the name of each object about to be constructed; null except in tests of this package. */
    static Consumer<String> hook;

    private Construction() {
    }

    /**
     * Runs the hook, if a test set one.
     *
     * @param what the name of the object about to be constructed
     */
    public static void before(String what) {
        Consumer<String> current = hook;
        if (current != null) {
            current.accept(what);
        }
    }
}
