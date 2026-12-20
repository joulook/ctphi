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

package io.github.joulook.ctphi.syntax.internal.accounting;

/**
 * The cut that bounds every name a diagnostic's message quotes. A name taken from an input may be
 * arbitrarily long; a message quotes at most its first {@value #LENGTH} code points, so the text
 * of a message is bounded whatever the input, and nothing has to be reserved for a message before
 * it is built. The readers and the command line's read step use this one function, so a name is
 * quoted the same way by both.
 */
public final class MessageNames {

    /** The most code points of a name that a message quotes before it cuts the name. */
    public static final int LENGTH = 32;

    private MessageNames() {
    }

    /**
     * Returns a name as a message quotes it: the whole name if it has at most {@value #LENGTH}
     * code points, otherwise its first {@value #LENGTH} code points followed by {@code ...}. A
     * supplementary character, two UTF-16 units, is kept whole or not at all. Only the kept part
     * of the name is read, so the cost does not depend on the name's length. A message applies
     * this to each name before it joins the name with any other text, so no text made for a
     * message holds a whole long name.
     *
     * @param name the name as written in the input
     * @return the name, or its first {@value #LENGTH} code points followed by {@code ...}
     */
    public static String cut(String name) {
        int end = 0;
        for (int kept = 0; kept < LENGTH && end < name.length(); kept++) {
            end += Character.charCount(name.codePointAt(end));
        }
        return end == name.length() ? name : name.substring(0, end) + "...";
    }
}
