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

/** The comparisons of occurrence counts in the state formulas of a clause. */
public enum Comparison {

    /** Less than, written {@code <}. */
    LESS("<"),
    /** Less than or equal, written {@code <=}. */
    LESS_OR_EQUAL("<="),
    /** Equal, written {@code ==}. */
    EQUAL("=="),
    /** Greater than or equal, written {@code >=}. */
    GREATER_OR_EQUAL(">="),
    /** Greater than, written {@code >}. */
    GREATER(">");

    private final String symbol;

    Comparison(String symbol) {
        this.symbol = symbol;
    }

    /**
     * Returns how the comparison is written in a property file.
     *
     * @return the symbol, for example {@code <=}
     */
    public String symbol() {
        return symbol;
    }
}
