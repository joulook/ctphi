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
 * A number as written in a file, at its position: an exact integer, or {@code inf} or
 * {@code -inf}. Which values a place admits is checked by the type that holds the literal.
 *
 * @param value the value
 * @param position the position of the number
 */
public record Literal(Ext value, Position position) implements Positioned {

    /**
     * Checks the components.
     *
     * @param value the value
     * @param position the position of the number
     * @throws NullPointerException if {@code value} or {@code position} is null
     */
    public Literal {
        PropertyArgs.nonNull(value, "value");
        PropertyArgs.nonNull(position, "position");
    }
}
