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
 * Takes the diagnostics of a reader as they become final. The holder of the sink keeps and
 * accounts them; the reader keeps none after it has given them.
 */
@FunctionalInterface
public interface DiagnosticSink {

    /**
     * Takes one diagnostic.
     *
     * @param diagnostic the diagnostic
     * @throws NullPointerException if {@code diagnostic} is null
     * @throws LimitExceeded if keeping it would exceed the memory limit of the holder's budget
     */
    void report(Diagnostic diagnostic);
}
