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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/** Tests the cut of names quoted in messages: at 32 code points, never inside a character. */
class MessageNamesTest {

    /** U+1F600, one code point of two UTF-16 units. */
    private static final String SMILE = "😀";

    @Test
    void aNameOfAtMost32CodePointsIsKeptWhole() {
        assertEquals(32, MessageNames.LENGTH);
        String exact = "n".repeat(32);
        assertSame(exact, MessageNames.cut(exact));
        assertEquals("", MessageNames.cut(""));
        assertEquals("a", MessageNames.cut("a"));
    }

    @Test
    void aLongerNameKeepsItsFirst32CodePointsFollowedByDots() {
        assertEquals("n".repeat(32) + "...", MessageNames.cut("n".repeat(33)));
        assertEquals("n".repeat(32) + "...", MessageNames.cut("n".repeat(1_000_000)));
    }

    @Test
    void aSupplementaryCharacterIsKeptWholeOrNotAtAll() {
        // 32 code points in 33 units: whole.
        String whole = "c".repeat(31) + SMILE;
        assertEquals(33, whole.length());
        assertSame(whole, MessageNames.cut(whole));
        // 33 code points: the pair at code point 32 is kept, then the dots.
        assertEquals("c".repeat(31) + SMILE + "...", MessageNames.cut(whole + "d"));
        // A pair that starts at code point 33 is cut before it.
        assertEquals("c".repeat(32) + "...", MessageNames.cut("c".repeat(32) + SMILE));
        // Only pairs: 32 of them kept, 64 units.
        assertEquals(SMILE.repeat(32) + "...", MessageNames.cut(SMILE.repeat(40)));
        String pairs = SMILE.repeat(32);
        assertSame(pairs, MessageNames.cut(pairs));
    }
}
