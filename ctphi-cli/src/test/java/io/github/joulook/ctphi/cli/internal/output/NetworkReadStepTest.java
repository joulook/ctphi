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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.cli.internal.report.Report;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.syntax.api.Availability;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the read step of {@code check} on component files: when the network step runs, what is
 * checked of a property file against a network, and that a failure leaves nothing accounted.
 */
class NetworkReadStepTest {

    /** A level at which networks are read and no check on one is implemented. */
    private static final int LEVEL = 5;
    private static final String GO = "#sync go loc: 0 trans: TRUE => go ; ; goto 0";
    private static final String CLOCK = "#clocks x loc: 0";
    private static final String CLOCK_TWICE = "B.tg 1:9 error E-TG-CLOCK-DUP clock 'x' is declared by components A"
            + " and B; Kronos clocks are private and ctphi does not rename them; rename one";
    private static final String DIGEST = "[0-9a-f]{64}";

    @TempDir
    Path directory;

    @AfterEach
    void removeTheHooks() {
        ReadStep.handOverHook = null;
        ReadStep.readingHook = null;
    }

    private Path file(String name, String text) {
        try {
            return Files.write(directory.resolve(name), text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private List<Path> components(String a, String b) {
        return List.of(file("A.tg", a), file("B.tg", b));
    }

    private static String digest(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    /** Returns the digest, or {@code none}, of each input line of the report. */
    private static List<String> digests(ReadStepRoutes.Published published) {
        return published.report().lines().filter(line -> line.matches("input: .* (none|" + DIGEST + ")"))
                .map(line -> line.substring(line.lastIndexOf(' ') + 1)).toList();
    }

    private static ReadStepRoutes.Published rejected(Budget budget, List<Path> models, Path property,
            List<String> selection, boolean warningsAsErrors) {
        return ReadStepRoutes.routeR(budget, LEVEL, models, property, selection, warningsAsErrors, () -> { });
    }

    /** Checks the published diagnostics, in the published order, and the exit code. */
    private void checkRejected(int exit, List<Path> models, String property, List<String> selection,
            String... expected) {
        Budget budget = Budget.unlimited();
        ReadStepRoutes.Published published = rejected(budget, models, file("P.ctp", property), selection, false);
        assertEquals(List.of(expected), published.diagnostics());
        assertEquals(OptionalInt.of(exit), published.exit());
        assertEquals(0, budget.accountedMemory());
    }

    private void checkAccepted(List<Path> models, String property, List<String> selection, String... expected) {
        assertEquals(List.of(expected), ReadStepRoutes.routeA(Budget.unlimited(), LEVEL, models,
                file("P.ctp", property), selection, false).diagnostics());
    }

    @Test
    void aNetworkWithoutAnErrorIsAccepted() {
        checkAccepted(components(GO, GO), "", List.of());
        // Names that a check uses are not looked up in a network yet.
        checkAccepted(components(GO, GO), "check C on system { sd(a,b,0,1); }", List.of());
        checkAccepted(components(GO, GO), "check C { sd(a,b,0,1); }", List.of());
        checkAccepted(components(GO, GO), "check C on system { clauseI(a,b; Up && A@7); }", List.of());
        checkAccepted(components(GO, GO), "check C on system time dense { sd(a,b,0,1); }", List.of());
    }

    @Test
    void theNetworkIsCheckedWhateverThePropertyFileHolds() {
        String syntax = "P.ctp 1:10 error E-CTP-SYNTAX ";
        ReadStepRoutes.Published published = rejected(Budget.unlimited(), components(CLOCK, CLOCK),
                file("P.ctp", "check C {"), null, false);
        assertEquals(2, published.diagnostics().size());
        assertEquals(CLOCK_TWICE, published.diagnostics().get(0));
        assertTrue(published.diagnostics().get(1).startsWith(syntax), published.diagnostics().get(1));
        assertEquals(OptionalInt.of(4), published.exit());
        assertEquals(List.of(digest(CLOCK), digest(CLOCK), digest("check C {")), digests(published));

        String longest = "p".repeat(4097);
        published = ReadStepRoutes.argumentRouteR(Budget.unlimited(), LEVEL,
                components(CLOCK, CLOCK).stream().map(Path::toString).toList(), longest, null, false, () -> { });
        assertEquals(List.of(CLOCK_TWICE, longest + " error E-IO-READ cannot read the file: not a valid path"),
                published.diagnostics());
        assertEquals(OptionalInt.of(4), published.exit());
        assertEquals(List.of(digest(CLOCK), digest(CLOCK), "none"), digests(published));
    }

    @Test
    void theNetworkIsNotCheckedIfAComponentWasNotRead() {
        Path a = file("A.tg", GO);
        ReadStepRoutes.Published missing = rejected(Budget.unlimited(), List.of(a, directory.resolve("Missing.tg")),
                file("P.ctp", ""), null, false);
        assertEquals(List.of("Missing.tg error E-IO-READ cannot read the file: no such file"),
                missing.diagnostics());
        assertEquals(OptionalInt.of(4), missing.exit());
        assertEquals(List.of(digest(GO), "none", digest("")), digests(missing), "the property file is read");
        String longest = "m".repeat(4094) + ".tg";
        Budget budget = Budget.unlimited();
        ReadStepRoutes.Published published = ReadStepRoutes.argumentRouteR(budget, LEVEL,
                List.of(a.toString(), longest), file("P.ctp", "").toString(), null, false, () -> { });
        assertEquals(List.of(longest + " error E-IO-READ cannot read the file: not a valid path"),
                published.diagnostics());
        assertEquals(OptionalInt.of(4), published.exit());
        assertEquals(List.of(digest(GO), "none", digest("")), digests(published));
        // The warnings of A are found at its end, after the error that stands behind them.
        ReadStepRoutes.Published syntax = rejected(Budget.unlimited(),
                List.of(file("A.tg", "#sync a b a loc: 0"), file("B.tg", "loc 0")), file("P.ctp", "check C {"),
                null, false);
        assertEquals(List.of("A.tg 1:7 warning W-TG-SYNC-UNUSED", "A.tg 1:9 warning W-TG-SYNC-UNUSED",
                "A.tg 1:11 error E-TG-DUP", "B.tg 1:1 error E-TG-SYNTAX", "P.ctp 1:10 error E-CTP-SYNTAX"),
                syntax.diagnostics().stream()
                        .map(line -> String.join(" ", List.of(line.split(" ")).subList(0, 4))).toList());
        assertEquals(OptionalInt.of(4), syntax.exit());
    }

    @Test
    void aSelectedCheckOnANetworkIsNotImplemented() {
        checkRejected(6, components(GO, GO), "check C on system { sd(a,b,0,1); }", null,
                "P.ctp 1:21 error E-FEATURE-UNAVAILABLE the member 'sd' is not implemented in this build");
        checkRejected(6, components(GO, GO), "check C on system time dense { sd(a,b,0,1); }", null,
                "P.ctp 1:19 error E-FEATURE-UNAVAILABLE the option 'time dense' is not implemented in this build");
    }

    /** What is implemented for graphs only is refused with the kind of the model, the rest without it. */
    @Test
    void theRefusalNamesTheNetworkIfItIsTheReason() {
        for (List<String> constraint : List.of(
                List.of("sd(a,b,0,1)", "the member 'sd' on a network"),
                List.of("clauseI(a,b; #a <= #b)", "the clause 'clauseI' on a network"),
                List.of("oblig(a -> b, [0, 5])", "the member 'oblig'"))) {
            ReadStepRoutes.Published published = ReadStepRoutes.routeR(Budget.unlimited(), Availability.REPLAY_LEVEL,
                    components(GO, GO), file("P.ctp", "check C on system { " + constraint.get(0) + "; }"), null, false,
                    () -> { });
            assertEquals(List.of("P.ctp 1:21 error E-FEATURE-UNAVAILABLE " + constraint.get(1)
                    + " is not implemented in this build"), published.diagnostics());
        }
    }

    @Test
    void theRulesOnTheKindOfTheModelApplyToANetworkWithAndWithoutAnError() {
        String causal = "P.ctp 1:21 error E-CTP-CAUSAL check C: ec needs an rdtg; system is a network";
        String names = "P.ctp 1:19 error E-CTP-OPTION check C: 'names' applies only to an rdtg; system is a network";
        for (List<String> selection : Arrays.asList(null, List.<String>of())) {
            checkRejected(4, components(GO, GO), "check C on system { ec(a,b); }", selection, causal);
            checkRejected(4, components(GO, GO), "check C on system names identity { sd(a,b,0,1); }", selection, names);
            checkRejected(4, components(CLOCK, CLOCK), "check C on system { ec(a,b); }", selection, CLOCK_TWICE,
                    causal);
            checkRejected(4, components(CLOCK, CLOCK), "check C on system names identity { sd(a,b,0,1); }",
                    selection, CLOCK_TWICE, names);
        }
        checkRejected(4, components(CLOCK, CLOCK), "check C on system { sd(a,b,0,1); }", List.of(), CLOCK_TWICE);
    }

    @Test
    void aCheckOnAnotherModelNamesTheNetwork() {
        checkRejected(4, components(GO, GO), "check C on M { sd(a,b,0,1); }", null,
                "P.ctp 1:12 error E-CTP-ON check C: no model named 'M' is given; the models are system");
    }

    @Test
    void warningsOfComponentsCanBeErrors() {
        List<Path> models = List.of(file("A.tg", "#locs 2 loc: 0"));
        String message = "W-TG-COUNT '#locs' gives 2, but the file has 1";
        checkAccepted(models, "", null, "A.tg 1:7 warning " + message);
        ReadStepRoutes.Published published =
                rejected(Budget.unlimited(), models, file("P.ctp", ""), null, true);
        assertEquals(List.of("A.tg 1:7 error " + message), published.diagnostics());
        assertEquals(OptionalInt.of(4), published.exit());
    }

    /** Runs the step directly under a network name; returns the codes and messages recorded. */
    private List<String> run(String networkName, List<Path> models, String property) {
        Budget budget = Budget.unlimited();
        Path path = file("P.ctp", property);
        RunContext context = new RunContext(Report.Kind.CHECK, "test", ReadStepRoutes.inputs(models, path), budget);
        List<String> found = new ArrayList<>();
        try {
            ReadStep.run(context, diagnostic -> found.add(diagnostic.code() + " " + diagnostic.message()),
                    models.stream().map(Path::toString).toList(), path.toString(), networkName, List.of(), false,
                    LEVEL).close();
        } finally {
            context.release();
        }
        assertEquals(0, budget.accountedMemory());
        return found;
    }

    @Test
    void theNetworkHasTheNameItIsGiven() {
        List<Path> models = components(GO, GO);
        assertEquals(List.of(), run("net", models, "check C on net { sd(a,b,0,1); }"));
        assertEquals(List.of("E-CTP-ON check C: no model named 'system' is given; the models are net"),
                run("net", models, "check C on system { sd(a,b,0,1); }"));
        AtomicInteger readings = new AtomicInteger();
        ReadStep.readingHook = paths -> readings.incrementAndGet();
        assertThrows(IllegalArgumentException.class, () -> run("3x", models, ""));
        assertThrows(NullPointerException.class, () -> run(null, models, ""));
        assertThrows(IllegalArgumentException.class,
                () -> run("net", List.of(models.get(0), file("M.ctm", "")), ""), "models of both kinds");
        assertThrows(IllegalArgumentException.class,
                () -> run("net", List.of(file("M.ctm", ""), models.get(0)), ""));
        assertEquals(0, readings.get(), "nothing is read");
    }

    @Test
    void aFailureAtEachRequestAndHandOverLeavesNothingAccounted() {
        Path property = file("P.ctp", "check C { sd(a,b,0,1); }");
        List<Path> models = components(GO, GO);
        MemoryFaults recording = MemoryFaults.recording();
        ReadStepRoutes.routeA(recording.budget(), LEVEL, models, property, List.of(), false);
        for (MemoryFaults.Request request : recording.requests()) {
            MemoryFaults faults = MemoryFaults.failingAt(request.number());
            // The route asserts that the total is back to its start after the failure.
            assertThrows(LimitExceeded.class,
                    () -> ReadStepRoutes.routeA(faults.budget(), LEVEL, models, property, List.of(), false));
            assertEquals(request.site(), faults.failed().orElseThrow().site());
        }
        for (List<Path> files : List.of(models, List.of(file("C.tg", CLOCK), file("D.tg", CLOCK)))) {
            List<String> handOvers = new ArrayList<>();
            ReadStep.handOverHook = handOvers::add;
            Budget counted = Budget.unlimited();
            runIgnoringErrors(counted, files, property);
            // Two components, the network, the property file, the selection sets, the result across files.
            assertEquals(List.of("result", "result", "result", "result", "result", "result", "outcome"), handOvers);
            for (int n = 1; n <= handOvers.size(); n++) {
                int failing = n;
                AtomicInteger calls = new AtomicInteger();
                ReadStep.handOverHook = what -> {
                    if (calls.incrementAndGet() == failing) {
                        throw new ArithmeticException("injected");
                    }
                };
                Budget budget = Budget.unlimited();
                assertThrows(ArithmeticException.class, () -> runIgnoringErrors(budget, files, property));
                assertEquals(0, budget.accountedMemory(), "after hand-over " + n);
            }
            ReadStep.handOverHook = null;
        }
    }

    private static void runIgnoringErrors(Budget budget, List<Path> models, Path property) {
        RunContext context =
                new RunContext(Report.Kind.CHECK, "test", ReadStepRoutes.inputs(models, property), budget);
        try {
            ReadStep.run(context, context::diagnostic, models.stream().map(Path::toString).toList(),
                    property.toString(), ReadStep.NETWORK_NAME, List.of(), false, LEVEL).close();
        } finally {
            context.release();
        }
    }

    @Test
    void aLimitInTheNetworkStepLeavesThePropertyFileUnread() {
        List<Path> models = components(GO, GO);
        Path property = file("P.ctp", "");
        MemoryFaults recording = MemoryFaults.recording();
        runIgnoringErrors(recording.budget(), models, property);
        MemoryFaults.Request inStep = recording.requests().stream()
                .filter(request -> request.site().startsWith("NetworkRules")).findFirst().orElseThrow();
        MemoryFaults faults = MemoryFaults.failingAt(inStep.number());
        ReadStepRoutes.Published published = rejected(faults.budget(), models, property, null, false);
        assertEquals(List.of(), published.diagnostics());
        assertTrue(published.line("stop:").contains("LIMIT (memory"), published.report());
        assertEquals(OptionalInt.of(3), published.exit());
        assertEquals(0, faults.budget().accountedMemory());
        assertEquals(List.of(digest(GO), digest(GO), "none"), digests(published));
        assertSame(LimitExceeded.Kind.MEMORY, assertThrows(LimitExceeded.class,
                () -> runIgnoringErrors(MemoryFaults.failingAt(inStep.number()).budget(), models, property)).kind());
    }
}
