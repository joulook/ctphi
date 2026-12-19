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

package io.github.joulook.ctphi.syntax.internal;

import io.github.joulook.ctphi.core.api.Position;

/**
 * Text that ends the parsing of the file, at a position: text that is not in the syntax of the
 * file, or a number with more digits than a number may have. The parser reports the two with
 * different codes. It carries no stack trace.
 */
final class SyntaxError extends Exception {

    private static final long serialVersionUID = 1L;

    /** Where the text is. */
    private final transient Position position;
    /** Whether the error is a number that is too long, rather than text outside the grammar. */
    private final boolean numberLength;

    /**
     * Creates an error of text outside the grammar.
     *
     * @param position where the text is
     * @param message the message of the diagnostic
     * @throws NullPointerException if an argument is null
     */
    SyntaxError(Position position, String message) {
        this(position, message, false);
    }

    /**
     * Creates the error of a number with more digits than a number may have.
     *
     * @param position where the number begins
     * @param digits the number of digits of the number
     * @return the error
     * @throws NullPointerException if {@code position} is null
     */
    static SyntaxError numberLength(Position position, long digits) {
        return new SyntaxError(position, Messages.numberLength(digits), true);
    }

    private SyntaxError(Position position, String message, boolean numberLength) {
        super(message, null, false, false);
        if (position == null) {
            throw new NullPointerException("position");
        }
        if (message == null) {
            throw new NullPointerException("message");
        }
        this.position = position;
        this.numberLength = numberLength;
    }

    /**
     * Tells whether the error is a number with more digits than a number may have.
     *
     * @return true for a number that is too long, false for text outside the grammar
     */
    boolean isNumberLength() {
        return numberLength;
    }

    /**
     * Returns where the text is.
     *
     * @return the position
     */
    Position position() {
        return position;
    }
}
