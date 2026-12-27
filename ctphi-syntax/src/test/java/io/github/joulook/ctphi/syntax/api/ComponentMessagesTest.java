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
import static io.github.joulook.ctphi.syntax.api.ComponentTexts.checkMessages;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.joulook.ctphi.core.api.Diagnostic;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests the whole message of each diagnostic of one component file. */
class ComponentMessagesTest {

    private static final String SUBSET = " (ctphi reads the Kronos .tg subset of its manual)";

    @Test
    void readingMessages() {
        checkMessages("#clocks x fresh loc: 0", "E-TG-RESERVED 1:11 'fresh' is a reserved word and cannot be a name");
        checkMessages("loc: 0 /* open", "E-TG-SYNTAX 1:8 expected '*/', found end of file" + SUBSET);
        checkMessages("loc: 0 /* vector state */",
                "E-TG-PRODUCT 1:8 this is a Kronos-generated product file; give the component .tg files instead");
        checkMessages("#foo 3 bar loc: 0", "E-TG-DIRECTIVE 1:1 unsupported directive '#foo'");
        checkMessages("loc: x", "E-TG-SYNTAX 1:6 expected a number, found 'x'" + SUBSET);
        checkMessages("loc: 0 %", "E-TG-SYNTAX 1:8 expected 'invar:', 'loc:', 'prop:', 'state:', 'trans:', and 1 more,"
                + " found character U+0025" + SUBSET);
        checkMessages("#foo a.b loc: 0", "E-TG-DIRECTIVE 1:1 unsupported directive '#foo'",
                "E-TG-SYNTAX 1:7 expected a directive or a section, found character U+002E" + SUBSET);
    }

    @Test
    void anEncodingErrorNamesTheByte() {
        for (String[] input : new String[][] {{"loc: 0 /* \u00C3\u00A9\u00FF */", "1:12", "0xFF"},
                {"loc: 0 \u00C3\u0028", "1:8", "0xC3"}}) {
            assertEquals(List.of("E-TG-ENCODING " + input[1] + " the file is not valid UTF-8: byte " + input[2]),
                    ComponentTexts.sink("A.tg", ComponentTexts.raw(input[0])).stream().map(ComponentTexts::whole)
                            .toList());
        }
    }

    @Test
    void theFindingsOfTheEndOfAFileComeInAFixedOrder() {
        assertEquals(List.of("E-TG-INIT 1:38", "E-TG-LOC 1:69", "W-TG-COUNT 1:28", "W-TG-COUNT 1:20",
                "W-TG-COUNT 1:9", "W-TG-SYNC-UNUSED 1:36"),
                ComponentTexts.sink("A.tg", ComponentTexts.raw(
                        "#clocks 2 x #trans 5 #locs 9 #sync a loc: 1 trans: TRUE => ; ; goto 7")).stream()
                        .map(ComponentTexts::brief).toList());
    }

    @Test
    void aComponentNameThatIsNoIdentifierHasNoLine() {
        assertEquals(List.of(new Diagnostic(Diagnostic.Severity.ERROR, "E-TG-NAME", "dir/a-b.tg", 0, 0,
                "component name 'a-b' is not an identifier")),
                ComponentTexts.sink("dir/a-b.tg", "loc: 0".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void headerMessages() {
        checkMessages("#clocks x #clocks y loc: 0", "E-TG-DIRECTIVE 1:11 directive '#clocks' given twice");
        checkMessages("#locs 1 #states 2 loc: 0", "E-TG-DIRECTIVE 1:9 directives '#locs' and '#states' are two"
                + " spellings of one header; give one of them");
        checkMessages("#clocks x x loc: 0", "E-TG-DUP 1:11 clock 'x' is listed twice in #clocks");
        checkMessages("#sync a b a loc: 0",
                "W-TG-SYNC-UNUSED 1:7 label 'a' of #sync is on no edge of component A",
                "W-TG-SYNC-UNUSED 1:9 label 'b' of #sync is on no edge of component A",
                "E-TG-DUP 1:11 label 'a' is listed twice in #sync");
        assertEquals(List.of("E-TG-DUP 1:11", "W-TG-SYNC-UNUSED 1:7", "W-TG-SYNC-UNUSED 1:9"),
                ComponentTexts.sink("A.tg", "#sync a b a loc: 0".getBytes(StandardCharsets.UTF_8)).stream()
                        .map(ComponentTexts::brief).toList(), "the order of the sink");
    }

    @Test
    void constraintMessages() {
        checkMessages("#clocks x loc: 0 trans: x - z < 3 => a ; ; goto 0",
                "E-TG-DIAGONAL 1:25 diagonal constraint 'x - z < 3': ctphi checks networks with diagonal-free guards"
                        + " only (network-model)",
                "E-TG-CLOCK-UNDECLARED 1:29 clock 'z' is not declared in #clocks");
        checkMessages("#clocks x loc: 0 trans: x < +3 => a ; ; goto 0",
                "E-TG-CONST 1:29 constant '+3' is not written as a natural number, in digits only (network-model)");
        checkMessages("#clocks x loc: 0 trans: TRUE => a ; x := 2.5 ; goto 0",
                "E-TG-ASSIGN 1:37 assignment 'x := 2.5': an edge may only reset clocks to 0, written 'x := 0'"
                        + " (network-model)");
        checkMessages("#clocks x loc: 0 trans: " + "y".repeat(40) + " < 1 => a ; ; goto 0",
                "E-TG-CLOCK-UNDECLARED 1:25 clock '" + "y".repeat(32) + "...' is not declared in #clocks");
    }

    private static String invariant(String atom) {
        return " '" + atom + "' is not allowed in an invariant; an invariant is a conjunction of upper bounds"
                + " x <= c, x < c (network-model)";
    }

    @Test
    void invariantMessages() {
        checkMessages("#clocks x loc: 0 invar: x > 05", "E-TG-INVARIANT 1:25" + invariant("x > 5"));
        checkMessages("#clocks x loc: 0 invar: x = 5", "E-TG-INVARIANT 1:25" + invariant("x = 5"));
        checkMessages("#clocks x y loc: 0 invar: x <= 1 or y <= 2", "E-TG-INVARIANT 1:34" + invariant("or"));
        checkMessages("#clocks x loc: 0 invar: FALSE", "E-TG-INVARIANT 1:25" + invariant("FALSE"));
        checkMessages("#clocks x loc: 0 invar: false", "E-TG-INVARIANT 1:25" + invariant("false"));
        checkMessages("#clocks x y loc: 0 invar: x - y >= -1",
                "E-TG-DIAGONAL 1:27 diagonal constraint 'x - y >= -1': ctphi checks networks with diagonal-free"
                        + " guards only (network-model)");
    }

    @Test
    void locationMessages() {
        checkMessages("loc: 0 loc: 00", "E-TG-LOC 1:13 location 0 is defined twice (first at line 1)");
        checkMessages("loc: 0 trans: TRUE => a ; ; goto 7", "E-TG-LOC 1:34 goto 7: component A has no location 7");
        String longest = "9".repeat(1000);
        checkMessages("loc: 0 trans: TRUE => a ; ; goto " + longest,
                "E-TG-LOC 1:34 goto " + longest + ": component A has no location " + longest);
        checkMessages("#clocks x", "E-TG-EMPTY 1:10 no location");
        checkMessages("loc: 0 prop: init loc: 1 prop: init", "E-TG-INIT 1:32 component A has initial locations 0, 1;"
                + " ctphi needs exactly one (network-model)");
        checkMessages("loc: 1 prop: P", "E-TG-INIT 1:1 component A has no location 0 and no init");
        StringBuilder seven = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            seven.append("loc: ").append(i).append(" prop: init\n");
        }
        checkMessages(seven.toString(), "E-TG-INIT 2:14 component A has initial locations 0, 1, 2, 3, 4, and 2 more;"
                + " ctphi needs exactly one (network-model)");
    }

    @Test
    void severalChannelsOfAnEdgeAreNamedInTheOrderOfTheEdge() {
        check("#sync a b loc: 0 trans: TRUE => a b ; ; goto 0", "E-TG-SYNC-ALONE 1:7", "E-TG-SYNC-ALONE 1:9",
                "E-TG-SYNC-MULTI 1:35");
        assertEquals("E-TG-SYNC-MULTI 1:35 edge carries synchronisation labels a, b; an edge may synchronise on one"
                + " label only (network-model)", ComponentTexts.whole(ComponentTexts.sorted(ComponentTexts.raw(
                        "#sync a b loc: 0 trans: TRUE => a b ; ; goto 0")).get(2)));
        String multi = "E-TG-SYNC-MULTI 1:53 edge carries synchronisation labels a, b, c, d, e, and 1 more;"
                + " an edge may synchronise on one label only (network-model)";
        String input = "#sync a b c d e f loc: 0 trans: TRUE => a x x a x x b a c c d e f ; ; goto 0";
        List<String> ofTheEdge = List.of("W-TG-LIST-DUP 1:45 label 'x' is written twice on this edge",
                "W-TG-LIST-DUP 1:47 label 'a' is written twice on this edge",
                "W-TG-LIST-DUP 1:49 label 'x' is written twice on this edge",
                "W-TG-LIST-DUP 1:51 label 'x' is written twice on this edge", multi,
                "W-TG-LIST-DUP 1:55 label 'a' is written twice on this edge",
                "W-TG-LIST-DUP 1:59 label 'c' is written twice on this edge");
        List<Diagnostic> found = ComponentTexts.sink("A.tg", input.getBytes(StandardCharsets.UTF_8));
        assertEquals(ofTheEdge, found.stream().limit(7).map(ComponentTexts::whole).toList(),
                "the order of the sink is that of the positions");
        assertEquals(List.of("E-TG-SYNC-ALONE 1:7", "E-TG-SYNC-ALONE 1:9", "E-TG-SYNC-ALONE 1:11",
                "E-TG-SYNC-ALONE 1:13", "E-TG-SYNC-ALONE 1:15", "E-TG-SYNC-ALONE 1:17"),
                found.stream().skip(7).map(ComponentTexts::brief).toList(), "then come the checks across files");
    }

    @Test
    void countMessages() {
        checkMessages("#locs 2 loc: 0", "W-TG-COUNT 1:7 '#locs' gives 2, but the file has 1");
        checkMessages("#states 2 state: 0", "W-TG-COUNT 1:9 '#states' gives 2, but the file has 1");
        checkMessages("#trans 2 loc: 0", "W-TG-COUNT 1:8 '#trans' gives 2, but the file has 0");
        checkMessages("#clocks 3 x loc: 0", "W-TG-COUNT 1:9 '#clocks' gives 3, but the file has 1");
        checkMessages("#clocks x loc: 0");
        String longest = "9".repeat(1000);
        checkMessages("#locs " + longest + " loc: 0", "W-TG-COUNT 1:7 '#locs' gives " + longest
                + ", but the file has 1");
    }

    @Test
    void warningsOfRepeatedNames() {
        checkMessages("#sync a loc: 0", "W-TG-SYNC-UNUSED 1:7 label 'a' of #sync is on no edge of component A");
        checkMessages("#clocks x loc: 0 trans: TRUE => a ; RESET{ x, x } ; goto 0",
                "W-TG-RESET-DUP 1:47 clock 'x' is listed twice in this reset");
        checkMessages("loc: 0 trans: TRUE => a a ; ; goto 0",
                "W-TG-LIST-DUP 1:25 label 'a' is written twice on this edge");
        checkMessages("loc: 0 prop: P Q P", "W-TG-LIST-DUP 1:18 'P' is written twice in this prop: list");
    }
}
