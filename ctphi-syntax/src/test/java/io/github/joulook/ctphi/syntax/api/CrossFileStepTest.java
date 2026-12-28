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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the step across all inputs through the reader interface: each model file and then the
 * property file is read, and the step runs only when every file was parsed to its end. Each case
 * lists every diagnostic expected, as {@code file line:column CODE message}, in the order found;
 * syntax messages are shortened to what they found.
 */
class CrossFileStepTest {

    @TempDir
    Path directory;

    private final List<Diagnostic> found = new ArrayList<>();
    private ModelDeclaration lastModel;
    private Boolean lastError;

    /** Writes the named files, then reads them all in the given order: models, then properties. */
    private List<String> run(String... namesAndTexts) throws IOException {
        found.clear();
        Budget budget = Budget.unlimited();
        List<Accounted> held = new ArrayList<>();
        try {
            List<ModelFile> models = new ArrayList<>();
            PropertyFile properties = null;
            boolean parsed = true;
            for (int i = 0; i < namesAndTexts.length; i += 2) {
                String name = namesAndTexts[i];
                Path path = directory.resolve(name);
                Files.write(path, namesAndTexts[i + 1].getBytes(StandardCharsets.UTF_8));
                if (name.endsWith(".ctm")) {
                    ModelFile model = ModelReader.readCtm(path, name, budget, found::add);
                    held.add(model);
                    models.add(model);
                    parsed &= model.parsed();
                    assertNotNull(model.sha256(), "every file is read to its end");
                } else {
                    properties = PropertyReader.readCtp(path, name, budget, found::add);
                    held.add(properties);
                    parsed &= properties.parsed();
                    assertNotNull(properties.sha256());
                }
            }
            if (parsed) {
                CrossFileResult result = CrossFileStep.run(models, properties, budget, found::add);
                held.add(result);
                // Its object 48, its reservation 64, two array headers 32, and 9 bytes per check.
                assertEquals(144 + 9L * properties.checks().size(), result.accountedBytes());
                lastModel = result.checkCount() == 0 ? null : result.model(0);
                lastError = result.checkCount() == 0 ? null : result.hasError(0);
            } else {
                lastModel = null;
                lastError = null;
            }
        } finally {
            for (Accounted result : held) {
                result.close();
            }
        }
        assertEquals(0, budget.accountedMemory(), "the step gives back what it reserved");
        return found.stream().map(d -> d.file() + " " + d.line() + ":" + d.column() + " " + d.code() + " "
                + (d.code().endsWith("SYNTAX") ? "found " + d.message().substring(d.message().lastIndexOf(", found ")
                        + 8) : d.message())).toList();
    }

    private static final String M = "dtg M { events a, b; props p; state q {p}; init q; }";

    @Test
    void aFileThatFailsParsingSkipsTheStepAcrossInputs() throws IOException {
        assertEquals(List.of(
                "m1.ctm 4:3 E-CTM-SYNTAX found 'init'",
                "m2.ctm 4:17 E-CTM-INTERVAL interval [3,2] is empty: 3 is greater than 2",
                "m2.ctm 5:14 E-CTM-UNDECLARED state 'p9' is not declared in dtg B",
                "P.ctp 1:21 E-CTP-MEMBER-EVENTS sd needs two different events; found 'b' twice"),
                run("m1.ctm", "dtg A {\n  events a;\n  state q0\n  init q0;\n}\n",
                        "m2.ctm", "dtg B {\n  events b;\n  state p0;\n  edge p0 -> p0 [3,2];\n"
                                + "  edge p0 -> p9 [1,1];\n  init p0;\n}\n",
                        "P.ctp", "check C on B { sd(b,b,0,1); }\ncheck D on Z { sd(a,b,0,1); }\n"));
    }

    @Test
    void anUnresolvedModelHidesTheNamesOfItsCheck() throws IOException {
        assertEquals(List.of("P.ctp 1:12 E-CTP-ON check C: no model named 'X' is given; the models are M"),
                run("M.ctm", "dtg M { events a, b; state q; init q; }", "P.ctp", "check C on X { sd(a,c,0,1); }"));
        assertNull(lastModel);
        assertTrue(lastError);
    }

    @Test
    void reservedWordsInChecksGetNoOtherDiagnostic() throws IOException {
        String model = "dtg M { events a, b; state q; init q; }";
        assertEquals(List.of("P.ctp 1:7 E-CTP-RESERVED 'true' is a reserved word and cannot be a name"),
                run("M.ctm", model, "P.ctp", "check true on M { sd(a,b,0,1); }"));
        assertEquals(List.of("P.ctp 1:19 E-CTP-RESERVED 'true' is a reserved word and cannot be a name"),
                run("M.ctm", model, "P.ctp", "check C on M { sd(true,b,0,1); }"));
        assertTrue(lastError);
        assertEquals(List.of("P.ctp 1:12 E-CTP-RESERVED 'true' is a reserved word and cannot be a name"),
                run("M.ctm", model, "P.ctp", "check C on true { se(a); }"), "no model diagnostic at 'true'");
        assertNull(lastModel);
        assertTrue(lastError);
        assertEquals(List.of("M.ctm 1:5 E-CTM-RESERVED 'true' is a reserved word and cannot be a name",
                "P.ctp 1:12 E-CTP-RESERVED 'true' is a reserved word and cannot be a name"),
                run("M.ctm", "dtg true { events a; state q; init q; }", "P.ctp", "check C on true { se(a); }"));
        assertNull(lastModel, "a reserved word after 'on' does not resolve, also when a model has that name");
        assertTrue(lastError);
    }

    @Test
    void anUnusedDeclarationIsBuiltAndAccepted() throws IOException {
        assertEquals(List.of(), run("M.ctm", "dtg M1 { events a; state q; init q; }\ndtg M2 { events b; state r; init r; }",
                "P.ctp", "check C on M1 { se(a); }"));
        assertInstanceOf(DtgDeclaration.class, lastModel);
        assertEquals("M1", lastModel.name().text());
        assertEquals(false, lastError);
    }

    @Test
    void aNameDeclaredAgainInALaterFileIsReportedOnceAgainstTheEarliest() throws IOException {
        assertEquals(List.of(
                "f2.ctm 2:5 E-CTM-NAME-DUP declaration 'M' is declared twice in f2.ctm (first at line 1)",
                "f2.ctm 1:5 E-CTM-NAME-DUP declaration 'M' is declared in f1.ctm and in f2.ctm",
                "P.ctp 1:21 E-CTP-UNKNOWN-NAME check C: 'b' is not an event of dtg M"),
                run("f1.ctm", "dtg M { events a; state q; init q; }",
                        "f2.ctm", "dtg M { events b; state p; init p; }\ndtg M { events c; state r; init r; }",
                        "P.ctp", "check C on M { sd(a,b,0,1); }"));
        assertEquals("f1.ctm", lastModel.file(), "on resolves to the earliest declaration");
    }

    @Test
    void aReservedDeclarationNameIsNotReportedAgainAcrossFiles() throws IOException {
        assertEquals(List.of("f1.ctm 1:5 E-CTM-RESERVED 'true' is a reserved word and cannot be a name",
                "f2.ctm 1:5 E-CTM-RESERVED 'true' is a reserved word and cannot be a name"),
                run("f1.ctm", "dtg true { events a; state q; init q; }",
                        "f2.ctm", "dtg true { events b; state p; init p; }", "P.ctp", ""));
    }

    @Test
    void namesOfAChecksAreCheckedAgainstItsDtg() throws IOException {
        assertEquals(List.of("P.ctp 1:21 E-CTP-UNKNOWN-NAME check F: 'c' is not an event of dtg M",
                "P.ctp 1:36 E-CTP-NOT-EVENT check F: 'p' is a proposition of dtg M, not an event"),
                run("M.ctm", M, "P.ctp", "check F on M { sd(a,c,0,1) && sd(a,p,0,1); }"));
        assertEquals(List.of("P.ctp 1:34 E-CTP-UNKNOWN-NAME check G: 'r' is not an event or proposition of dtg M"),
                run("M.ctm", M, "P.ctp", "check G on M { clauseI(a,b; p && r); }"));
        assertEquals(List.of("P.ctp 1:19 E-CTP-DENSE check H: 'time dense' needs a network; M is a dtg"),
                run("M.ctm", M, "P.ctp", "check H on M time dense { sd(a,b,0,1); }"));
        assertEquals(List.of("P.ctp 1:16 E-CTP-CAUSAL check R: reaction needs an rdtg; M is a dtg"),
                run("M.ctm", M, "P.ctp", "check R on M { reaction(a,b,0,1); }"));
        assertEquals(List.of("P.ctp 1:12 E-CTP-ON check X: no model named 'X' is given; the models are M"),
                run("M.ctm", M, "P.ctp", "check X on X { sd(a,b,0,1); }"));
        assertEquals(List.of(), run("M.ctm", M, "P.ctp", "check K on M { clauseI(a,b; p); }"));
        assertEquals(false, lastError);
        assertEquals(List.of("P.ctp 1:14 E-CTP-OPTION check N: 'names' applies only to an rdtg; M is a dtg"),
                run("M.ctm", M, "P.ctp", "check N on M names identity { sd(a,b,0,1); }"));
        assertEquals(List.of(
                "P.ctp 1:34 E-CTP-UNKNOWN-NAME check B: 'z' is not an event of dtg M",
                "P.ctp 1:36 E-CTP-NOT-EVENT check B: 'p' is a proposition of dtg M, not an event",
                "P.ctp 1:56 E-CTP-UNKNOWN-NAME check B: 'y' is not an event of dtg M"),
                run("M.ctm", M, "P.ctp", "check B on M backend lbl budget (z,p) 1 { strongsync(a,y;0); }"));
    }

    @Test
    void aReservedPropositionNameIsTheOnlyDiagnosticAcrossInputs() throws IOException {
        assertEquals(List.of("M.ctm 1:25 E-CTM-RESERVED 'true' is a reserved word and cannot be a name"),
                run("M.ctm", "dtg M { events a; props true; state q; init q; }", "P.ctp", ""));
    }

    @Test
    void theRawNamesRulesHoldWithoutAResolvedModel() throws IOException {
        assertEquals(List.of("P.ctp 1:16 E-CTP-OPTION-CONTEXT check F: reaction_local needs 'names raw'",
                "P.ctp 1:12 E-CTP-ON check F: no model named 'X' is given; the models are M"),
                run("M.ctm", M, "P.ctp", "check F on X { reaction_local(s,r,0,1); }"));
        assertEquals(List.of("M.ctm 1:1 E-FEATURE-UNAVAILABLE 'rdtg' declarations are not implemented in this build",
                "P.ctp 1:14 E-CTP-OPTION-CONTEXT check D: 'names raw' applies only to reaction_local"),
                run("M.ctm", "rdtg R { events s; colored s; registers y; mode global; state q; init q; }",
                        "P.ctp", "check D on R names raw { ec(s,r); }"),
                "a model that is not available hides only the checks against it");
    }

    @Test
    void aRepeatedBudgetIsNotCheckedAgainstTheModel() throws IOException {
        assertEquals(List.of("P.ctp 1:41 E-CTP-OPTION check C: 'budget' for 'z' and 'a' is given twice",
                "P.ctp 1:36 E-CTP-UNKNOWN-NAME check C: 'z' is not an event of dtg M"),
                run("M.ctm", M, "P.ctp", "check C on M backend lbl budget (a,z) 1 budget (z,a) 2 { se(a); }"));
        assertEquals(List.of("P.ctp 1:41 E-CTP-OPTION check D: 'budget' for 'p' and 'a' is given twice",
                "P.ctp 1:36 E-CTP-NOT-EVENT check D: 'p' is a proposition of dtg M, not an event"),
                run("M.ctm", M, "P.ctp", "check D on M backend lbl budget (a,p) 1 budget (p,a) 2 { se(a); }"));
        assertEquals(List.of("P.ctp 1:36 E-CTP-UNKNOWN-NAME check E: 'z' is not an event of dtg M",
                "P.ctp 1:49 E-CTP-UNKNOWN-NAME check E: 'y' is not an event of dtg M"),
                run("M.ctm", M, "P.ctp", "check E on M backend lbl budget (a,z) 1 budget (y,a) 2 { se(a); }"),
                "a budget for another pair is checked");
    }

    @Test
    void theFormsOfTheModelDiagnostic() throws IOException {
        assertEquals(List.of("P.ctp 1:7 E-CTP-ON check C: no model is given"),
                run("E.ctm", "", "P.ctp", "check C { sd(a,b,0,1); }"));
        StringBuilder seven = new StringBuilder();
        for (int i = 1; i <= 7; i++) {
            seven.append("dtg M").append(i).append(" { events a; state q; init q; }\n");
        }
        assertEquals(List.of("P.ctp 1:12 E-CTP-ON check C: no model named 'X' is given; the models are M1, M2, M3, "
                + "M4, M5, and 2 more"), run("M.ctm", seven.toString(), "P.ctp", "check C on X { sd(a,b,0,1); }"));
        List<String> repeated = run("M.ctm", M, "P.ctp", "check D on X names identity names raw { sd(a,b,0,1); }");
        assertEquals(List.of("P.ctp 1:29 E-CTP-OPTION check D: option 'names' is given twice",
                "P.ctp 1:12 E-CTP-ON check D: no model named 'X' is given; the models are M"), repeated,
                "the repeat is found while the file is read, before the step across inputs");
        assertEquals(List.of("P.ctp 1:7 E-CTP-ON check C: name the model with 'on'"),
                run("M.ctm", "dtg M1 { events a, b; state q; init q; }\ndtg M2 { events a, b; state q; init q; }",
                        "P.ctp", "check C { sd(a,b,0,1); }"));
        assertEquals(List.of(), run("M.ctm", "dtg M1 { events a, b; state q; init q; }",
                "P.ctp", "check C { sd(a,b,0,1); }"), "the only model given needs no 'on'");
        assertEquals("M1", lastModel.name().text());
    }

    @Test
    void anInvalidDeclarationIsCheckedThroughItsVocabulary() throws IOException {
        assertEquals(List.of("M.ctm 1:50 E-CTM-UNDECLARED state 'z' is not declared in dtg M",
                "P.ctp 1:21 E-CTP-UNKNOWN-NAME check C: 'c' is not an event of dtg M",
                "P.ctp 1:34 E-CTP-NOT-EVENT check C: 'p' is a proposition of dtg M, not an event"),
                run("M.ctm", "dtg M { events b, a; props p; state q; edge q -> z [0,1]; init q; }",
                        "P.ctp", "check C on M { sd(a,c,0,1) || sd(p,b,0,1); }"));
    }

    @Test
    void theArgumentsAreCheckedNullsFirst() throws IOException {
        Budget budget = Budget.unlimited();
        assertEquals("models", assertThrows(NullPointerException.class,
                () -> CrossFileStep.run(null, null, null, null)).getMessage());
        assertEquals("properties", assertThrows(NullPointerException.class,
                () -> CrossFileStep.run(List.of(), null, null, null)).getMessage());
        Path path = directory.resolve("bad.ctp");
        Files.writeString(path, "check C {");
        try (PropertyFile unparsed = PropertyReader.readCtp(path, budget, found::add)) {
            assertEquals("budget", assertThrows(NullPointerException.class,
                    () -> CrossFileStep.run(List.of(), unparsed, null, null)).getMessage());
            assertEquals("sink", assertThrows(NullPointerException.class,
                    () -> CrossFileStep.run(List.of(), unparsed, budget, null)).getMessage());
            assertThrows(IllegalArgumentException.class,
                    () -> CrossFileStep.run(List.of(), unparsed, budget, found::add));
        }
    }

    @Test
    void aRepeatedEqualBudgetPairHasItsNamesCheckedOnce() throws IOException {
        assertEquals(List.of("P.ctp 1:26 E-CTP-OPTION check C: 'budget' needs two different events",
                "P.ctp 1:34 E-CTP-UNKNOWN-NAME check C: 'z' is not an event of dtg M",
                "P.ctp 1:36 E-CTP-UNKNOWN-NAME check C: 'z' is not an event of dtg M",
                "P.ctp 1:41 E-CTP-OPTION check C: 'budget' for 'z' and 'z' is given twice"),
                run("M.ctm", "dtg M { events a; state q; init q; }",
                        "P.ctp", "check C on M backend lbl budget (z,z) 1 budget (z,z) 2 { se(a); }")
                        .stream().sorted().toList());
    }

    @Test
    void withOnOmittedEveryDeclaredNameCountsAndAReservedCheckNameGetsNoOnError() throws IOException {
        String model = "dtg M { events a; state q; init q; }";
        String reserved = "dtg true { events a; state q; init q; }";
        assertEquals(List.of("T.ctm 1:5 E-CTM-RESERVED 'true' is a reserved word and cannot be a name",
                "P.ctp 1:7 E-CTP-ON check C: name the model with 'on'"),
                run("M.ctm", model, "T.ctm", reserved, "P.ctp", "check C { se(a); }"));
        assertEquals(List.of("T.ctm 1:5 E-CTM-RESERVED 'true' is a reserved word and cannot be a name",
                "P.ctp 1:7 E-CTP-RESERVED 'true' is a reserved word and cannot be a name"),
                run("M.ctm", model, "T.ctm", reserved, "P.ctp", "check true { se(a); }"));
    }

    private static final String NETWORK = "network N { events a; clocks ; automaton A { location l; init l; } }";

    @Test
    void theNameOfANetworkCountsAmongThoseOfAllDeclarations() throws IOException {
        String dtg = "dtg N { events a; state q; init q; }";
        assertEquals(List.of("g.ctm 1:5 E-CTM-NAME-DUP declaration 'N' is declared in f.ctm and in g.ctm"),
                run("f.ctm", NETWORK, "g.ctm", dtg, "P.ctp", ""));
        assertEquals(List.of("g.ctm 1:9 E-CTM-NAME-DUP declaration 'N' is declared in f.ctm and in g.ctm"),
                run("f.ctm", dtg, "g.ctm", NETWORK, "P.ctp", ""));
        assertEquals(List.of(), run("M.ctm", NETWORK, "P.ctp", "check C { sd(a,b,0,1); }"));
        assertEquals(ModelDeclaration.Kind.NETWORK, lastModel.kind());
        assertEquals(List.of("P.ctp 1:7 E-CTP-ON check C: name the model with 'on'"),
                run("M.ctm", NETWORK, "D.ctm", "dtg M { events a; state q; init q; }",
                        "P.ctp", "check C { sd(a,b,0,1); }"));
    }

    /** Reads model files and runs the check of their names alone; returns the diagnostics of that check. */
    private List<String> declarations(Budget budget, String... texts) throws IOException {
        List<ModelFile> models = new ArrayList<>();
        try {
            Budget reading = Budget.unlimited();
            for (int i = 0; i < texts.length; i++) {
                Path path = directory.resolve("f" + (i + 1) + ".ctm");
                Files.writeString(path, texts[i]);
                models.add(ModelReader.readCtm(path, "f" + (i + 1) + ".ctm", reading, diagnostic -> { }));
            }
            found.clear();
            CrossFileStep.declarations(models, budget, found::add);
        } finally {
            models.forEach(ModelFile::close);
            assertEquals(0, budget.accountedMemory(), "the check gives back what it reserved");
        }
        return found.stream().map(d -> d.file() + " " + d.line() + ":" + d.column() + " " + d.code() + " "
                + d.message()).toList();
    }

    @Test
    void theNamesOfDeclarationsAreCheckedWithoutAPropertyFile() throws IOException {
        String m = "dtg M { events a; state q; init q; }";
        String reserved = "\ndtg true { events a; state q; init q; }";
        assertEquals(List.of(
                "f2.ctm 1:9 E-CTM-NAME-DUP declaration 'N' is declared in f1.ctm and in f2.ctm",
                "f3.ctm 2:5 E-CTM-NAME-DUP declaration 'M' is declared in f1.ctm and in f3.ctm",
                "f3.ctm 3:9 E-CTM-NAME-DUP declaration 'N' is declared in f1.ctm and in f3.ctm"),
                declarations(Budget.unlimited(), NETWORK + "\n" + m + reserved, NETWORK + reserved,
                        "\n" + m + "\n" + NETWORK));
        assertEquals(List.of(), declarations(Budget.unlimited(), NETWORK, m));
        assertEquals(List.of(), declarations(Budget.unlimited(), m + "\n" + m), "one file is the reader's matter");
        assertEquals(List.of(), declarations(Budget.unlimited()));

        MemoryFaults recording = MemoryFaults.recording();
        declarations(recording.budget(), NETWORK, m);
        // The list of two files; the allowance for the map; per name a map entry with a slot.
        assertEquals(List.of(32L, 416L, 104L, 104L), recording.requests().stream()
                .filter(request -> request.bytes() > 0 && !request.site().startsWith("GrowingList."))
                .map(MemoryFaults.Request::bytes).toList());
        for (int k = 1; k <= recording.requests().size(); k++) {
            MemoryFaults faults = MemoryFaults.failingAt(k);
            assertThrows(LimitExceeded.class, () -> declarations(faults.budget(), NETWORK, m));
        }
    }

    @Test
    void theCheckOfDeclarationNamesCountsEveryDeclaration() throws IOException {
        long[] polls = {0};
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
            polls[0]++;
            return 0;
        });
        assertEquals(List.of(), declarations(budget, "dtg M { events a; state q; init q; }\n".repeat(5 * 1024)));
        assertTrue(polls[0] >= 5, "polls: " + polls[0]);
    }

    @Test
    void theCheckOfDeclarationNamesNeedsFilesReadToTheirEnd() throws IOException {
        Budget budget = Budget.unlimited();
        assertEquals("models", assertThrows(NullPointerException.class,
                () -> CrossFileStep.declarations(null, null, null)).getMessage());
        assertEquals("budget", assertThrows(NullPointerException.class,
                () -> CrossFileStep.declarations(List.of(), null, null)).getMessage());
        assertEquals("sink", assertThrows(NullPointerException.class,
                () -> CrossFileStep.declarations(List.of(), budget, null)).getMessage());
        List<ModelFile> withNull = new ArrayList<>();
        withNull.add(null);
        assertEquals("models[0]", assertThrows(NullPointerException.class,
                () -> CrossFileStep.declarations(withNull, budget, found::add)).getMessage());
        assertThrows(IllegalArgumentException.class, () -> declarations(budget, "dtg M {"));
        Path path = directory.resolve("closed.ctm");
        Files.writeString(path, NETWORK);
        ModelFile closed = ModelReader.readCtm(path, budget, found::add);
        closed.close();
        assertThrows(IllegalStateException.class,
                () -> CrossFileStep.declarations(List.of(closed), budget, found::add));
    }

    @Test
    void aNetworkWithAnErrorIsCheckedAgainstLikeAValidOne() throws IOException {
        String faulty = "network N { events a, b, a; clocks x, x; channels c, c, c;"
                + " automaton A { location l; init l; } }";
        for (String model : new String[] {NETWORK, faulty}) {
            int own = model.equals(faulty) ? 4 : 0;
            assertEquals(List.of(), after(own, model, "check C on N { sd(p,q,0,1); }"));
            assertEquals(List.of(), after(own, model, "check C on N time dense { sd(p,q,0,1); }"));
            assertEquals(List.of("P.ctp 1:16 E-CTP-CAUSAL check C: ec needs an rdtg; N is a network"),
                    after(own, model, "check C on N { ec(a,b); }"));
            assertEquals(List.of("P.ctp 1:14 E-CTP-OPTION check C: 'names' applies only to an rdtg; N is a network"),
                    after(own, model, "check C on N names identity { sd(a,b,0,1); }"));
        }
    }

    /** Returns the diagnostics of a run after the {@code own} ones of the model file. */
    private List<String> after(int own, String model, String property) throws IOException {
        List<String> all = run("M.ctm", model, "P.ctp", property);
        assertEquals(own, all.stream().filter(line -> line.startsWith("M.ctm")).count());
        return all.subList(own, all.size());
    }

    @Test
    void causalAndRdtgOnlyOptionsOnADtgAreRefused() throws IOException {
        assertEquals(List.of("P.ctp 1:16 E-CTP-CAUSAL check F: reaction_local needs an rdtg; M is a dtg",
                "P.ctp 1:16 E-CTP-OPTION-CONTEXT check F: reaction_local needs 'names raw'"),
                run("M.ctm", "dtg M { events s, r; state q; init q; }",
                        "P.ctp", "check F on M { reaction_local(s,r,0,1); }").stream().sorted().toList());
        assertEquals(List.of("P.ctp 1:14 E-CTP-OPTION check C: 'names' applies only to an rdtg; M is a dtg"),
                run("M.ctm", "dtg M { events a; state q; init q; }",
                        "P.ctp", "check C on M names identity { se(a); }"));
    }
}
