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
import static io.github.joulook.ctphi.syntax.api.ComponentTexts.raw;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests the grammar of component files and which diagnostics each case gives, as complete lists. */
class ComponentRulesTest {

    @Test
    void aReservedWordIsNoNameAndTakesOnlyTheFindingsAtItsOwnPlace() {
        check("#sync fresh b loc: 0 trans: TRUE => fresh b ; ; goto 0", "E-TG-RESERVED 1:7",
                "E-TG-SYNC-ALONE 1:13", "E-TG-RESERVED 1:37");
        check("#sync fresh b c loc: 0 trans: TRUE => b fresh c ; ; goto 0", "E-TG-RESERVED 1:7",
                "E-TG-SYNC-ALONE 1:13", "E-TG-SYNC-ALONE 1:15", "E-TG-RESERVED 1:41", "E-TG-SYNC-MULTI 1:47");
        check("loc: 0 invar: fresh > 1", "E-TG-RESERVED 1:15");
        check("loc: 0 invar: fresh > -1", "E-TG-RESERVED 1:15", "E-TG-CONST 1:23");
        check("#clocks x loc: 0 trans: fresh - x < 1 => a ; ; goto 0", "E-TG-RESERVED 1:25");
        check("#clocks x loc: 0 trans: fresh - x < -1 => a ; ; goto 0", "E-TG-RESERVED 1:25");
        check("loc: 0 trans: TRUE < 3 => a ; ; goto 0", "E-TG-SYNTAX 1:20 '<'");
        check("#clocks x loc: 0 trans: x - TRUE < 1 => a ; ; goto 0", "E-TG-DIAGONAL 1:25", "E-TG-RESERVED 1:29");
        check("#clocks 2 fresh x loc: 0", "E-TG-RESERVED 1:11");
    }

    @Test
    void theWordsOfTheStructureEndAListOfNames() {
        check("loc: 0 trans: TRUE => a ; goto 0", "E-TG-SYNTAX 1:27 'goto'");
        check("loc: 0 trans: TRUE => a goto 0", "E-TG-SYNTAX 1:25 'goto'");
        check("loc: 0 trans: TRUE => a RESET{} ; goto 0", "E-TG-SYNTAX 1:25 'RESET'");
        check("#clocks x loc: 0 trans: x < 1 and and x < 2 => a ; ; goto 0", "E-TG-SYNTAX 1:35 'and'");
        check("#clocks x loc: 0 invar: or", "E-TG-SYNTAX 1:25 'or'");
    }

    @Test
    void aReservedWordTakenAsANameGetsNoOtherDiagnostic() {
        check("loc: 0 prop: goto", "E-TG-RESERVED 1:14");
        check("#sync and loc: 0", "E-TG-RESERVED 1:7");
        check("loc: 0 trans: init < 1 => a ; ; goto 0", "E-TG-RESERVED 1:15");
        check("loc: 0 trans: TRUE => a ; TRUE := 0 ; goto 0", "E-TG-RESERVED 1:27");
        check("#clocks fresh fresh loc: 0", "E-TG-RESERVED 1:9", "E-TG-RESERVED 1:15");
        check("#clocks fresh loc: 0 invar: fresh <= 1", "E-TG-RESERVED 1:9", "E-TG-RESERVED 1:29");
        check("loc: 0 trans: TRUE => a ; fresh := 1 ; goto 0", "E-TG-RESERVED 1:27");
        check("loc: 0 trans: TRUE => fresh fresh ; ; goto 0", "E-TG-RESERVED 1:23", "E-TG-RESERVED 1:29");
        check("loc: 0 trans: TRUE => a ; RESET{ fresh %", "E-TG-RESERVED 1:34", "E-TG-SYNTAX 1:40 character U+0025");
    }

    @Test
    void anErrorThatEndsTheFileDropsWhatWasHeld() {
        check("#clocks x x loc 0", "E-TG-SYNTAX 1:17 '0'");
        checkBytes(raw("#clocks x x loc: 0 \u00FF"), "E-TG-ENCODING 1:20");
        check("#clocks x x #locs " + "9".repeat(1001), "E-TG-NUMBER 1:19");
        check("#clocks x x loc: 0 /* vector state */", "E-TG-PRODUCT 1:20");
    }

    @Test
    void everyClockOfARefusedFormIsAUse() {
        check("#clocks x loc: 0 trans: TRUE => a ; x := z ; goto 0", "E-TG-ASSIGN 1:37", "E-TG-CLOCK-UNDECLARED 1:42");
        check("#clocks x loc: 0 trans: x - z < 3 => a ; ; goto 0", "E-TG-DIAGONAL 1:25", "E-TG-CLOCK-UNDECLARED 1:29");
        check("loc: 0 trans: x - z < 3 => a ; ; goto 0", "E-TG-CLOCK-UNDECLARED 1:15", "E-TG-DIAGONAL 1:15",
                "E-TG-CLOCK-UNDECLARED 1:19");
        check("loc: 0 trans: TRUE => a ; x := 1 ; goto 0", "E-TG-ASSIGN 1:27", "E-TG-CLOCK-UNDECLARED 1:27");
    }

    @Test
    void theOperatorOfAnInvariantIsJudgedApartFromItsConstant() {
        check("#clocks x loc: 0 invar: x <= -1", "E-TG-CONST 1:30");
        check("#clocks x loc: 0 invar: x = 1.5", "E-TG-CONST 1:29");
        check("#clocks x loc: 0 invar: x >= -1", "E-TG-INVARIANT 1:25", "E-TG-CONST 1:30");
        check("#clocks x y loc: 0 invar: x - y >= -1", "E-TG-DIAGONAL 1:27");
        assertEquals(List.of("E-TG-CLOCK-UNDECLARED 1:15", "E-TG-INVARIANT 1:15", "E-TG-CONST 1:20"),
                ComponentTexts.sink("A.tg", raw("loc: 0 invar: x >= -1")).stream()
                        .map(ComponentTexts::brief).toList(), "the order of the sink");
    }

    @Test
    void parenthesesInAnInvariantOnlyGroup() {
        check("#clocks x y loc: 0 invar: (x <= 1 and y < 2)");
        check("#clocks x y loc: 0 invar: ((x <= 1) and (TRUE and (y < 2)))");
        check("#clocks x loc: 0 invar: (x <= 1", "E-TG-SYNTAX 1:32 end of file");
        check("#clocks x loc: 0 invar: x <= 1)", "E-TG-SYNTAX 1:31 ')'");
        check("#clocks x y loc: 0 invar: x <= 1 or y <= 2", "E-TG-INVARIANT 1:34");
        check("#clocks x loc: 0 invar: x < 0");
    }

    @Test
    void initialLocationsCountByNumber() {
        check("loc: 0 prop: init loc: 0 prop: init", "E-TG-LOC 1:24");
        check("loc: 0 prop: init loc: 00 prop: init", "E-TG-LOC 1:24");
        check("loc: 1 prop: P", "E-TG-INIT 1:1");
        check("loc: 0 prop: init init", "W-TG-LIST-DUP 1:19");
        check("#locs 1 loc: 5 prop: init");
    }

    @Test
    void aDirectiveGivenAgainIsReadAndIgnored() {
        check("#clocks x #clocks fresh loc: 0", "E-TG-DIRECTIVE 1:11", "E-TG-RESERVED 1:19");
        check("#locs 1 #locs " + "9".repeat(1001) + " loc: 0", "E-TG-NUMBER 1:15");
        check("#clocks x #clocks y loc: 0 invar: y <= 1", "E-TG-DIRECTIVE 1:11", "E-TG-CLOCK-UNDECLARED 1:35");
        check("#foo #foo loc: 0", "E-TG-DIRECTIVE 1:1", "E-TG-DIRECTIVE 1:6");
        check("#locs 1 #states 2 loc: 0", "E-TG-DIRECTIVE 1:9");
        ComponentTexts.checkMessages("#locs 1 #states 1 #locs 1 loc: 0",
                "E-TG-DIRECTIVE 1:9 directives '#locs' and '#states' are two spellings of one header; give one of them",
                "E-TG-DIRECTIVE 1:19 directive '#locs' given twice");
        check("#sync a #sync b loc: 0", "W-TG-SYNC-UNUSED 1:7", "E-TG-DIRECTIVE 1:9");
        check("#foo 3 bar loc: 0", "E-TG-DIRECTIVE 1:1");
        check("loc: 0 #sync a", "E-TG-SYNTAX 1:8 '#sync'");
    }

    @Test
    void theCountOfClocksIsThatOfTheNamesWritten() {
        check("#clocks 2 x x loc: 0", "E-TG-DUP 1:13");
        check("#clocks 1 fresh loc: 0", "E-TG-RESERVED 1:11");
    }

    @Test
    void resetsHaveThreeForms() {
        check("#clocks x y loc: 0 trans: TRUE => a ; RESET{} ; goto 0 TRUE => a ; RESET{ x y }; goto 0"
                + " TRUE => a ; x := 0, y := 0 ; goto 0 TRUE => a ; RESET{x,y} ; goto 0");
        check("#clocks x loc: 0 trans: TRUE => a ; RESET{x,} ; goto 0", "E-TG-SYNTAX 1:45 '}'");
        check("#clocks x loc: 0 trans: TRUE => a ; RESET{,x} ; goto 0", "E-TG-SYNTAX 1:43 ','");
        check("#clocks x loc: 0 trans: TRUE => a ; x := 0, ; goto 0", "E-TG-SYNTAX 1:45 ';'");
        check("#clocks x loc: 0 trans: TRUE => a ; x := 0, x := 0 ; goto 0", "W-TG-RESET-DUP 1:45");
        check("#clocks x loc: 0 trans: TRUE => a ; x := 0, x := 1 ; goto 0", "E-TG-ASSIGN 1:45");
        check("#clocks x loc: 0 trans: TRUE => a ; x := 1, x := 0 ; goto 0", "E-TG-ASSIGN 1:37");
        check("#clocks x loc: 0 trans: TRUE => a ; x := 2.5 ; goto 0", "E-TG-ASSIGN 1:37");
        check("#clocks x loc: 0 trans: TRUE => a ; x := +0 ; goto 0", "E-TG-ASSIGN 1:37");
        check("#clocks x loc: 0 trans: TRUE => a ; x := 000 ; goto 0");
    }

    @Test
    void sectionsStandInOrderAndOnce() {
        check("loc: 0 invar: TRUE prop: P", "E-TG-SYNTAX 1:20 'prop:'");
        check("loc: 0 prop: P prop: Q", "E-TG-SYNTAX 1:16 'prop:'");
        check("loc: 0 invar: trans:", "E-TG-SYNTAX 1:15 'trans:'");
        check("loc: 0 prop: invar: TRUE trans:");
    }

    @Test
    void foreignSpellingsAreSyntaxErrors() {
        check("#clocks x loc: 0 trans: 3 < x => a ; ; goto 0", "E-TG-SYNTAX 1:25 '3'");
        check("#clocks x loc: 0 trans: x == 3 => a ; ; goto 0", "E-TG-SYNTAX 1:28 '='");
        check("#clocks x, y loc: 0", "E-TG-SYNTAX 1:10 ','");
        check("loc: 1.0", "E-TG-SYNTAX 1:6 '1.0'");
        check("#clocks x loc: 0 trans: x < 1 AND x < 2 => a ; ; goto 0", "E-TG-SYNTAX 1:31 'AND'");
        check("#clocks x loc: 0 trans: TRUE < 3 => a ; ; goto 0", "E-TG-SYNTAX 1:30 '<'");
    }

    @Test
    void repeatedNamesAreErrorsInHeadersAndWarningsInLists() {
        check("#clocks x x loc: 0", "E-TG-DUP 1:11");
        check("#sync a b a loc: 0", "W-TG-SYNC-UNUSED 1:7", "W-TG-SYNC-UNUSED 1:9", "E-TG-DUP 1:11");
        check("loc: 0 trans: TRUE => a a ; ; goto 0", "W-TG-LIST-DUP 1:25");
        check("loc: 0 prop: P Q P", "W-TG-LIST-DUP 1:18");
        check("loc: 0 loc: 00", "E-TG-LOC 1:13");
    }

    /** The example of the documentation. */
    static final String EXAMPLE = """
                #locs 2
                #trans 2
                #clocks 1 x
                #sync open
                loc: 0
                  prop: Closed
                  invar: TRUE
                  trans:
                    x >= 2 => open ; RESET{ x } ; goto 1
                loc: 1
                  prop: Open
                  invar: x <= 5
                  trans:
                    x = 5 => close ; ; goto 0
                """;

    @Test
    void theExampleOfTheDocumentationNeedsAPartner() {
        check(EXAMPLE, "E-TG-SYNC-ALONE 4:7");
    }

    @Test
    void formsThatAreAccepted() {
        check("#clocks x y z loc: 0 trans: x < 1 or y < 2 and z < 3 => a ; ; goto 0");
        check("#clocks x loc: 0 trans: x > 1 and x = 2 => a ; ; goto 0");
        check("#clocks c loc: 0 trans: c >= 1 => c ; ; goto 0");
        check("loc: 0 trans: TRUE => a ; ; goto 0 TRUE => a ; ; goto 0");
        check("loc: 0 trans: FALSE => a ; ; goto 0");
        check("#clocks x loc: 0");
        assertEquals(List.of(), ComponentTexts.sink("true.tg", raw("loc: 0")), "a file named by a keyword");
    }
}
