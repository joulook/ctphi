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

package io.github.joulook.ctphi.syntax.api;

import static io.github.joulook.ctphi.syntax.api.ComponentTexts.check;
import static io.github.joulook.ctphi.syntax.api.ComponentTexts.checkBytes;
import static io.github.joulook.ctphi.syntax.api.ComponentTexts.checkMessages;
import static io.github.joulook.ctphi.syntax.api.ComponentTexts.raw;

import org.junit.jupiter.api.Test;

/** Tests the lexical rules of component files: encoding, positions, comments, tokens and numbers. */
class ComponentLexicalTest {

    private static final String TOO_LONG = "9".repeat(1001);
    private static final String LONE_SLASH = "'/' (only /* */ comments are supported)";

    @Test
    void aByteOrderMarkTakesNoColumnAndEveryLineEndCounts() {
        checkBytes(raw("\u00EF\u00BB\u00BF#clocks x\r\n\tloc: 0\rinvar: y <= 1\n"), "E-TG-CLOCK-UNDECLARED 3:8");
    }

    @Test
    void bytesThatAreNotUtf8EndTheFileInAndOutsideComments() {
        checkBytes(raw("\u00FF"), "E-TG-ENCODING 1:1");
        checkBytes(raw("loc: 0 /* \u00C3\u00A9\u00FF */"), "E-TG-ENCODING 1:12");
        checkBytes(raw("loc: 0 \u00C3\u0028"), "E-TG-ENCODING 1:8");
    }

    @Test
    void aColumnCountsCharactersAfterACommentOnTheSameLine() {
        check("/* \u00E9 */ loc 0", "E-TG-SYNTAX 1:9 'loc'");
        check("/* a\nb */ loc 0", "E-TG-SYNTAX 2:6 'loc'");
        check("loc: 0 /* a\rb */ loc 0", "E-TG-SYNTAX 2:6 'loc'");
        check("loc: 0 /* a\r\nb */ loc 0", "E-TG-SYNTAX 2:6 'loc'");
    }

    @Test
    void aCommentDoesNotNestAndMustEnd() {
        check("/* a /* b */ loc: 0");
        check("loc: 0 /* open", "E-TG-SYNTAX 1:8 end of file");
        check("/*/ loc: 0", "E-TG-SYNTAX 1:1 end of file");
        check("loc/* c */: 0", "E-TG-SYNTAX 1:1 'loc'");
    }

    @Test
    void aSlashThatBeginsNoCommentIsRefusedWithAHint() {
        check("loc: 0 / 1", "E-TG-SYNTAX 1:8 " + LONE_SLASH);
        check("loc: 0 // x", "E-TG-SYNTAX 1:8 " + LONE_SLASH);
    }

    @Test
    void charactersThatBeginNoTokenAreRefused() {
        check("loc: 0 %", "E-TG-SYNTAX 1:8 character U+0025");
        check("loc: \u00E9", "E-TG-SYNTAX 1:6 character U+00E9");
        for (char c : "!\"$%&'*.?@[\\]^`|~\u0001\f".toCharArray()) {
            check("loc: 0 " + c, String.format("E-TG-SYNTAX 1:8 character U+%04X", (int) c));
        }
        checkBytes(raw("loc: 0 %\u00FF"), "E-TG-SYNTAX 1:8 character U+0025");
    }

    @Test
    void malformedTokensAreFoundWithTheRunThatFollowsThem() {
        check("loc: 3x", "E-TG-SYNTAX 1:6 '3x'");
        check("loc: 1.2.3", "E-TG-SYNTAX 1:6 '1.2.3'");
        check("loc: 1e+", "E-TG-SYNTAX 1:6 '1e'");
        check("loc: 1e+3x", "E-TG-SYNTAX 1:6 '1e'");
        check("loc: 1.5e3.x", "E-TG-SYNTAX 1:6 '1.5e3.x'");
        check("# locs 1", "E-TG-SYNTAX 1:1 '#'");
        check("#3", "E-TG-SYNTAX 1:1 '#3'");
        check("loc: 0 :", "E-TG-SYNTAX 1:8 ':'");
    }

    @Test
    void aSectionNeedsItsColonDirectlyAfterTheWord() {
        check("loc : 0", "E-TG-SYNTAX 1:1 'loc'");
        check("#clocks c loc : 0", "E-TG-SYNTAX 1:15 ':'");
        check("loc: 0 trans: loc : 1", "E-TG-SYNTAX 1:19 ':'");
        check("#clocks loc loc: 0 trans: TRUE => a ; loc:=0 ; goto 0");
    }

    @Test
    void theMarksOfAGeneratedFileAreRefused() {
        check("loc: 0 /* vector state: < 0 > */", "E-TG-PRODUCT 1:8");
        check("loc: 0 trans: L: x=1 =C> a ; ; goto 0", "E-TG-PRODUCT 1:15");
        check("loc: 0 trans: TRUE =C> a ; ; goto 0", "E-TG-PRODUCT 1:20");
        checkBytes(raw("loc: 0 /* vvector state\u00FF"), "E-TG-PRODUCT 1:8");
    }

    @Test
    void textsCloseToTheMarksAreAccepted() {
        check("loc: 0 /* Vector state, vector  state, vector\nstate */");
        check("#clocks L loc: 0 trans: TRUE => a ; L:=0 ; goto 0");
    }

    @Test
    void theMarkIsFoundAcrossARefillOfTheBuffer() {
        check("/*" + "c".repeat(65530) + "vector state */ loc: 0", "E-TG-PRODUCT 1:1");
    }

    @Test
    void aNumberOfMoreThanAThousandDigitsEndsTheFileWhereItIsTaken() {
        check("#locs " + TOO_LONG, "E-TG-NUMBER 1:7");
        checkMessages("#locs " + TOO_LONG,
                "E-TG-NUMBER 1:7 a number may have at most 1000 digits; this one has 1001");
        check("loc: 0 trans: TRUE => a ; ; goto " + TOO_LONG, "E-TG-NUMBER 1:34");
        check("#clocks x loc: 0 trans: x < " + TOO_LONG, "E-TG-NUMBER 1:29");
        check("#clocks x loc: 0 trans: x < -" + TOO_LONG, "E-TG-NUMBER 1:30");
        check("#clocks x loc: 0 trans: TRUE => a ; x := " + TOO_LONG, "E-TG-NUMBER 1:42");
        check("#clocks x y loc: 0 trans: x - y < " + TOO_LONG, "E-TG-NUMBER 1:35");
        check("loc: " + TOO_LONG, "E-TG-NUMBER 1:6");
        check("state: " + "0".repeat(1000) + "1", "E-TG-NUMBER 1:8");
    }

    @Test
    void leadingZerosCountAsDigits() {
        check("#locs " + "0".repeat(1000) + "1 loc: 0", "E-TG-NUMBER 1:7");
    }

    @Test
    void aLongNumberThatIsNotTakenHasNoErrorOfItsLength() {
        checkMessages("#clocks x loc: 0 trans: x < " + TOO_LONG + ".5 => a ; ; goto 0",
                "E-TG-CONST 1:29 constant '" + "9".repeat(32)
                        + "...' is not written as a natural number, in digits only (network-model)");
        check("#foo " + TOO_LONG + " loc: 0", "E-TG-DIRECTIVE 1:1");
        check("loc: 0 " + TOO_LONG, "E-TG-SYNTAX 1:8 '" + "9".repeat(32) + "...'");
    }

    @Test
    void aLongFoundTextIsCut() {
        check("loc: 0 " + "x".repeat(40), "E-TG-SYNTAX 1:8 '" + "x".repeat(32) + "...'");
    }

    @Test
    void theEndOfTheFileHasAPosition() {
        check("", "E-TG-EMPTY 1:1");
        check("loc:", "E-TG-SYNTAX 1:5 end of file");
        check("loc:\n", "E-TG-SYNTAX 2:1 end of file");
    }

    @Test
    void trueAndFalseHaveTwoSpellings() {
        check("loc: 0 trans: true => a ; ; goto 0 false => a ; ; goto 0");
    }

    @Test
    void aDirectiveIsAWholeWord() {
        checkMessages("#locs3 loc: 0", "E-TG-DIRECTIVE 1:1 unsupported directive '#locs3'");
        check("#foo a.b loc: 0", "E-TG-DIRECTIVE 1:1", "E-TG-SYNTAX 1:7 character U+002E");
    }
}
