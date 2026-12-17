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

package io.github.joulook.ctphi.cli.internal.report;

/** The semantics in which a check's verdict is stated. */
public enum Semantics {
    /** Integer time. */
    INTEGER("integer", "integer"),
    /** Tick semantics, for a raw {@code clauseS} on a network. */
    TICK("tick", "tick (raw clauseS on network)"),
    /** Identity semantics of register names. */
    IDENTITY("identity", "identity names"),
    /** Raw register names. */
    RAW("raw", "raw names");

    private final String id;
    private final String text;

    Semantics(String id, String text) {
        this.id = id;
        this.text = text;
    }

    /**
     * Returns the name of the semantics in the JSON report.
     *
     * @return {@code integer}, {@code tick}, {@code identity} or {@code raw}
     */
    public String id() {
        return id;
    }

    /**
     * Returns the words that name the semantics in the text report.
     *
     * @return the text form
     */
    public String text() {
        return text;
    }
}
