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

package io.github.joulook.ctphi.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests what the reader of model files makes of accepted networks, by their complete dumps. */
class NetworkDeclarationDumpTest {

    /** An automaton with two locations; the edges follow. */
    private static final String HEAD = "network N { events a, b; clocks x, y; channels c; automaton A { location l;"
            + " location m; init l; ";
    private static final String TAIL = " } }";

    @TempDir
    Path directory;

    private List<String> dump(String text) throws IOException {
        Path path = directory.resolve("m.ctm");
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
        List<String> lines = new ArrayList<>();
        ReaderDump.dump(path, lines);
        return lines;
    }

    /** Checks the complete dump of an accepted file; the expected lines are separated by semicolons. */
    private void accepted(String expected, String text) throws IOException {
        List<String> lines = new ArrayList<>(List.of("file parsed"));
        lines.addAll(Arrays.asList(expected.split("; ")));
        assertEquals(lines, dump(text));
    }

    /** Returns the edges of an accepted file with the given edges between {@link #HEAD} and {@link #TAIL}. */
    private List<String> edges(String text) throws IOException {
        List<String> lines = dump(HEAD + text + TAIL);
        assertEquals(List.of("file parsed", "network N"), lines.subList(0, 2));
        return lines.stream().filter(line -> line.startsWith("edge ")).toList();
    }

    private static List<String> starting(String prefix, List<String> lines) {
        return lines.stream().filter(line -> line.startsWith(prefix)).toList();
    }

    @Test
    void twoAutomataWithAHandshake() throws IOException {
        accepted("network N; locations named; component A; clocks x; channels c; events a; props; "
                + "location l0 {} [x<=1]; location l1 {} []; initial l0; edge l0 x=1 {a} c! {} l1; "
                + "locations named; component B; clocks x; channels c; events b; props; location m0 {} []; "
                + "location m1 {} []; initial m0; edge m0 - {b} c? {x} m1; clocks x; channels c; events a b; props; "
                + "map 0 clocks 0; map 0 channels 0; map 0 events 0; map 0 props; "
                + "map 1 clocks 0; map 1 channels 0; map 1 events 1; map 1 props",
                "network N { events a, b; clocks x; channels c; automaton A { location l0 inv x <= 1; location l1; "
                        + "init l0; edge l0 -> l1 guard x == 1 sync c! emit {a}; }\n"
                        + "automaton B { location m0; location m1; init m0; "
                        + "edge m0 -> m1 sync c? reset x emit {b}; } }");
    }

    @Test
    void aDeclaredNameThatNoAutomatonUsesBelongsToTheNetwork() throws IOException {
        accepted("network N; locations named; component A; clocks; channels; events; props; location l {} []; "
                + "initial l; clocks; channels; events a; props; map 0 clocks; map 0 channels; map 0 events; "
                + "map 0 props", "network N { events a; clocks ; automaton A { location l; init l; } }");
    }

    @Test
    void negationBindsTighterThanConjunctionAndConjunctionTighterThanDisjunction() throws IOException {
        assertEquals(List.of("edge l or(x=7,and(not(x<3),y>=2)) {a} - {} m"),
                edges("edge l -> m guard x == 007 || !x < 3 && y >= 2 emit {a};"));
        assertEquals(List.of("edge l and(or(x<1,true),not(y<=2)) {} - {} m"),
                edges("edge l -> m guard (x < 1 || true) && !(y <= 2);"));
    }

    @Test
    void onlyAGuardOfOneConstantTrueIsLeftOut() throws IOException {
        assertEquals(List.of("edge l - {} - {} m", "edge l - {} - {} m", "edge l not(false) {} - {} m",
                "edge l and(true,true) {} - {} m", "edge l false {} - {} m"),
                edges("edge l -> m guard true; edge l -> m guard (true); edge l -> m guard !false; "
                        + "edge l -> m guard true && true; edge l -> m guard false;"));
    }

    @Test
    void allPartsOfAnEdge() throws IOException {
        assertEquals(List.of("edge l x>1 {a,b} c! {x,y} m"),
                edges("edge l -> m guard x > 1 sync c ! reset x, y emit {a, b};"));
    }

    @Test
    void keywordsMayBeNames() throws IOException {
        accepted("network network; locations named; component automaton; clocks reset sync; channels emit; "
                + "events events; props; location location {} [reset<=3]; location init {} []; initial location; "
                + "edge location sync<1 {events} emit! {reset,sync} init; clocks reset sync; channels emit; "
                + "events events guard; props; map 0 clocks 0 1; map 0 channels 0; map 0 events 0; map 0 props",
                "network network { events events, guard; clocks reset, sync; channels emit; automaton automaton { "
                        + "location location inv reset <= 3; location init; init location; edge location -> init "
                        + "guard sync < 1 sync emit! reset reset, sync emit {events}; } }");
    }

    @Test
    void aNameWrittenAgainInAListOfAnEdgeAddsNothing() throws IOException {
        assertEquals(List.of("edge l - {a} - {x} m", "edge m - {a} - {x} l"),
                edges("edge l -> m reset x, x emit {a, a}; edge m -> l reset x emit {a};"));
    }

    @Test
    void theInvariantKeepsItsBoundsInTheirOrder() throws IOException {
        assertEquals(List.of("location l {} [x<=3,x<5,y<=0]"), starting("location ", dump(
                "network N { events a; clocks x, y; automaton A { location l inv x <= 3 && x < 5 && y <= 0; "
                        + "init l; } }")));
    }

    @Test
    void theListsOfEventsClocksAndEmissionsMayBeEmpty() throws IOException {
        accepted("network N; locations named; component A; clocks; channels; events; props; location l {} []; "
                + "initial l; edge l - {} - {} l; clocks; channels; events; props; map 0 clocks; map 0 channels; "
                + "map 0 events; map 0 props",
                "network N { events ; clocks ; automaton A { location l; init l; edge l -> l emit {}; } }");
    }

    @Test
    void aChannelNeedsNoPartner() throws IOException {
        List<String> lines = dump("network N { events ; clocks ; channels unused, c; "
                + "automaton A { location l; init l; edge l -> l sync c!; } "
                + "automaton B { location m; init m; edge m -> m sync c!; } "
                + "automaton C { location n; init n; edge n -> n sync c!; } }");
        assertEquals(List.of("channels c", "channels c", "channels c", "channels c unused"),
                starting("channels", lines));
        assertEquals(List.of("edge l - {} c! {} l", "edge m - {} c! {} m", "edge n - {} c! {} n"),
                starting("edge ", lines));
        assertTrue(starting("diag", lines).isEmpty());
    }

    @Test
    void theTablesOfTheNetworkAreInTheOrderOfUse() throws IOException {
        List<String> lines = dump("network N { events a, b, c; clocks ; automaton A { location l; init l; "
                + "edge l -> l emit {c}; } automaton B { location m; init m; edge m -> m emit {a}; } }");
        assertEquals(List.of("events c", "events a", "events c a b"), starting("events", lines));
        assertEquals(List.of("map 0 events 0", "map 1 events 1"), lines.stream()
                .filter(line -> line.matches("map . events.*")).toList());
    }

    @Test
    void constantsOfAThousandDigitsAreExact() throws IOException {
        String nines = "9".repeat(999);
        List<String> lines = dump("network N { events ; clocks x; automaton A { location l inv x <= 7" + nines
                + " && x < 0" + nines + "; init l; edge l -> l guard x > 7" + nines + " || x < 0" + nines + "; } }");
        assertEquals(List.of("location l {} [x<=7" + nines + ",x<" + nines + "]"), starting("location ", lines));
        assertEquals(List.of("edge l or(x>7" + nines + ",x<" + nines + ") {} - {} l"), starting("edge ", lines));
    }

    @Test
    void oneNameMayNameOneOfEachKindButNotAnEventAndALocation() throws IOException {
        accepted("network c; locations named; component c; clocks c; channels c; events c; props; location l {} []; "
                + "initial l; edge l c<1 {c} c! {c} l; clocks c; channels c; events c; props; map 0 clocks 0; "
                + "map 0 channels 0; map 0 events 0; map 0 props",
                "network c { events c; clocks c; channels c; automaton c { location l; init l; edge l -> l guard c < 1 "
                        + "sync c! reset c emit {c}; } }");
    }

    @Test
    void ofAReservedLocationWrittenTwiceTheFirstDeclarationStays() throws IOException {
        assertEquals(List.of("file parsed", "diag 1:59 E-CTM-RESERVED", "diag 1:85 E-CTM-RESERVED",
                "diag 1:107 E-CTM-RESERVED", "network N", "locations named", "component A", "clocks x", "channels",
                "events", "props", "location true {} [x<=1]", "initial true", "clocks x y", "channels", "events a",
                "props", "map 0 clocks 0", "map 0 channels", "map 0 events", "map 0 props"),
                dump("network N { events a; clocks x, y; automaton A { location true inv x <= 1; "
                        + "location true inv y <= 2; init true; } }"));
    }

    @Test
    void aGuardNamesTheConstantTrueAlsoBesideAClockOfThatName() throws IOException {
        assertEquals(List.of("file parsed", "diag 1:30 E-CTM-RESERVED", "network N", "locations named", "component A",
                "clocks", "channels", "events", "props", "location l {} []", "initial l", "edge l - {} - {} l",
                "edge l not(true) {} - {} l", "clocks true", "channels", "events a", "props", "map 0 clocks",
                "map 0 channels", "map 0 events", "map 0 props"),
                dump("network N { events a; clocks true; automaton A { location l; init l; edge l -> l guard true; "
                        + "edge l -> l guard !true; } }"));
    }

    @Test
    void anInvalidNetworkHasOnlyItsName() throws IOException {
        assertEquals(List.of("file parsed", "diag 1:91 E-CTM-DUP", "invalid N"), dump("network N { events a; clocks ; "
                + "automaton A { location l; init l; } automaton B { location l; init l; } }"));
    }
}
