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
 * A place in a text file: a line and a column, both counted from 1 and exact.
 *
 * <p>A {@link Diagnostic} holds its line and column as {@code int}s. A line or column above
 * {@link Integer#MAX_VALUE} is given there as {@link Integer#MAX_VALUE}, and the message then ends
 * with the exact values, as {@link #messageSuffix} writes them.
 *
 * @param line the line, from 1
 * @param column the column, from 1
 */
public record Position(long line, long column) {

    /**
     * Checks the components.
     *
     * @param line the line, from 1
     * @param column the column, from 1
     * @throws IllegalArgumentException if {@code line} or {@code column} is less than 1
     */
    public Position {
        if (line < 1 || column < 1) {
            throw new IllegalArgumentException("a position counts from 1: line " + line + ", column " + column);
        }
    }

    /**
     * Returns the line as a diagnostic gives it.
     *
     * @return the line, or {@link Integer#MAX_VALUE} if it is larger
     */
    public int diagnosticLine() {
        return (int) Math.min(line, Integer.MAX_VALUE);
    }

    /**
     * Returns the column as a diagnostic gives it.
     *
     * @return the column, or {@link Integer#MAX_VALUE} if it is larger
     */
    public int diagnosticColumn() {
        return (int) Math.min(column, Integer.MAX_VALUE);
    }

    /**
     * Returns what a message about this position ends with: nothing when the line and the column
     * fit an {@code int}, otherwise {@code " (at line L, column C)"} with the exact values.
     *
     * @return the suffix, possibly empty
     */
    public String messageSuffix() {
        if (line <= Integer.MAX_VALUE && column <= Integer.MAX_VALUE) {
            return "";
        }
        return " (at line " + line + ", column " + column + ")";
    }

    /**
     * Returns an error about this position in a file, with the line and column of
     * {@link #diagnosticLine} and {@link #diagnosticColumn} and the message followed by
     * {@link #messageSuffix}.
     *
     * @param code the code of the diagnostic
     * @param file the path of the file, as given on the command line
     * @param message the message
     * @return the diagnostic
     * @throws NullPointerException if {@code code}, {@code file} or {@code message} is null
     * @throws IllegalArgumentException if {@code code} is not a diagnostic code
     */
    public Diagnostic error(String code, String file, String message) {
        if (code == null) {
            throw new NullPointerException("code");
        }
        if (file == null) {
            throw new NullPointerException("file");
        }
        if (message == null) {
            throw new NullPointerException("message");
        }
        return new Diagnostic(Diagnostic.Severity.ERROR, code, file, diagnosticLine(), diagnosticColumn(),
                message + messageSuffix());
    }
}
