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

/**
 * Bytes of a file that are not well-formed UTF-8: a malformed or overlong sequence, an encoded
 * surrogate, or a value above U+10FFFF. It ends the reading of the file. It carries no stack trace.
 */
final class EncodingError extends Exception {

    private static final long serialVersionUID = 1L;

    private final long line;
    private final long column;
    private final int value;

    /**
     * Creates the error.
     *
     * @param line the line of the first byte of the bad sequence, from 1
     * @param column the column of that byte, from 1
     * @param value that byte, from 0 to 255
     * @throws IllegalArgumentException if a position is less than 1, or {@code value} is not a byte
     */
    EncodingError(long line, long column, int value) {
        super(null, null, false, false);
        if (line < 1 || column < 1 || value < 0 || value > 0xFF) {
            throw new IllegalArgumentException("line " + line + ", column " + column + ", byte " + value);
        }
        this.line = line;
        this.column = column;
        this.value = value;
    }

    /**
     * Returns the line of the first byte of the bad sequence.
     *
     * @return the line, from 1
     */
    long line() {
        return line;
    }

    /**
     * Returns the column of the first byte of the bad sequence.
     *
     * @return the column, from 1
     */
    long column() {
        return column;
    }

    /**
     * Returns the first byte of the bad sequence.
     *
     * @return the byte, from 0 to 255
     */
    int value() {
        return value;
    }
}
