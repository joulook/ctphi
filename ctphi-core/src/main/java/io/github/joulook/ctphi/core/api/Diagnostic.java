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

import java.util.regex.Pattern;

/**
 * A coded message about an input: an error that rejects it, or a warning.
 *
 * <p>A diagnostic names the file it is about, and a position in it when it has one. Lines and
 * columns count from 1; the value 0 stands for "no line" or "no column". A line is given only with
 * a file, and a column only with a line. The text of the message is kept as given; writers escape
 * it when they print it.
 *
 * <p>Arguments are checked in one order: null arguments first, in parameter order, then the values.
 *
 * @param severity whether the diagnostic is an error or a warning
 * @param code the stable code of the diagnostic: {@code E} or {@code W}, then one or more groups of
 *     a hyphen and upper-case letters or digits, for example {@code W-TG-COUNT}
 * @param file the path of the file, as given on the command line, or {@code null} when the
 *     diagnostic is about no single file
 * @param line the line, from 1, or 0 for none; 0 when {@code file} is {@code null}
 * @param column the column, from 1, or 0 for none; 0 when {@code line} is 0
 * @param message the message
 */
public record Diagnostic(Severity severity, String code, String file, int line, int column, String message) {

    /** The syntax of a code. */
    private static final Pattern CODE = Pattern.compile("[EW](-[A-Z0-9]+)+");

    /** The two severities of a diagnostic. */
    public enum Severity {
        /** An error: the input is rejected. */
        ERROR,
        /** A warning: the input is accepted, unless warnings are treated as errors. */
        WARNING
    }

    /**
     * Checks the components.
     *
     * @param severity whether the diagnostic is an error or a warning
     * @param code the stable code of the diagnostic: {@code E} or {@code W}, then one or more
     *     groups of a hyphen and upper-case letters or digits, for example {@code W-TG-COUNT}
     * @param file the path of the file, as given on the command line, or {@code null} when the
     *     diagnostic is about no single file
     * @param line the line, from 1, or 0 for none; 0 when {@code file} is {@code null}
     * @param column the column, from 1, or 0 for none; 0 when {@code line} is 0
     * @param message the message
     * @throws NullPointerException if {@code severity}, {@code code} or {@code message} is null
     * @throws IllegalArgumentException if {@code code} is not of the syntax above, {@code line} or
     *     {@code column} is negative, a column is given without a line, or a line without a file
     */
    public Diagnostic {
        if (severity == null) {
            throw new NullPointerException("severity");
        }
        if (code == null) {
            throw new NullPointerException("code");
        }
        if (message == null) {
            throw new NullPointerException("message");
        }
        if (!CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("not a diagnostic code: " + code);
        }
        if (line < 0 || column < 0) {
            throw new IllegalArgumentException("negative line " + line + " or column " + column);
        }
        if (line == 0 && column != 0) {
            throw new IllegalArgumentException("a column without a line");
        }
        if (file == null && line != 0) {
            throw new IllegalArgumentException("a line without a file");
        }
    }
}
