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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.InvalidDeclaration;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.core.api.UnavailableDeclaration;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests the reading of model files: declarations, diagnostics, positions and accounting. */
class ModelReaderTest {

    @TempDir
    Path directory;

    private Path write(String name, String text) throws IOException {
        return write(name, text.getBytes(StandardCharsets.UTF_8));
    }

    private Path write(String name, byte[] bytes) throws IOException {
        Path path = directory.resolve(name);
        Files.write(path, bytes);
        return path;
    }

    /** The diagnostics given to the sink, in the order given. */
    private final List<Diagnostic> found = new ArrayList<>();

    /** Lists diagnostics as {@code line:column CODE message}, in the order of position, code and message. */
    static List<String> listed(List<Diagnostic> diagnostics) {
        return diagnostics.stream().sorted(Comparator.comparingInt(Diagnostic::line)
                .thenComparingInt(Diagnostic::column).thenComparing(Diagnostic::code)
                .thenComparing(Diagnostic::message))
                .map(d -> d.line() + ":" + d.column() + " " + d.code() + " " + d.message()).toList();
    }

    /** Reads a model file into {@link #found}. */
    private ModelFile read(Path path, Budget budget) throws IOException {
        found.clear();
        return ModelReader.readCtm(path, budget, found::add);
    }

    /** Reads a model file of the given text and returns its diagnostics, closing the result. */
    private List<String> diagnostics(String text) throws IOException {
        Budget budget = Budget.unlimited();
        read(write("m.ctm", text), budget).close();
        assertEquals(0, budget.accountedMemory(), "nothing stays accounted after close");
        return listed(found);
    }

    @Test
    void aDtgDeclarationIsReadIntoAGraphWithItsNamesAndAccounting() throws IOException {
        Budget budget = Budget.unlimited();
        Path path = write("m.ctm", "dtg M { events a; state q0 {a}; state q1; edge q0 -> q1 [1,1]; "
                + "edge q1 -> q1 [1,1]; init q0; }");
        try (ModelFile file = read(path, budget)) {
            assertTrue(file.parsed());
            assertEquals(path.toString(), file.file());
            assertEquals(List.of(), found);
            assertEquals(1, file.declarations().size());
            DtgDeclaration declaration = (DtgDeclaration) file.declarations().get(0);
            assertEquals("M", declaration.name().text());
            assertEquals(1, declaration.name().position().line());
            assertEquals(5, declaration.name().position().column());
            assertEquals(path.toString(), declaration.file());
            Dtg dtg = declaration.dtg();
            assertEquals("q0", declaration.stateName(0));
            assertEquals("q1", declaration.stateName(1));
            assertEquals(0, dtg.initialState().getAsInt());
            assertEquals(0, dtg.proposition("a").getAsInt());
            assertEquals(1, declaration.eventCount());
            assertEquals(1, dtg.edgeEnd(1) - dtg.edgeStart(1));
            assertTrue(dtg.labelContains(dtg.label(0), 0));
            assertEquals(dtg.accountedBytes() + 736, declaration.accountedBytes(),
                    "2 * (8 + 48) + 16 for q0, q1, 48 + 64 + 104 for the declaration M, 392 for the graph's fixed part");
            assertEquals(declaration.accountedBytes() + 48 + 280, budget.accountedMemory(),
                    "no map stays accounted; 48 for the list of one entry, 280 for the result");
            assertEquals(budget.accountedMemory(), file.accountedBytes());
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void eventsComeBeforePropositionsAndEdgesKeepTheirWrittenOrder() throws IOException {
        Budget budget = Budget.unlimited();
        Path path = write("m.ctm", "// a model\r\ndtg D {\n  events b, a;\n  props p, c@007;\n"
                + "  state edge {p, c@7, a};\n  state init;\n  edge edge -> init [0, inf);\n"
                + "  edge edge -> edge [2, 0000000000000000000000000000000000002];\n"
                + "  edge edge -> init [1, 99999999999999999999999];\n  init init;\n}\n");
        try (ModelFile file = read(path, budget)) {
            assertEquals(List.of(), found);
            DtgDeclaration declaration = (DtgDeclaration) file.declarations().get(0);
            Dtg dtg = declaration.dtg();
            assertEquals(List.of("b", "a", "p", "c@7"), List.of(dtg.propositionName(0), dtg.propositionName(1),
                    dtg.propositionName(2), dtg.propositionName(3)));
            assertEquals(2, declaration.eventCount());
            assertEquals(List.of("edge", "init"), List.of(declaration.stateName(0), declaration.stateName(1)));
            assertEquals(1, dtg.initialState().getAsInt());
            assertEquals(3, dtg.labelSize(dtg.label(0)));
            int first = dtg.edgeStart(0);
            assertEquals(3, dtg.edgeEnd(0) - first);
            assertTrue(dtg.isUpperInfinite(first));
            assertEquals(Ext.of(2), dtg.upper(first + 1));
            assertEquals(Ext.of(new java.math.BigInteger("99999999999999999999999")), dtg.upper(first + 2));
        }
    }

    @Test
    void anEdgeIntervalMustNotBeEmpty() throws IOException {
        String model = "dtg M {\n  events a;\n  state q0;\n  state q1;\n  edge q0 -> q1 [3,2];\n  init q0;\n}\n";
        assertEquals(List.of("5:17 E-CTM-INTERVAL interval [3,2] is empty: 3 is greater than 2"), diagnostics(model));
        assertEquals(List.of(), diagnostics(model.replace("[3,2]", "[2,2]")));
        assertEquals(List.of("5:17 E-CTM-INTERVAL interval [30,2] is empty: 30 is greater than 2"),
                diagnostics(model.replace("[3,2]", "[030,002]")));
    }

    @Test
    void namesAreDeclaredOnceAndUsedOnlyWhenDeclared() throws IOException {
        Path path = write("m.ctm", "dtg M {\n  events a;\n  state q0;\n  state q0;\n  state q1 {a, z};\n"
                + "  edge q0 -> q9 [0,1];\n  init q0;\n}\ndtg M {\n  events a;\n  state r;\n  init r;\n}\n");
        Budget budget = Budget.unlimited();
        try (ModelFile file = read(path, budget)) {
            assertEquals(List.of(
                    "4:9 E-CTM-DUP state 'q0' is declared twice in dtg M (first at line 3)",
                    "5:16 E-CTM-UNDECLARED label 'z' is not declared in dtg M",
                    "6:14 E-CTM-UNDECLARED state 'q9' is not declared in dtg M",
                    "9:5 E-CTM-NAME-DUP declaration 'M' is declared twice in " + path + " (first at line 1)"),
                    listed(found));
            assertTrue(file.parsed());
            assertEquals(2, file.declarations().size(), "both declarations of a name are kept");
            InvalidDeclaration first = (InvalidDeclaration) file.declarations().get(0);
            assertEquals(1, first.vocabularySize());
            assertEquals(9, file.declarations().get(1).name().position().line());
            assertTrue(file.declarations().get(1) instanceof InvalidDeclaration);
        }
        assertEquals(0, budget.accountedMemory());
        assertEquals(List.of(), diagnostics("dtg M { events a; state q1 {a, a}; init q1; }"));
    }

    @Test
    void theLabelOfARepeatedStateIsStillChecked() throws IOException {
        assertEquals(List.of("1:34 E-CTM-DUP state 'q' is declared twice in dtg M (first at line 1)",
                "1:37 E-CTM-UNDECLARED label 'z' is not declared in dtg M"),
                diagnostics("dtg M { events a; state q; state q {z}; init q; }"));
        Budget budget = Budget.unlimited();
        try (ModelFile file = read(write("m.ctm", "dtg M { events a; state true; state true {z}; init true; }"),
                budget)) {
            assertEquals(List.of("1:25 E-CTM-RESERVED 'true' is a reserved word and cannot be a name",
                    "1:37 E-CTM-RESERVED 'true' is a reserved word and cannot be a name",
                    "1:43 E-CTM-UNDECLARED label 'z' is not declared in dtg M",
                    "1:52 E-CTM-RESERVED 'true' is a reserved word and cannot be a name"), listed(found));
            assertTrue(file.parsed());
            assertTrue(file.declarations().get(0) instanceof InvalidDeclaration,
                    "an undeclared label element makes the dtg invalid");
        }
        assertEquals(0, budget.accountedMemory());
        assertEquals(List.of("1:34 E-CTM-DUP state 'q' is declared twice in dtg M (first at line 1)"),
                diagnostics("dtg M { events a; state q; state q {a}; init q; }"),
                "a declared label element of a repeated state needs no diagnostic");
    }

    @Test
    void duplicateEventsAndPropositionsAreReportedWithTheFirstLine() throws IOException {
        assertEquals(List.of("1:25 E-CTM-EVENT-PROP 'a' is declared both as an event and as a proposition of dtg M"),
                diagnostics("dtg M { events a; props a; state q; init q; }"));
        assertEquals(List.of("2:3 E-CTM-DUP event 'a' is declared twice in dtg M (first at line 1)",
                "2:15 E-CTM-DUP proposition 'p' is declared twice in dtg M (first at line 2)",
                "2:27 E-CTM-UNDECLARED label 'c@1' is not declared in dtg M",
                "2:39 E-CTM-UNDECLARED state 'r' is not declared in dtg M"),
                diagnostics("dtg M { events a,\n  a; props p, p; state q {c@01}; init r; }"));
    }

    @Test
    void aDeclarationWithAFaultIsInvalidWithItsVocabularyAndNoGraph() throws IOException {
        Budget budget = Budget.unlimited();
        try (ModelFile file = read(write("m.ctm", "dtg M { events e, f; props p; state a; state b; init c; }"),
                budget)) {
            assertEquals(List.of("1:54 E-CTM-UNDECLARED state 'c' is not declared in dtg M"), listed(found));
            InvalidDeclaration invalid = (InvalidDeclaration) file.declarations().get(0);
            assertEquals(List.of("e", "f", "p"), List.of(invalid.vocabularyName(0), invalid.vocabularyName(1),
                    invalid.vocabularyName(2)));
            assertEquals(2, invalid.eventCount());
            assertEquals(56, InvalidDeclaration.vocabularyBytes(1));
            assertEquals(16 + 3 * 56 + 216, invalid.accountedBytes(),
                    "the vocabulary's header, its names, and 48 + 64 + 104 for the declaration M");
            assertEquals(invalid.accountedBytes() + 48 + 280, budget.accountedMemory(),
                    "and the list of one entry and the result");
        }
        assertEquals(0, budget.accountedMemory());
        try (ModelFile file = read(write("m.ctm", "dtg M { events e; state a; edge a -> a [2,1]; props p; }"),
                budget)) {
            assertFalse(file.parsed(), "a syntax error after the fault ends the file");
        }
        assertEquals(0, budget.accountedMemory());
        try (ModelFile file = read(write("m.ctm", "dtg M { events e; state a {e}; state b {f};\n"
                + "  edge a -> b [0,1]; init a; }"), budget)) {
            assertEquals(List.of("1:41 E-CTM-UNDECLARED label 'f' is not declared in dtg M"), listed(found));
            InvalidDeclaration invalid = (InvalidDeclaration) file.declarations().get(0);
            assertEquals(1, invalid.vocabularySize());
            assertEquals(16 + 56 + 216, invalid.accountedBytes(), "the vocabulary of one name and the declaration");
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void staticCheckDiagnosticsWaitForTheEndOfTheFile() throws IOException {
        Budget budget = Budget.unlimited();
        Path path = write("m.ctm", "dtg M { events a; state q; state q; init q; }\ndtg true { events a; }");
        try (ModelFile file = read(path, budget)) {
            assertFalse(file.parsed());
            assertEquals(List.of("2:5 E-CTM-RESERVED 'true' is a reserved word and cannot be a name",
                    "2:22 E-CTM-SYNTAX expected 'props' or 'state', found '}'"), listed(found),
                    "the duplicate state of a file that fails is dropped");
        }
        assertEquals(0, budget.accountedMemory());
        List<String> order = new ArrayList<>();
        ModelReader.readCtm(write("m.ctm", "dtg M { events a; state q; state q; init true; }"), budget,
                d -> order.add(d.code())).close();
        assertEquals(List.of("E-CTM-RESERVED", "E-CTM-DUP"), order, "reading at once, the static checks at the end");
    }

    @Test
    void reservedWordsAreReportedAndTakenAsNames() throws IOException {
        assertEquals(List.of("1:25 E-CTM-RESERVED 'true' is a reserved word and cannot be a name"),
                diagnostics("dtg M { events a; props true; state q; init q; }"));
        assertEquals(List.of("1:5 E-CTM-RESERVED 'false' is a reserved word and cannot be a name",
                "1:29 E-CTM-RESERVED 'fresh' is a reserved word and cannot be a name",
                "1:41 E-CTM-RESERVED 'fresh' is a reserved word and cannot be a name"),
                diagnostics("dtg false { events a; state fresh; init fresh; }"));
        assertEquals(List.of(), diagnostics("dtg dtg { events events, inf; props state; state edge {state};"
                + " state init; edge edge -> init [0,inf); init init; }"));
        String reserved = " E-CTM-RESERVED '%s' is a reserved word and cannot be a name";
        assertEquals(List.of("1:25" + reserved.formatted("true"), "1:37" + reserved.formatted("true"),
                "1:43" + reserved.formatted("true"), "1:55" + reserved.formatted("false"),
                "1:64" + reserved.formatted("false"), "1:82" + reserved.formatted("true")),
                diagnostics("dtg M { events a; state true; state true {true}; edge false -> false [0,1]; "
                        + "init true; }"), "a reserved word gets no other diagnostic");
    }

    @Test
    void aNetworkIsReadAndAnRdtgIsRefusedButKeepsItsNameAndItsBodyIsTokenized() throws IOException {
        Budget budget = Budget.unlimited();
        Path path = write("m.ctm", "network N { events a; clocks ; automaton A { location l; init l; } }\n"
                + "dtg N { events a; state q; init q; }\nrdtg R { events e; { } }\n");
        try (ModelFile file = read(path, budget)) {
            assertEquals(List.of(
                    "2:5 E-CTM-NAME-DUP declaration 'N' is declared twice in " + path + " (first at line 1)",
                    "3:1 E-FEATURE-UNAVAILABLE 'rdtg' declarations are not implemented in this build"),
                    listed(found));
            assertEquals(3, file.declarations().size());
            NetworkDeclaration network = (NetworkDeclaration) file.declarations().get(0);
            assertEquals(1288, network.accountedBytes());
            assertEquals(ModelDeclaration.Kind.NETWORK, network.kind());
            assertEquals("N", network.name().text());
            assertTrue(file.declarations().get(1) instanceof InvalidDeclaration, "a later name is still read");
            UnavailableDeclaration rdtg = (UnavailableDeclaration) file.declarations().get(2);
            assertEquals(48 + 64 + 104, rdtg.accountedBytes(),
                    "a declaration object, its reservation and its one-character name leaf");
            assertEquals(ModelDeclaration.Kind.RDTG, rdtg.kind());
            assertEquals("R", rdtg.name().text());
        }
        assertEquals(0, budget.accountedMemory());
        assertEquals(List.of("2:1 E-CTM-SYNTAX expected 'clocks', found end of file"),
                diagnostics("network N { events a;\n"));
        assertEquals(List.of("1:1 E-FEATURE-UNAVAILABLE 'rdtg' declarations are not implemented in this build",
                "1:12 E-CTM-SYNTAX expected '}', found character U+0025"), diagnostics("rdtg R { x %"));
        assertEquals(List.of("1:1 E-FEATURE-UNAVAILABLE 'rdtg' declarations are not implemented in this build",
                "1:14 E-CTM-SYNTAX expected '}', found '-3x'"), diagnostics("rdtg R { c ? -3x }"));
    }

    @Test
    void aDtgWithPropositionsStillNeedsAState() throws IOException {
        assertEquals(List.of("1:28 E-CTM-SYNTAX expected 'state', found 'stat'"),
                diagnostics("dtg M { events a; props p; stat q; init q; }"));
        assertEquals(List.of("1:28 E-CTM-SYNTAX expected 'state', found 'init'"),
                diagnostics("dtg M { events a; props p; init q; }"));
        assertEquals(List.of("1:28 E-CTM-SYNTAX expected 'state', found 'st'"),
                diagnostics("dtg M { events a; props p; st\u00e9 q; init q; }"));
    }

    @Test
    void theFirstSyntaxErrorEndsTheFileAndDropsItsDeclarations() throws IOException {
        Budget budget = Budget.unlimited();
        Path path = write("m1.ctm", "dtg Z { events a; state q; init q; }\ndtg A {\n  events a;\n  state q0\n"
                + "  init q0;\n}\n" + "x".repeat(200_000));
        try (ModelFile file = read(path, budget)) {
            assertFalse(file.parsed());
            assertEquals(List.of("5:3 E-CTM-SYNTAX expected ';' or '{', found 'init'"), listed(found));
            assertEquals(List.of(), file.declarations());
        }
        assertEquals(0, budget.accountedMemory());
        assertEquals(List.of("1:25 E-CTM-RESERVED 'true' is a reserved word and cannot be a name",
                "2:1 E-CTM-SYNTAX expected 'edge', 'init' or 'state', found '}'"),
                diagnostics("dtg M { events a; state true; state b {z};\n}"));
        assertEquals(List.of("1:1 E-CTM-SYNTAX expected 'dtg', 'network', 'rdtg' or end of file, found 'check'"),
                diagnostics("check C { }"));
        assertEquals(List.of("1:16 E-CTM-SYNTAX expected ';' or a name, found '1'"), diagnostics("dtg M { events 1"));
        assertEquals(List.of("1:41 E-CTM-SYNTAX expected 'inf' or a number, found '-1'"),
                diagnostics("dtg M { events ; state q;edge q -> q [0,-1]; init q; }"));
    }

    @Test
    void afterACommaOfAListOnlyANameIsExpected() throws IOException {
        assertEquals(List.of("1:19 E-CTM-SYNTAX expected a name, found ';'"),
                diagnostics("dtg M { events a, ; state q; init q; }"));
        assertEquals(List.of("1:28 E-CTM-SYNTAX expected a location or a name, found ';'"),
                diagnostics("dtg M { events a; props p, ; state q; init q; }"));
        assertEquals(List.of("1:30 E-CTM-SYNTAX expected a location or a name, found '}'"),
                diagnostics("dtg M { events a; state q {a,}; init q; }"));
    }

    @Test
    void theBracesAfterAStateMayBeEmpty() throws IOException {
        assertEquals(List.of(), diagnostics("dtg M { events a; state q {}; edge q -> q [0,1]; init q; }"));
        assertEquals(List.of("1:28 E-CTM-SYNTAX expected '}', a location or a name, found ';'"),
                diagnostics("dtg M { events a; state q {;"));
    }

    @Test
    void encodingAndLexicalErrorsHaveTheirOwnCodesAndPositions() throws IOException {
        assertEquals(List.of("1:41 E-CTM-SYNTAX expected ',' or '}', found '@'"),
                diagnostics("dtg M { events ; props p; state q {Left @ 0}; init q; }"));
        assertEquals(List.of("1:25 E-CTM-SYNTAX expected ',' or ';', found '@3x'"),
                diagnostics("dtg M { events ; props c@3x; }"));
        byte[] bad = {'/', '/', ' ', (byte) 0xC3, (byte) 0xA9, (byte) 0xFF, '\n', 'd', 't', 'g'};
        Budget budget = Budget.unlimited();
        try (ModelFile file = read(write("e.ctm", bad), budget)) {
            assertFalse(file.parsed());
            assertEquals(List.of("1:5 E-CTM-ENCODING the file is not valid UTF-8: byte 0xFF"),
                    listed(found));
        }
        assertEquals(List.of("1:5 E-CTM-SYNTAX expected a name, found character U+00E9"),
                diagnostics("dtg é {"));
        assertEquals(List.of("1:7 E-CTM-SYNTAX expected '{', found '/' (only // comments are supported)"),
                diagnostics("dtg M /* x */"));
        assertEquals(List.of(), diagnostics("\uFEFFdtg M { events ; state q; init q; } // end"));
    }

    @Test
    void aLocationNameIsOneTokenWithoutSpaceOrCommentInside() throws IOException {
        assertEquals(List.of(), diagnostics("dtg M { events a; props Left@0; state q; init q; }"));
        assertEquals(List.of("1:30 E-CTM-SYNTAX expected ',' or ';', found '@'"),
                diagnostics("dtg M { events a; props Left @ 0; state q; init q; }"));
        assertEquals(List.of("1:29 E-CTM-SYNTAX expected ',' or ';', found '@'"),
                diagnostics("dtg M { events a; props Left@ 0; state q; init q; }"));
        assertEquals(List.of("2:1 E-CTM-SYNTAX expected ',' or ';', found '@0'"),
                diagnostics("dtg M { events a; props Left// c\n@0; state q; init q; }"));
        assertEquals(List.of("1:38 E-CTM-SYNTAX expected 'dtg', 'network', 'rdtg' or end of file, found character"
                + " U+0025"), diagnostics("dtg M { events a; state q; init q; } %"));
    }

    @Test
    void anUnavailableDeclarationIsSkippedWithEveryTokenOfItsBodyAndItsEndIsFound() throws IOException {
        String rdtg = "1:1 E-FEATURE-UNAVAILABLE 'rdtg' declarations are not implemented in this build";
        String body = " N { events a; clocks ; channels c; automaton A { location l;"
                + " init l; edge l -> l sync c ?; } automaton B { location m; init m; edge m -> m sync c !; } }";
        assertEquals(List.of(rdtg), diagnostics("rdtg" + body));
        assertEquals(List.of(rdtg, "1:19 E-CTM-SYNTAX expected '}', found end of file"),
                diagnostics("rdtg N { events a;"));
        assertEquals(List.of(rdtg, "2:1 E-CTM-SYNTAX expected '}', found end of file"),
                diagnostics("rdtg N { events a;\n"));
        assertEquals(List.of(), diagnostics("network" + body), "a network is read");
        assertEquals(List.of("1:22 E-CTM-SYNTAX expected 'clocks', found end of file"),
                diagnostics("network N { events a;"));
    }

    @Test
    void aLimitEndsTheReadWithNothingAccounted() throws IOException {
        StringBuilder text = new StringBuilder("dtg M { events a;");
        for (int i = 0; i < 1000; i++) {
            text.append(" state s").append(i).append(';');
        }
        text.append(" init s0; }");
        Path path = write("big.ctm", text.toString());
        Budget states = Budget.of(10, Budget.NO_LIMIT, Budget.NO_LIMIT);
        LimitExceeded tooMany = assertThrows(LimitExceeded.class, () -> read(path, states));
        assertEquals(LimitExceeded.Kind.STATES, tooMany.kind());
        assertEquals(0, states.accountedMemory());
        Budget memory = Budget.of(Budget.NO_LIMIT, 100_000, Budget.NO_LIMIT);
        assertEquals(LimitExceeded.Kind.MEMORY,
                assertThrows(LimitExceeded.class, () -> read(path, memory)).kind());
        assertEquals(0, memory.accountedMemory());
        Budget sinkFull = Budget.unlimited();
        Path faulty = write("f.ctm", "dtg M { events a; state q; state q; init q; }");
        assertThrows(LimitExceeded.class, () -> ModelReader.readCtm(faulty, sinkFull, d -> {
            throw new LimitExceeded(LimitExceeded.Kind.MEMORY, "full");
        }));
        assertEquals(0, sinkFull.accountedMemory(), "a sink that cannot keep a diagnostic ends the read cleanly");
    }

    @Test
    void argumentsAreCheckedByName() throws IOException {
        assertEquals("path",
                assertThrows(NullPointerException.class, () -> ModelReader.readCtm(null, null, null)).getMessage());
        Path path = write("m.ctm", "");
        assertEquals("budget",
                assertThrows(NullPointerException.class, () -> ModelReader.readCtm(path, null, null)).getMessage());
        assertEquals("sink", assertThrows(NullPointerException.class,
                () -> ModelReader.readCtm(path, Budget.unlimited(), null)).getMessage());
        assertThrows(IOException.class, () -> read(directory.resolve("missing.ctm"), Budget.unlimited()));
        try (ModelFile empty = read(path, Budget.unlimited())) {
            assertTrue(empty.parsed());
            assertEquals(List.of(), empty.declarations());
        }
    }

    @Test
    void aNameDeclaredEarlierInTheSameFileMakesTheLaterDeclarationInvalid() throws IOException {
        Budget budget = Budget.unlimited();
        Path twice = write("f.ctm", "dtg M { events a; state q; init q; }\ndtg M { events b; state p; init p; }");
        try (ModelFile file = read(twice, budget)) {
            assertEquals(List.of("2:5 E-CTM-NAME-DUP declaration 'M' is declared twice in " + twice
                    + " (first at line 1)"), listed(found));
            assertTrue(file.declarations().get(0) instanceof DtgDeclaration);
            InvalidDeclaration second = (InvalidDeclaration) file.declarations().get(1);
            assertEquals("M", second.name().text());
            assertEquals(1, second.vocabularySize());
            assertEquals("b", second.vocabularyName(0));
        }
        Path reserved = write("f.ctm", "dtg true { events a; state q; init q; }\ndtg true { events a; state q; init q; }");
        try (ModelFile file = read(reserved, budget)) {
            assertEquals(List.of("1:5 E-CTM-RESERVED 'true' is a reserved word and cannot be a name",
                    "2:5 E-CTM-RESERVED 'true' is a reserved word and cannot be a name"), listed(found));
            assertTrue(file.declarations().get(0) instanceof DtgDeclaration, "a name declared once stays valid");
            InvalidDeclaration second = (InvalidDeclaration) file.declarations().get(1);
            assertEquals("true", second.name().text());
            assertEquals(1, second.vocabularySize());
            assertEquals("a", second.vocabularyName(0));
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aPropositionThatIsAnEventIsReportedAtEachOccurrenceAndStatesHaveTheirOwnNames() throws IOException {
        Budget budget = Budget.unlimited();
        try (ModelFile file = read(write("m.ctm", "dtg M { events a; props a, a; state q; init q; }"), budget)) {
            assertEquals(List.of("1:25 E-CTM-EVENT-PROP", "1:28 E-CTM-EVENT-PROP"),
                    listed(found).stream().map(d -> d.substring(0, d.indexOf(' ', d.indexOf(' ') + 1))).toList());
            assertTrue(file.declarations().get(0) instanceof InvalidDeclaration);
        }
        assertEquals(List.of(), diagnostics("dtg M { events q; state q; init q; }"));
        assertEquals(0, budget.accountedMemory());
    }
}
