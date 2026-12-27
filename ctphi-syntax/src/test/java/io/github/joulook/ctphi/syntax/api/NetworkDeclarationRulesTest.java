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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.InvalidDeclaration;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Tests the grammar and the static checks of the networks in model files. */
class NetworkDeclarationRulesTest {

    private static final String HEAD = "network N { events a, b; clocks x, y; channels c; automaton A { location l;"
            + " location m; init l; ";
    private static final String TAIL = " } }";
    private static final String D1001 = "9".repeat(1001);

    /** The diagnostics given to the sink by the last read, in the order given. */
    private final List<Diagnostic> found = new ArrayList<>();

    /** Reads a model file of the given text, lets {@code check} look at the result, and closes it. */
    private void read(String text, Consumer<ModelFile> check) throws IOException {
        found.clear();
        Budget budget = Budget.unlimited();
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        try (ModelFile file = ModelReader.readCtm(new ByteArrayInputStream(bytes), "m.ctm", budget, found::add)) {
            assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)), file.sha256());
            check.accept(file);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
        assertEquals(0, budget.accountedMemory());
        for (Diagnostic diagnostic : found) {
            assertEquals(Diagnostic.Severity.ERROR, diagnostic.severity());
            assertEquals("m.ctm", diagnostic.file());
        }
    }

    /** Lists the diagnostics of the last read by position as {@code CODE line:column}, without the prefix. */
    private List<String> places() {
        return places(ModelReaderTest.listed(found));
    }

    private static List<String> places(List<String> listed) {
        return listed.stream().map(line -> {
            String[] parts = line.split(" ", 3);
            return parts[1].substring("E-CTM-".length()) + " " + parts[0];
        }).toList();
    }

    /** Checks that a file fails with the one syntax error at {@code place}, where {@code token} was found. */
    private void fails(String place, String token, String text) throws IOException {
        read(text, file -> {
            assertFalse(file.parsed());
            assertEquals(List.of(), file.declarations());
        });
        assertEquals(List.of("SYNTAX " + place), places(), text);
        assertTrue(found.get(0).message().endsWith(", found " + token), found.get(0).message());
    }

    /** Checks the diagnostics of a file with one network, which is invalid. */
    private void invalid(String text, String... expected) throws IOException {
        read(text, file -> {
            assertTrue(file.parsed());
            assertEquals(1, file.declarations().size());
            isInvalid(file.declarations().get(0));
        });
        assertEquals(List.of(expected), places(), text);
    }

    private static void isInvalid(ModelDeclaration declaration) {
        InvalidDeclaration invalid = assertInstanceOf(InvalidDeclaration.class, declaration);
        assertEquals(ModelDeclaration.Kind.NETWORK, invalid.kind());
        assertEquals(0, invalid.vocabularySize());
        assertEquals(0, invalid.eventCount());
    }

    /** Checks the diagnostics of a file with one network, which is valid. */
    private void valid(String text, Consumer<NetworkDeclaration> check, String... expected) throws IOException {
        read(text, file -> {
            assertTrue(file.parsed());
            assertEquals(1, file.declarations().size());
            check.accept(assertInstanceOf(NetworkDeclaration.class, file.declarations().get(0)));
        });
        assertEquals(List.of(expected), places(), text);
    }

    // ------------------------------------------------------------------ accepted

    @Test
    void theLocationsAreNamedAndEdgesSayTheirDirection() throws IOException {
        valid("network N { events a, b; clocks x; channels c; automaton A { location l0 inv x <= 1; location l1; "
                + "init l0; edge l0 -> l1 guard x == 1 sync c! emit {a}; }\n"
                + "automaton B { location m0; location m1; init m0; edge m0 -> m1 sync c? reset x emit {b}; } }",
                declaration -> {
                    Network network = declaration.network();
                    assertEquals("N", declaration.name().text());
                    assertEquals(9, declaration.name().position().column());
                    assertEquals("m.ctm", declaration.file());
                    assertEquals(Automaton.LocationForm.NAMED, network.automaton(0).locationForm());
                    assertEquals(Automaton.LocationForm.NAMED, network.automaton(1).locationForm());
                    assertEquals(Automaton.Direction.SEND, network.automaton(0).direction(0));
                    assertEquals(Automaton.Direction.RECEIVE, network.automaton(1).direction(0));
                });
    }

    @Test
    void aNameWrittenAgainInAListOfAnEdgeAddsNothing() throws IOException {
        valid(HEAD + "edge l -> m reset x, x emit {a, a}; edge m -> l reset x emit {a};" + TAIL, declaration -> {
            Automaton automaton = declaration.network().automaton(0);
            for (int edge = 0; edge < 2; edge++) {
                assertEquals(1, automaton.resetCount(edge));
                assertEquals(1, automaton.emissionCount(edge));
            }
        });
    }

    // ------------------------------------------------------------------ syntax

    @Test
    void thePartsOfANetworkAreRequiredInTheirOrder() throws IOException {
        fails("1:9", "'{'", "network { events a; }");
        fails("1:13", "'clocks'", "network N { clocks ; events a; }");
        fails("1:23", "'automaton'", "network N { events a; automaton A { location l; init l; } }");
        fails("1:41", "';'", "network N { events a; clocks ; channels ; automaton A { location l; init l; } }");
        fails("1:32", "'}'", "network N { events a; clocks ; }");
        fails("1:22", "end of file", "network N { events a;");
        fails("1:109", "end of file", HEAD + "edge l -> m;");
    }

    @Test
    void thePartsOfAnAutomatonAreRequiredInTheirOrder() throws IOException {
        fails("1:46", "'init'", "network N { events a; clocks ; automaton A { init l; } }");
        fails("1:58", "'}'", "network N { events a; clocks ; automaton A { location l; } }");
        fails("1:66", "'location'", "network N { events a; clocks ; automaton A { location l; init l; location m; } }");
        fails("1:58", "'edge'", "network N { events a; clocks ; automaton A { location l; edge l -> l; init l; } }");
        fails("1:57", "'init'", "network N { events a; clocks ; automaton A { location l init l; } }");
    }

    @Test
    void anInvariantIsAConjunctionOfUpperBounds() throws IOException {
        String head = "network N { events a; clocks x; automaton A { location l inv ";
        read(head + "true; init l; } }", file -> assertFalse(file.parsed()));
        assertEquals(List.of("RESERVED 1:62", "SYNTAX 1:66"), places());
        fails("1:64", "'=='", head + "x == 0; init l; } }");
        fails("1:69", "'||'", head + "x <= 1 || x < 2; init l; } }");
        fails("1:67", "'-1'", head + "x <= -1; init l; } }");
        fails("1:62", "'('", head + "(x <= 1); init l; } }");
    }

    @Test
    void theFormsOfAGuard() throws IOException {
        String head = HEAD + "edge l -> m guard ";
        fails("1:117", "'!='", head + "x != 1;" + TAIL);
        fails("1:117", "'-'", head + "x - y < 1;" + TAIL);
        fails("1:115", "'3'", head + "3 < x;" + TAIL);
        fails("1:120", "'<'", head + "true < 3;" + TAIL);
        fails("1:116", "';'", head + "x;" + TAIL);
        fails("1:115", "';'", head + ";" + TAIL);
        fails("1:121", "';'", head + "(x < 1;" + TAIL);
        fails("1:120", "')'", head + "x < 1);" + TAIL);
        fails("1:117", "'='", head + "x = 1;" + TAIL);
        fails("1:115", "';'", head + ";" + TAIL);
        assertEquals(List.of("expected '!', '(', 'false', 'true' or a name, found ';'"), messages());
        fails("1:121", "'}'", head + "x < 1 }" + TAIL);
        assertEquals(List.of("expected '&&', ';', 'emit', 'reset', 'sync', and 1 more, found '}'"), messages());
    }

    @Test
    void theFormsOfTheOtherPartsOfAnEdge() throws IOException {
        fails("1:115", "';'", HEAD + "edge l -> m sync c;" + TAIL);
        fails("1:114", "'!'", HEAD + "edge l -> m sync !c;" + TAIL);
        fails("1:115", "'c@0'", HEAD + "edge l -> m emit {c@0};" + TAIL);
        fails("1:114", "'a'", HEAD + "edge l -> m emit a;" + TAIL);
        fails("1:117", "'}'", HEAD + "edge l -> m emit {a,};" + TAIL);
        fails("1:117", "'guard'", HEAD + "edge l -> m reset x guard x < 1;" + TAIL);
        fails("1:118", "'reset'", HEAD + "edge l -> m emit {a} reset x;" + TAIL);
        fails("1:115", "';'", HEAD + "edge l -> m reset ;" + TAIL);
        fails("1:109", "'['", HEAD + "edge l -> m [1,1];" + TAIL);
    }

    /** Checks that a file fails with the one syntax error at {@code place} that has the given message. */
    private void failsWith(String place, String message, String text) throws IOException {
        fails(place, message.substring(message.indexOf(", found ") + ", found ".length()), text);
        assertEquals(List.of(message), messages(), text);
    }

    @Test
    void afterACommaOfAListOnlyANameIsExpected() throws IOException {
        failsWith("1:23", "expected a name, found ';'", "network N { events a, ; clocks ;");
        failsWith("1:33", "expected a name, found ';'", "network N { events a; clocks x, ;");
        failsWith("1:45", "expected a name, found ';'", "network N { events a; clocks x; channels c, ;");
        failsWith("1:118", "expected a name, found ';'", HEAD + "edge l -> m reset x, ;" + TAIL);
        failsWith("1:117", "expected a name, found '}'", HEAD + "edge l -> m emit {a,};" + TAIL);
    }

    @Test
    void theFirstNameOfAListMayBeMissingWhereTheListMayBeEmpty() throws IOException {
        failsWith("1:20", "expected ';' or a name, found '1'", "network N { events 1");
        failsWith("1:30", "expected ';' or a name, found '1'", "network N { events a; clocks 1");
        failsWith("1:42", "expected a name, found '1'", "network N { events a; clocks x; channels 1");
        failsWith("1:115", "expected a name, found '1'", HEAD + "edge l -> m reset 1;" + TAIL);
        failsWith("1:115", "expected '}' or a name, found '1'", HEAD + "edge l -> m emit {1};" + TAIL);
    }

    @Test
    void theErrorsInALocationNameAllThatMayFollow() throws IOException {
        String head = "network N { events a; clocks x; automaton A { location ";
        failsWith("1:56", "expected a name, found ';'", head + ";");
        failsWith("1:58", "expected ';' or 'inv', found '{'", head + "l {;");
        failsWith("1:62", "expected a name, found ';'", head + "l inv ;");
        failsWith("1:63", "expected '<' or '<=', found ';'", head + "l inv x;");
        failsWith("1:68", "expected '&&' or ';', found 'init'", head + "l inv x < 1 init l;");
        failsWith("1:71", "expected a name, found ';'", head + "l inv x < 1 && ;");
    }

    @Test
    void anEndingErrorDropsTheDiagnosticsOfTheChecks() throws IOException {
        read("network N { events a, a; clocks x; automaton A { location l inv x <= " + D1001 + "; init l; } }",
                file -> assertFalse(file.parsed()));
        assertEquals(List.of("NUMBER 1:70"), places());
        read(HEAD + "edge l -> z guard x < " + D1001 + ";" + TAIL, file -> assertFalse(file.parsed()));
        assertEquals(List.of("NUMBER 1:119"), places());
        String text = "network N { events a, a; clocks true; automaton A { location l; init z; } }";
        read(text + " x", file -> assertEquals(List.of(), file.declarations()));
        assertEquals(List.of("RESERVED 1:33", "SYNTAX 1:77"), places());
        invalid(text, "DUP 1:23", "RESERVED 1:33", "UNDECLARED 1:70");
        assertEquals(List.of(33, 23, 70), found.stream().map(Diagnostic::column).toList(), "the order of the sink");
    }

    // ------------------------------------------------------------------ names

    @Test
    void aNameIsDeclaredOnceInItsKind() throws IOException {
        invalid("network N { events a, b, a; clocks x, x; channels c, c, c; automaton A { location l; init l; } }",
                "DUP 1:26", "DUP 1:39", "DUP 1:54", "DUP 1:57");
        String channel = "channel 'c' is declared twice in network N (first at line 1)";
        assertEquals(List.of("event 'a' is declared twice in network N (first at line 1)",
                "clock 'x' is declared twice in network N (first at line 1)", channel, channel), messages());
        invalid("network N { events a; clocks ; automaton A { location l; init l; } automaton A { location l; init l; }"
                + " }", "DUP 1:78", "DUP 1:91");
        assertEquals(List.of("automaton 'A' is declared twice in network N (first at line 1)",
                "location 'l' is declared in automaton A (line 1) and in automaton A of network N"), messages());
    }

    /** Lists the messages of the last read by position. */
    private List<String> messages() {
        return ModelReaderTest.listed(found).stream().map(line -> line.split(" ", 3)[2]).toList();
    }

    private static String reserved(String word) {
        return "'" + word + "' is a reserved word and cannot be a name";
    }

    @Test
    void aLocationIsDeclaredOnceInTheNetwork() throws IOException {
        invalid("network N { events a; clocks ; automaton A { location l; location l; init l; } }", "DUP 1:67");
        assertEquals(List.of("location 'l' is declared twice in automaton A of network N (first at line 1)"),
                messages());
        String third = "location 'l' is declared in automaton A (line 1) and in automaton B of network N";
        invalid("network N { events a; clocks ; automaton A { location l; init l; } automaton B { location l; init l; }"
                + " }", "DUP 1:91");
        assertEquals(List.of(third), messages());
        invalid("network N { events a; clocks ; automaton A { location l; init l; } automaton B { location l; "
                + "location l; init l; } }", "DUP 1:91", "DUP 1:103");
        assertEquals(List.of(third, "location 'l' is declared twice in automaton B of network N (first at line 1)"),
                messages());
        invalid("network N { events a; clocks ; automaton A { location l; init l; }\nautomaton B { location l; "
                + "init l; } }", "DUP 2:24");
        assertEquals(List.of(third), messages());
    }

    @Test
    void aMessageNamesTheFirstDeclaration() throws IOException {
        invalid("network N { events a,\na,\na; clocks ;\nautomaton A { location l;\nlocation l; init l; }\n"
                + "automaton B { location l;\nlocation l;\nlocation l; init l; }\nautomaton C { location l;\n"
                + "location l; init l; } }\n",
                "DUP 2:1", "DUP 3:1", "DUP 5:10", "DUP 6:24", "DUP 7:10", "DUP 8:10", "DUP 9:24", "DUP 10:10");
        assertEquals(List.of("event 'a' is declared twice in network N (first at line 1)",
                "event 'a' is declared twice in network N (first at line 1)",
                "location 'l' is declared twice in automaton A of network N (first at line 4)",
                "location 'l' is declared in automaton A (line 4) and in automaton B of network N",
                "location 'l' is declared twice in automaton B of network N (first at line 6)",
                "location 'l' is declared twice in automaton B of network N (first at line 6)",
                "location 'l' is declared in automaton A (line 4) and in automaton C of network N",
                "location 'l' is declared twice in automaton C of network N (first at line 9)"), messages());
    }

    @Test
    void aLocationWithTheNameOfAnEventHasOnlyThatDiagnostic() throws IOException {
        invalid("network N { events a; clocks ; automaton A { location a; location a; init a; } }",
                "EVENT-LOC 1:55", "EVENT-LOC 1:67");
        String message = "'a' is both an event and a location name of network N";
        assertEquals(List.of(message, message), messages());
        invalid("network N { events a; clocks ; automaton A { location a; init a; } automaton B { location a; init a; }"
                + " }", "EVENT-LOC 1:55", "EVENT-LOC 1:91");
        assertEquals(List.of(message, message), messages());
    }

    @Test
    void everyUseOfAnUndeclaredNameIsReported() throws IOException {
        invalid("network N { events a; clocks x; channels c; automaton A { location l inv z <= 1 && z < 2; init k; "
                + "edge l -> n guard z < 1 || x < 1 && !z > 3 sync d! reset z, x, z emit {e, a, e}; edge n -> l; } }",
                "UNDECLARED 1:74", "UNDECLARED 1:84", "UNDECLARED 1:96", "UNDECLARED 1:109", "UNDECLARED 1:117",
                "UNDECLARED 1:136", "UNDECLARED 1:147", "UNDECLARED 1:156", "UNDECLARED 1:162", "UNDECLARED 1:170",
                "UNDECLARED 1:176", "UNDECLARED 1:185");
        String clock = "clock 'z' is not declared in network N";
        String location = "location 'n' is not declared in automaton A of network N";
        String event = "event 'e' is not declared in network N";
        assertEquals(List.of(clock, clock, "location 'k' is not declared in automaton A of network N", location, clock,
                clock, "channel 'd' is not declared in network N", clock, clock, event, event, location), messages());
        invalid(HEAD + "edge l -> m guard x < 3 && z < 4 && (true || z == 1);" + TAIL,
                "UNDECLARED 1:124", "UNDECLARED 1:142");
        assertEquals(List.of(clock, clock), messages());
    }

    @Test
    void aLocationOfAnotherAutomatonIsNotDeclared() throws IOException {
        invalid("network N { events a; clocks ; automaton A { location l; init l; } automaton B { location m; init l; "
                + "edge m -> l; } }", "UNDECLARED 1:99", "UNDECLARED 1:112");
        String message = "location 'l' is not declared in automaton B of network N";
        assertEquals(List.of(message, message), messages());
    }

    // ------------------------------------------------------------------ reserved words

    @Test
    void aReservedWordThatIsDeclaredCountsAsDeclared() throws IOException {
        valid("network N { events true, true; clocks ; automaton A { location l; init l; edge l -> l emit {true}; } }",
                declaration -> {
                    assertEquals(1, declaration.network().eventCount());
                    assertEquals("true", declaration.network().event(0));
                }, "RESERVED 1:20", "RESERVED 1:26", "RESERVED 1:93");
        valid("network N { events a; clocks fresh; automaton A { location l inv fresh <= 1; init l; edge l -> l "
                + "guard fresh < 1 reset fresh; } }",
                declaration -> assertEquals("fresh", declaration.network().clock(0)),
                "RESERVED 1:30", "RESERVED 1:66", "RESERVED 1:104", "RESERVED 1:120");
        valid("network true { events a; clocks ; automaton A { location l; init l; } }",
                declaration -> assertEquals("true", declaration.name().text()), "RESERVED 1:9");
    }

    @Test
    void aReservedWordWithoutASingleReadingMakesTheNetworkInvalid() throws IOException {
        invalid("network N { events a; clocks ; automaton A { location true; init true; } automaton B { location true; "
                + "init true; } }", "RESERVED 1:55", "RESERVED 1:66", "RESERVED 1:97", "RESERVED 1:108");
        invalid("network N { events true; clocks ; automaton true { location true; init l; } }",
                "RESERVED 1:20", "RESERVED 1:45", "RESERVED 1:61", "UNDECLARED 1:72");
        assertEquals(List.of(reserved("true"), reserved("true"), reserved("true"),
                "location 'l' is not declared in automaton true of network N"), messages());
        invalid("network N { events true; clocks ; automaton A { location true; init true; } }",
                "RESERVED 1:20", "RESERVED 1:58", "RESERVED 1:69");
        invalid("network N { events a; clocks ; automaton true { location l; init l; } automaton true { location m; "
                + "init m; } }", "RESERVED 1:42", "RESERVED 1:81");
    }

    @Test
    void aReservedWordThatIsNotDeclaredMakesTheNetworkInvalid() throws IOException {
        invalid(HEAD + "edge l -> m guard fresh < 3;" + TAIL, "RESERVED 1:115");
        invalid(HEAD + "edge l -> true sync fresh! reset z emit {true, z};" + TAIL,
                "RESERVED 1:107", "RESERVED 1:117", "UNDECLARED 1:130", "RESERVED 1:138", "UNDECLARED 1:144");
        assertEquals(List.of(reserved("true"), reserved("fresh"), "clock 'z' is not declared in network N",
                reserved("true"), "event 'z' is not declared in network N"), messages());
    }

    // ------------------------------------------------------------------ messages and files

    @Test
    void namesInMessagesAreCut() throws IOException {
        String n = "n".repeat(40);
        String cut = "n".repeat(32) + "...";
        String network = "network " + n + " { events e; clocks ; ";
        String other = "m".repeat(40);
        String cutOther = "m".repeat(32) + "...";
        read("network " + n + " { events " + n + ", " + n + "; clocks ; automaton A { location " + n + "; init z; "
                + "edge " + other + " -> " + other + " sync " + other + "?; } }", file -> { });
        assertEquals(List.of("event '" + cut + "' is declared twice in network " + cut + " (first at line 1)",
                "'" + cut + "' is both an event and a location name of network " + cut,
                "location 'z' is not declared in automaton A of network " + cut,
                "location '" + cutOther + "' is not declared in automaton A of network " + cut,
                "location '" + cutOther + "' is not declared in automaton A of network " + cut,
                "channel '" + cutOther + "' is not declared in network " + cut), messages());
        read(network + "automaton " + n + " { location " + n + "; location " + n + "; init " + n + "; } automaton "
                + other + " { location " + n + "; init " + n + "; } }", file -> { });
        assertEquals(List.of(
                "location '" + cut + "' is declared twice in automaton " + cut + " of network " + cut
                        + " (first at line 1)",
                "location '" + cut + "' is declared in automaton " + cut + " (line 1) and in automaton " + cutOther
                        + " of network " + cut), messages());
    }

    @Test
    void theDeclarationsOfAFileAreIndependent() throws IOException {
        read("dtg N { events a; state q; init q; }\n"
                + "network M { events a, b, a; clocks x, x; channels c, c, c; automaton A { location l; init l; } }\n"
                + "network N { events a; clocks ; automaton A { location l; init l; } }\n", file -> {
                    assertEquals(3, file.declarations().size());
                    DtgDeclaration dtg = assertInstanceOf(DtgDeclaration.class, file.declarations().get(0));
                    assertEquals(1, dtg.dtg().stateCount());
                    isInvalid(file.declarations().get(1));
                    isInvalid(file.declarations().get(2));
                });
        assertEquals(List.of("DUP 2:26", "DUP 2:39", "DUP 2:54", "DUP 2:57", "NAME-DUP 3:9"), places());
        assertEquals("declaration 'N' is declared twice in m.ctm (first at line 1)", messages().get(4));
    }
}
