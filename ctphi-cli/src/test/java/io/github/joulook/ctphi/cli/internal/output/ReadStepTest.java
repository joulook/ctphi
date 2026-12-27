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

package io.github.joulook.ctphi.cli.internal.output;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.cli.internal.report.Report;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.cli.internal.report.InputKind;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the read step of {@code check} with a selection, the promotion of warnings, the
 * availability of features by the level of a build, the rejection report and its exit code, and
 * the accounting of the run, through the two routes of {@link ReadStepRoutes}.
 */
class ReadStepTest {

    /** A build that reads and checks files but evaluates no check. */
    private static final int LEVEL_READER = 4;
    /** A build that evaluates checks on a dtg with sd members and raw clauses. */
    private static final int LEVEL_DTG_CHECKS = 12;
    /** A build that also evaluates the Boolean combinations of members. */
    private static final int LEVEL_COMBINATIONS = 16;
    /** A build that also evaluates every member on a dtg. */
    private static final int LEVEL_MEMBERS = 18;
    private static final String M = "dtg M { events a, b; props p; state q {p}; init q; }";
    private static final String SD_EMPTY = "sd: the lower bound 3 is greater than the upper bound 2, so it holds only on "
            + "runs without 'a' and 'b'";
    private static final String P3_REJECTION = "check F on M { sd(a,c,0,1) && sd(a,p,0,1); }";

    @TempDir
    Path directory;

    private Path file(String name, String text) throws IOException {
        Path path = directory.resolve(name);
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
        return path;
    }

    private static final Runnable NOTHING = () -> { };

    private static ReadStepRoutes.Published rejected(Budget budget, int level, Path model, Path property,
            List<String> selection, boolean warningsAsErrors) {
        long start = budget.accountedMemory();
        ReadStepRoutes.Published published = ReadStepRoutes.routeR(budget, level, List.of(model), property, selection,
                warningsAsErrors, NOTHING);
        assertEquals(start, budget.accountedMemory(), "the release gives back everything");
        return published;
    }

    /** The bytes the context keeps for a published diagnostic. */
    private static long bytes(Path file, String code, String message) {
        return RunContext.diagnosticBytes(new Diagnostic(Diagnostic.Severity.ERROR, code,
                file == null ? null : file.toString(), file == null ? 0 : 1, file == null ? 0 : 1, message));
    }

    @Test
    void aPromotedWarningRejectsTheInputsAndAPlainOneDoesNot() throws IOException {
        Path model = file("M.ctm", M);
        Path property = file("P.ctp", "check G on M { sd(a,b,3,2); }");
        ReadStepRoutes.Published promoted = rejected(Budget.unlimited(), LEVEL_DTG_CHECKS, model, property, null, true);
        assertEquals(List.of("P.ctp 1:23 error W-CTP-EMPTY-INTERVAL " + SD_EMPTY), promoted.diagnostics());
        assertEquals(OptionalInt.of(4), promoted.exit());
        assertTrue(promoted.rejected());
        assertEquals("stop:       none", promoted.line("stop:"));
        ReadStepRoutes.Accepted plain = ReadStepRoutes.routeA(Budget.unlimited(), LEVEL_DTG_CHECKS, List.of(model),
                property, null,
                false);
        assertEquals(List.of("P.ctp 1:23 warning W-CTP-EMPTY-INTERVAL " + SD_EMPTY), plain.diagnostics());
        assertEquals(List.of("G"), plain.selected());
    }

    @Test
    void errorsFoundAcrossInputsRejectAndLeaveOnlyTheReportsBytes() throws IOException {
        Path model = file("M.ctm", M);
        Path property = file("P.ctp", P3_REJECTION);
        Budget budget = Budget.unlimited();
        ReadStepRoutes.Published published = rejected(budget, LEVEL_DTG_CHECKS, model, property, null, false);
        String unknown = "check F: 'c' is not an event of dtg M";
        String notEvent = "check F: 'p' is a proposition of dtg M, not an event";
        assertEquals(List.of("P.ctp 1:21 error E-CTP-UNKNOWN-NAME " + unknown,
                "P.ctp 1:36 error E-CTP-NOT-EVENT " + notEvent), published.diagnostics());
        assertEquals(OptionalInt.of(4), published.exit());
        assertTrue(published.report().lines().filter(line -> line.startsWith("input:"))
                .noneMatch(line -> line.endsWith(" none")), "both digests are recorded");
        long context = 2 * 256 + bytes(property, "E-CTP-UNKNOWN-NAME", unknown)
                + bytes(property, "E-CTP-NOT-EVENT", notEvent);
        // The outcome holds the selected list ["F"]: 16, a slot of 8 and the name's 48.
        assertEquals(context + 72, published.totalAfterReading(), "the readers' bytes are given back");
        assertEquals(context, published.totalAfterRejection(), "the sort reserves nothing");
    }

    @Test
    void aFileThatFailsLateSkipsTheStepsAcrossInputs() throws IOException {
        Path model = file("M.ctm", "dtg A { events a; state q; init q; }\ndtg B { events b");
        Path property = file("P.ctp", "check G on M { sd(a,b,0,1); }");
        Budget budget = Budget.unlimited();
        ReadStepRoutes.Published published = rejected(budget, LEVEL_DTG_CHECKS, model, property, null, false);
        String message = "expected ',' or ';', found end of file";
        assertEquals(List.of("M.ctm 2:17 error E-CTM-SYNTAX " + message), published.diagnostics());
        assertEquals(OptionalInt.of(4), published.exit());
        assertEquals(2 * 256 + bytes(model, "E-CTM-SYNTAX", message) + 72, published.totalAfterReading(),
                "the closed graph of A and every other reader byte are given back; the outcome holds [G]");
    }

    @Test
    void aDiagnosticThatCannotBeKeptStopsTheRunWithTheOnesKept() throws IOException {
        Path model = file("M.ctm", M);
        Path property = file("P.ctp", P3_REJECTION);
        Budget probe = Budget.unlimited();
        List<Long> before = new ArrayList<>();
        List<Long> sizes = new ArrayList<>();
        RunContext context = new RunContext(Report.Kind.CHECK, "test", List.of(
                new InputFile(model.toString(), InputKind.CTM, null),
                new InputFile(property.toString(), InputKind.CTP, null)), probe);
        try {
            ReadStep.run(context, diagnostic -> {
                before.add(probe.accountedMemory());
                sizes.add(RunContext.diagnosticBytes(diagnostic));
                context.diagnostic(diagnostic);
            }, List.of(model.toString()), property.toString(), ReadStep.NETWORK_NAME, null, false,
                    LEVEL_DTG_CHECKS);
        } finally {
            context.release();
        }
        long limit = before.get(1) + sizes.get(1) - 1;
        Budget budget = new Budget(Budget.NO_LIMIT, limit, Budget.NO_LIMIT, System::nanoTime);
        ReadStepRoutes.Published published = rejected(budget, LEVEL_DTG_CHECKS, model, property, null, false);
        assertEquals(List.of("P.ctp 1:21 error E-CTP-UNKNOWN-NAME check F: 'c' is not an event of dtg M"),
                published.diagnostics());
        assertEquals("stop:       LIMIT (memory)", published.line("stop:").replace("limit=", ""),
                published.report());
        assertEquals(OptionalInt.of(4), published.exit(), "an error diagnostic gives 4 also after a limit");
        assertFalse(published.rejected());
        assertEquals(2 * 256 + bytes(property, "E-CTP-UNKNOWN-NAME", "check F: 'c' is not an event of dtg M"),
                published.totalAfterReading(), "only the context's bytes stay when the read step ends");
    }

    @Test
    void aStopWhileTheSortIsChargedPublishesTheSortedListAndNoExitCode() throws IOException {
        Path model = file("M.ctm", M);
        Path property = file("P.ctp", "check F on M { sd(a,c,0,1) && sd(a,p,0,1) && sd(a,b,3,2); }");
        Budget budget = Budget.unlimited();
        ReadStepRoutes.Published published = ReadStepRoutes.routeR(budget, LEVEL_DTG_CHECKS, List.of(model),
                property, null, false,
                budget::interrupt);
        assertEquals(List.of("P.ctp 1:21 error E-CTP-UNKNOWN-NAME check F: 'c' is not an event of dtg M",
                "P.ctp 1:36 error E-CTP-NOT-EVENT check F: 'p' is a proposition of dtg M, not an event",
                "P.ctp 1:53 warning W-CTP-EMPTY-INTERVAL " + SD_EMPTY), published.diagnostics(),
                "the warning, recorded first by the file's own checks, is sorted after the later errors");
        assertEquals(OptionalInt.empty(), published.exit());
        assertTrue(published.line("stop:").contains("INTERRUPTED"), published.report());
        assertTrue(published.line("status:").contains("interrupted=yes exit=none"));
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void noMemoryAtAllStopsTheRunBeforeAnyError() throws IOException {
        Path model = file("M.ctm", M);
        Path property = file("P.ctp", "check K on M { sd(a,b,0,1); }");
        Budget budget = new Budget(Budget.NO_LIMIT, 0, Budget.NO_LIMIT, System::nanoTime);
        ReadStepRoutes.Published published = rejected(budget, LEVEL_DTG_CHECKS, model, property, null, false);
        assertEquals(List.of(), published.diagnostics());
        assertEquals(OptionalInt.of(3), published.exit());
        assertEquals("stop:       LIMIT (memory)", published.line("stop:").replace("limit=", ""),
                published.report());
        assertFalse(published.rejected());
        assertEquals(0, published.totalAfterReading(), "nothing is accounted when the read step ends");
    }

    @Test
    void aWarningSuppressesNothingAndAvailabilityIsJudgedOnSelectedChecks() throws IOException {
        Path model = file("M.ctm", M);
        Path property = file("P.ctp", "check V on M { reaction_idx(a,b,3,2); }\ncheck K on M { sd(a,b,0,1); }\n");
        String reaction = "reaction_idx: the lower bound 3 is greater than the upper bound 2, so 'a' must never occur";
        ReadStepRoutes.Published all = rejected(Budget.unlimited(), LEVEL_READER, model, property, null, false);
        assertEquals(List.of(
                "P.ctp 1:16 error E-FEATURE-UNAVAILABLE the member 'reaction_idx' is not implemented in this build",
                "P.ctp 1:33 warning W-CTP-EMPTY-INTERVAL " + reaction,
                "P.ctp 2:16 error E-FEATURE-UNAVAILABLE the member 'sd' is not implemented in this build"),
                all.diagnostics());
        assertEquals(OptionalInt.of(6), all.exit());
        ReadStepRoutes.Published onlyK = rejected(Budget.unlimited(), LEVEL_READER, model, property, List.of("K"),
                false);
        assertEquals(List.of("P.ctp 1:33 warning W-CTP-EMPTY-INTERVAL " + reaction,
                "P.ctp 2:16 error E-FEATURE-UNAVAILABLE the member 'sd' is not implemented in this build"),
                onlyK.diagnostics());
        assertEquals(OptionalInt.of(6), onlyK.exit());
        ReadStepRoutes.Accepted later = ReadStepRoutes.routeA(Budget.unlimited(), LEVEL_DTG_CHECKS, List.of(model),
                property,
                List.of("K"), false);
        assertEquals(List.of("P.ctp 1:33 warning W-CTP-EMPTY-INTERVAL " + reaction), later.diagnostics());
        assertEquals(List.of("K"), later.selected());
        ReadStepRoutes.Published promoted = rejected(Budget.unlimited(), LEVEL_DTG_CHECKS, model, property,
                List.of("K"), true);
        assertEquals(List.of("P.ctp 1:33 error W-CTP-EMPTY-INTERVAL " + reaction), promoted.diagnostics());
        assertEquals(OptionalInt.of(4), promoted.exit());
        ReadStepRoutes.Published promotedAll = rejected(Budget.unlimited(), LEVEL_READER, model, property, null, true);
        assertEquals(List.of(
                "P.ctp 1:16 error E-FEATURE-UNAVAILABLE the member 'reaction_idx' is not implemented in this build",
                "P.ctp 1:33 error W-CTP-EMPTY-INTERVAL " + reaction,
                "P.ctp 2:16 error E-FEATURE-UNAVAILABLE the member 'sd' is not implemented in this build"),
                promotedAll.diagnostics(), "the promoted warning suppresses nothing");
    }

    @Test
    void anUnselectedCheckIsNotRefused() throws IOException {
        Path model = file("M.ctm", "dtg M { events a, b; state q; init q; }");
        Path property = file("P.ctp", "check K on M { sd(a,b,0,1); }\ncheck U on M { oblig(a->b,[0,1]); }\n");
        ReadStepRoutes.Published early = rejected(Budget.unlimited(), LEVEL_READER, model, property, List.of("K"),
                false);
        assertEquals(List.of("P.ctp 1:16 error E-FEATURE-UNAVAILABLE the member 'sd' is not implemented in this build"),
                early.diagnostics());
        assertEquals(OptionalInt.of(6), early.exit());
        ReadStepRoutes.Accepted k = ReadStepRoutes.routeA(Budget.unlimited(), LEVEL_DTG_CHECKS, List.of(model),
                property,
                List.of("K"), false);
        assertEquals(List.of(), k.diagnostics());
        assertEquals(List.of("K"), k.selected());
        ReadStepRoutes.Published u = rejected(Budget.unlimited(), LEVEL_DTG_CHECKS, model, property, List.of("U"),
                false);
        assertEquals(List.of(
                "P.ctp 2:16 error E-FEATURE-UNAVAILABLE the member 'oblig' is not implemented in this build"),
                u.diagnostics());
        assertEquals(OptionalInt.of(6), u.exit());
        for (List<String> selection : List.of(List.of("K"), List.of("U"))) {
            ReadStepRoutes.Accepted later = ReadStepRoutes.routeA(Budget.unlimited(), LEVEL_MEMBERS, List.of(model),
                    property, selection, false);
            assertEquals(List.of(), later.diagnostics(), selection.toString());
            assertEquals(selection, later.selected());
        }
    }

    @Test
    void insyncIsUnavailableOnlyWhenSelectedBeforeItsLevel() throws IOException {
        Path model = file("M.ctm", "dtg M { events a, b, c; state q; init q; }");
        for (String member : List.of("insync_idx(a,b; c; 3)", "insync_idx(a,b; a; 3)", "insync_idx(a,a; b; 3)",
                "insync_idx(a,b; c; 3) && card(a <= c)", "insync_idx(a; c; 3)", "insync_idx(a,b; c; inf)")) {
            Path property = file("P.ctp", "check C on M { " + member + "; }");
            ReadStepRoutes.Published selected = rejected(Budget.unlimited(), LEVEL_DTG_CHECKS, model, property, null,
                    false);
            assertEquals(List.of("P.ctp 1:16 error E-FEATURE-UNAVAILABLE the member 'insync_idx' is not "
                    + "implemented in this build"), selected.diagnostics(), member);
            assertEquals(OptionalInt.of(6), selected.exit());
            ReadStepRoutes.Published reader = rejected(Budget.unlimited(), LEVEL_READER, model, property, null,
                    false);
            assertEquals(selected.diagnostics(), reader.diagnostics(), member);
            assertEquals(OptionalInt.of(6), reader.exit());
            ReadStepRoutes.Accepted unselected = ReadStepRoutes.routeA(Budget.unlimited(), LEVEL_READER, List.of(model),
                    property, List.of(), false);
            assertEquals(List.of(), unselected.diagnostics(), member);
            assertEquals(List.of(), unselected.selected());
        }
    }

    @Test
    void aCombinationOfAvailableMembersWaitsForItsOwnLevel() throws IOException {
        Path model = file("M.ctm", M);
        Path property = file("P.ctp", "check C on M { sd(a,b,0,1) || !sd(b,a,0,1); }");
        ReadStepRoutes.Published early = rejected(Budget.unlimited(), LEVEL_DTG_CHECKS, model, property, null, false);
        assertEquals(List.of("P.ctp 1:16 error E-FEATURE-UNAVAILABLE the operator '||' is not implemented in this"
                + " build"), early.diagnostics(), "a binary operator stands at its left operand, before the '!'");
        assertEquals(OptionalInt.of(6), early.exit());
        Path grouped = file("G.ctp", "check C on M { (sd(a,b,0,1)) || sd(b,a,0,1); }");
        assertEquals(List.of("G.ctp 1:17 error E-FEATURE-UNAVAILABLE the operator '||' is not implemented in this"
                + " build"), rejected(Budget.unlimited(), LEVEL_DTG_CHECKS, model, grouped, null, false).diagnostics(),
                "a parenthesised left operand places the operator at the node inside the parentheses");
        assertEquals(List.of(), ReadStepRoutes.routeA(Budget.unlimited(), LEVEL_COMBINATIONS, List.of(model), property,
                null, false).diagnostics());
        ReadStepRoutes.Published tie = rejected(Budget.unlimited(), LEVEL_READER, model, property, null, false);
        assertEquals(List.of("P.ctp 1:16 error E-FEATURE-UNAVAILABLE the member 'sd' is not implemented in this"
                + " build"), tie.diagnostics(), "at one position the feature found first stays");
    }

    @Test
    void anUnavailableDeclarationRejectsWithExitSix() throws IOException {
        String body = " N { events a; clocks ; automaton A { location l; init l; } }\n"
                + "dtg N { events a; state q; init q; }\n";
        Path model = file("M.ctm", "rdtg" + body);
        Path property = file("P.ctp", "");
        ReadStepRoutes.Published published = rejected(Budget.unlimited(), LEVEL_READER, model, property, null, false);
        String twice = "M.ctm 2:5 error E-CTM-NAME-DUP declaration 'N' is declared twice in " + model
                + " (first at line 1)";
        assertEquals(List.of(
                "M.ctm 1:1 error E-FEATURE-UNAVAILABLE 'rdtg' declarations are not implemented in this build", twice),
                published.diagnostics());
        assertEquals(OptionalInt.of(6), published.exit());
        file("M.ctm", "network" + body);
        ReadStepRoutes.Published network = rejected(Budget.unlimited(), LEVEL_READER, model, property, null, false);
        assertEquals(List.of(twice), network.diagnostics(), "a network is read");
        assertEquals(OptionalInt.of(4), network.exit());
    }

    @Test
    void aSyntaxErrorAfterALargeModelLeavesOnlyTheReportsBytes() throws IOException {
        StringBuilder large = new StringBuilder("dtg M {\n  events a, b;\n");
        for (int i = 0; i < 10_000; i++) {
            large.append("  state s").append(i).append(";\n");
        }
        for (int i = 0; i < 10_000; i++) {
            large.append("  edge s").append(i).append(" -> s").append((i + 1) % 10_000).append(" [1,1];\n");
        }
        large.append("  init s0;\n}\n");
        Path model = file("M.ctm", large.toString());
        Path property = file("P.ctp", "check C on M { sd(a,b,0,1) }");
        Budget budget = Budget.unlimited();
        ReadStepRoutes.Published published = rejected(budget, LEVEL_READER, model, property, null, false);
        String message = "expected '&&', ';' or '||', found '}'";
        assertEquals(List.of("P.ctp 1:28 error E-CTP-SYNTAX " + message), published.diagnostics());
        assertEquals(OptionalInt.of(4), published.exit());
        long expected = 512 + 264 + 2 * (12 + message.length() + property.toString().length());
        assertEquals(expected + 16, published.totalAfterReading(),
                "the large graph is given back before the rejection; the outcome holds an empty list");
        assertEquals(expected, published.totalAfterRejection());
    }

    @Test
    void unreadableFilesAndUnknownCheckNamesAreInputErrors() throws IOException {
        Path model = file("M.ctm", M);
        Path property = file("P.ctp", "check G on M { sd(a,b,0,1); }");
        ReadStepRoutes.Published missing = rejected(Budget.unlimited(), LEVEL_DTG_CHECKS,
                directory.resolve("none.ctm"), property,
                null, false);
        assertEquals(List.of("none.ctm 0:0 error E-IO-READ cannot read the file: no such file"),
                missing.diagnostics().stream().map(d -> d.replace("none.ctm error", "none.ctm 0:0 error")).toList());
        assertTrue(missing.report().contains(" ctm none\n"), missing.report());
        assertEquals(OptionalInt.of(4), missing.exit());
        ReadStepRoutes.Published unknown = rejected(Budget.unlimited(), LEVEL_DTG_CHECKS, model, property,
                List.of("G", "Z"),
                false);
        assertEquals(List.of("- error E-CHECK-UNKNOWN no check named 'Z' in the property file"),
                unknown.diagnostics());
        assertEquals(OptionalInt.of(4), unknown.exit());
    }
}
