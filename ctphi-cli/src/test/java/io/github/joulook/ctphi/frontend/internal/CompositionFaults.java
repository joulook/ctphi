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

/** Observes the constructions during a composition or makes one of them fail, for tests in other packages. */
public final class CompositionFaults {

    private CompositionFaults() {
    }

    /**
     * Runs an action in which an {@link AssertionError} is thrown just before one construction of an
     * object of one kind.
     *
     * @param what the kind of object
     * @param number the number of the construction among those of the kind, from 1
     * @param action the action
     */
    public static void before(String what, int number, Runnable action) {
        int[] made = {0};
        watching(what, () -> {
            if (++made[0] == number) {
                throw new AssertionError("injected before " + what + " " + number);
            }
        }, action);
    }

    /**
     * Runs an action and calls {@code seen} just before each construction of an object of one kind.
     *
     * @param what the kind of object
     * @param seen called before each construction
     * @param action the action
     */
    public static void watching(String what, Runnable seen, Runnable action) {
        try {
            Construction.hook = name -> {
                if (name.equals(what)) {
                    seen.run();
                }
            };
            action.run();
        } finally {
            Construction.hook = null;
        }
    }
}
