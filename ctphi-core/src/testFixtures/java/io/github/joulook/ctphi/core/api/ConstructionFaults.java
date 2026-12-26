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
 * Makes the construction of an automaton, a network or a network declaration fail, for tests in
 * other modules.
 */
public final class ConstructionFaults {

    private ConstructionFaults() {
    }

    /**
     * Runs an action in which an {@link AssertionError} is thrown just before every construction of
     * one kind of object.
     *
     * @param what {@code "automaton"}, {@code "network"} or {@code "network declaration"}
     * @param action the action
     */
    public static void before(String what, Runnable action) {
        try {
            if (what.equals("automaton")) {
                AutomatonBuilder.constructionHook = () -> fail(what);
            } else {
                NetworkDeclaration.constructionHook = made -> {
                    if (made.equals(what)) {
                        fail(what);
                    }
                };
            }
            action.run();
        } finally {
            AutomatonBuilder.constructionHook = null;
            NetworkDeclaration.constructionHook = null;
        }
    }

    private static void fail(String what) {
        throw new AssertionError("injected before the " + what);
    }
}
