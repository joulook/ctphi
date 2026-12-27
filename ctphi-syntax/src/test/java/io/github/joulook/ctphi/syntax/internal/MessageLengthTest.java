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

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.joulook.ctphi.core.api.Position;
import org.junit.jupiter.api.Test;

/**
 * Tests the bound on the length of a message without a path: the longest base text, a number
 * having at most a sign and 1000 digits, together with the longest position suffix.
 */
class MessageLengthTest {

    @Test
    void theLongestPositionSuffixHas58Characters() {
        String suffix = new Position(Long.MAX_VALUE, Long.MAX_VALUE).messageSuffix();
        assertEquals(" (at line 9223372036854775807, column 9223372036854775807)", suffix);
        assertEquals(58, suffix.length());
    }

    @Test
    void theLongestMessageWithoutAPathHas4134Characters() {
        String lower = "-" + "9".repeat(1000);
        String upper = "-" + "8".repeat(1000);
        String message = Messages.emptyInterval("[" + lower + "," + upper + "]", lower, upper);
        assertEquals(4076, message.length());
        String suffix = new Position(Long.MAX_VALUE, Long.MAX_VALUE).messageSuffix();
        assertEquals(4134, (message + suffix).length());
    }

    @Test
    void theLongestMessageOfANetworkHas292Characters() {
        String message = Messages.locationInTwoAutomata("l".repeat(40), "a".repeat(40), Long.MAX_VALUE,
                "b".repeat(40), "n".repeat(40));
        assertEquals("location '" + "l".repeat(32) + "...' is declared in automaton " + "a".repeat(32)
                + "... (line 9223372036854775807) and in automaton " + "b".repeat(32) + "... of network "
                + "n".repeat(32) + "...", message);
        assertEquals(234, message.length());
        assertEquals(292, message.length() + new Position(Long.MAX_VALUE, Long.MAX_VALUE).messageSuffix().length());
    }

    @Test
    void namesAreCutBeforeTheyAreJoinedSoEveryPartOfARuleStays() {
        String e = "e".repeat(1000);
        String f = "f".repeat(1000);
        String cutE = "e".repeat(32) + "...";
        String cutF = "f".repeat(32) + "...";
        assertEquals("only #" + cutE + " and #" + cutF + " may be compared here", Messages.countRule(e, f));
        assertEquals("only #" + cutF + " may be compared with $x here", Messages.freezeRule(f));
        assertEquals("it holds only on runs without '" + cutE + "' and '" + cutF + "'", Messages.onlyWithout(e, f));
        assertEquals("'" + cutE + "' must never occur", Messages.neverOccurs(e));
        String[] models = {"A" + "x".repeat(40), "B", "C" + "y".repeat(40), "D", "E", "F" + "z".repeat(40)};
        assertEquals("check " + cutE + ": no model named '" + cutF + "' is given; the models are A" + "x".repeat(31)
                + "..., B, C" + "y".repeat(31) + "..., D, E, and 1 more", Messages.noSuchModel(e, f, models));
    }
}
