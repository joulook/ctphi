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

package io.github.joulook.ctphi.cli.internal;

/**
 * Makes untrusted text, such as a command-line argument or an exception message, safe to print in
 * a one-line diagnostic.
 */
final class Diagnostics {

    /** The number of code points of the original text that a diagnostic shows at most. */
    static final int MAX_CODE_POINTS = 120;

    private Diagnostics() {
    }

    /**
     * Returns {@code text} in single quotes, made safe for a one-line diagnostic.
     *
     * <p>A backslash is doubled, the quote character is written as {@code \}{@code u0027} so that
     * the quoted text cannot end early, and every character that is not printable (control characters,
     * format characters such as bidirectional overrides, line and paragraph separators, unpaired
     * surrogates, private-use and unassigned code points) is written as {@code \}{@code uXXXX}, one
     * escape per UTF-16 unit. Text longer than {@link #MAX_CODE_POINTS} code points is cut there and
     * followed by {@code ...} and its full length in code points. The result is therefore a single
     * line of bounded length.
     *
     * @param text the text to quote
     * @return the quoted, escaped and possibly shortened text
     */
    static String quote(String text) {
        int length = text.codePointCount(0, text.length());
        int end = length > MAX_CODE_POINTS ? text.offsetByCodePoints(0, MAX_CODE_POINTS) : text.length();
        StringBuilder quoted = new StringBuilder(end + 16).append('\'');
        int i = 0;
        while (i < end) {
            int codePoint = text.codePointAt(i);
            int units = Character.charCount(codePoint);
            if (codePoint == '\\') {
                quoted.append("\\\\");
            } else if (codePoint != '\'' && isPrintable(codePoint)) {
                quoted.appendCodePoint(codePoint);
            } else {
                for (int k = i; k < i + units; k++) {
                    quoted.append(String.format("\\u%04x", (int) text.charAt(k)));
                }
            }
            i += units;
        }
        quoted.append('\'');
        if (end < text.length()) {
            quoted.append("... (").append(length).append(" characters)");
        }
        return quoted.toString();
    }

    /** Returns whether {@code codePoint} can be printed as itself in a one-line diagnostic. */
    private static boolean isPrintable(int codePoint) {
        if (Character.isISOControl(codePoint)) {
            return false;
        }
        switch (Character.getType(codePoint)) {
            case Character.FORMAT:
            case Character.LINE_SEPARATOR:
            case Character.PARAGRAPH_SEPARATOR:
            case Character.SURROGATE:
            case Character.PRIVATE_USE:
            case Character.UNASSIGNED:
                return false;
            default:
                return true;
        }
    }
}
