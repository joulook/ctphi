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
 * A name as written in a file: a letter or underscore, then letters, digits and underscores, all
 * ASCII, at its position. Whether a name is reserved is a check of the reader, not of this type.
 *
 * @param text the name
 * @param position the position of the name
 */
public record Name(String text, Position position) implements Positioned {

    /**
     * Checks the components.
     *
     * @param text the name
     * @param position the position of the name
     * @throws NullPointerException if {@code text} or {@code position} is null
     * @throws IllegalArgumentException if {@code text} is not a name
     */
    public Name {
        PropertyArgs.nonNull(text, "text");
        PropertyArgs.nonNull(position, "position");
        if (!isName(text)) {
            throw new IllegalArgumentException("not a name: '" + text + "'");
        }
    }

    /**
     * Tells whether a string is a name: not empty, a letter or underscore, then letters, digits
     * and underscores, all ASCII.
     *
     * @param text the string
     * @return whether it is a name
     * @throws NullPointerException if {@code text} is null
     */
    public static boolean isName(String text) {
        PropertyArgs.nonNull(text, "text");
        boolean valid = !text.isEmpty() && !isDigit(text.charAt(0));
        for (int i = 0; valid && i < text.length(); i++) {
            char c = text.charAt(i);
            valid = c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_' || isDigit(c);
        }
        return valid;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }
}
