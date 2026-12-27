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

/** Makes the construction of one automaton, but not of those before it, fail. */
public final class LaterConstructionFaults {

    private LaterConstructionFaults() {
    }

    /**
     * Runs an action in which an {@link AssertionError} is thrown just before the construction of
     * one automaton.
     *
     * @param number the number of the automaton among those built by the action, from 1
     * @param action the action
     */
    public static void beforeAutomaton(int number, Runnable action) {
        int[] built = {0};
        try {
            AutomatonBuilder.constructionHook = () -> {
                if (++built[0] == number) {
                    throw new AssertionError("injected before automaton " + number);
                }
            };
            action.run();
        } finally {
            AutomatonBuilder.constructionHook = null;
        }
    }
}
