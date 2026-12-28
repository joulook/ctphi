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

package io.github.joulook.ctphi.replay.internal;

/**
 * How the messages of this module quote names and paths: as the other readers cut a name and as the
 * command line quotes a path. Both rules are written again here, since neither is part of a public
 * interface; a test of the command-line module compares the results.
 */
public final class Texts {

    /** The most characters of a name or word that a message quotes. */
    static final int LENGTH = 32;

    private Texts() {
    }

    /**
     * Returns a name as a message quotes it: whole if it has at most {@value #LENGTH} code points,
     * otherwise its first {@value #LENGTH} code points followed by {@code ...}.
     *
     * @param name the name
     * @return the name, possibly cut
     */
    public static String cut(String name) {
        int end = 0;
        for (int kept = 0; kept < LENGTH && end < name.length(); kept++) {
            end += Character.charCount(name.codePointAt(end));
        }
        return end == name.length() ? name : name.substring(0, end) + "...";
    }

    /**
     * Returns a path in apostrophes, never shortened: a backslash is doubled, and an apostrophe and
     * every character that cannot be printed as itself on one line is written as {@code \}{@code u} and
     * four hexadecimal digits for each of its UTF-16 units.
     *
     * @param path the path
     * @return the quoted path
     */
    public static String quotePath(String path) {
        StringBuilder quoted = new StringBuilder(path.length() + 16).append('\'');
        int units;
        for (int i = 0; i < path.length(); i += units) {
            int codePoint = path.codePointAt(i);
            units = Character.charCount(codePoint);
            if (codePoint == '\\') {
                quoted.append("\\\\");
            } else if (codePoint != '\'' && isPrintable(codePoint)) {
                quoted.appendCodePoint(codePoint);
            } else {
                for (int k = i; k < i + units; k++) {
                    quoted.append(String.format("\\u%04x", (int) path.charAt(k)));
                }
            }
        }
        return quoted.append('\'').toString();
    }

    private static boolean isPrintable(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
                    Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED -> false;
            default -> true;
        };
    }
}
