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

import io.github.joulook.ctphi.core.api.Budget;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the read step of {@code check} on model files with networks: what is checked of a property
 * file against such a network, what is reported as unavailable, and what a limit leaves.
 */
class NetworkDeclarationReadStepTest {

    /** A build that reads networks and evaluates no check. */
    private static final int LEVEL_READER = 4;
    /** A build that evaluates checks on a network, but not in dense time. */
    private static final int LEVEL_NETWORK_CHECKS = 19;
    /** A build that also evaluates them in dense time. */
    private static final int LEVEL_DENSE = 20;
    private static final String N = "network N { events a; clocks ; automaton A { location l; init l; } }";

    @TempDir
    Path directory;

    private Path file(String name, String text) throws IOException {
        return Files.write(directory.resolve(name), text.getBytes(StandardCharsets.UTF_8));
    }

    private void accepted(int level, String property, List<String> selection) throws IOException {
        assertEquals(List.of(), ReadStepRoutes.routeA(Budget.unlimited(), level, List.of(file("M.ctm", N)),
                file("P.ctp", property), selection, false).diagnostics(), property);
    }

    private void rejected(int level, int exit, String model, String property, String... expected) throws IOException {
        Budget budget = Budget.unlimited();
        ReadStepRoutes.Published published = ReadStepRoutes.routeR(budget, level, List.of(file("M.ctm", model)),
                file("P.ctp", property), null, false, () -> { });
        assertEquals(List.of(expected), published.diagnostics());
        assertEquals(OptionalInt.of(exit), published.exit());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aNetworkIsReadWhetherOrNotAChecksUsesIt() throws IOException {
        accepted(LEVEL_READER, "", null);
        accepted(LEVEL_READER, "check C on N { sd(p,q,0,1); }", List.of());
    }

    @Test
    void theNamesOfACheckAreNotLookedUpInANetwork() throws IOException {
        String property = "check C on N { sd(p,q,0,1); }";
        rejected(LEVEL_READER, 6, N, property,
                "P.ctp 1:16 error E-FEATURE-UNAVAILABLE the member 'sd' is not implemented in this build");
        accepted(LEVEL_NETWORK_CHECKS, property, null);
        accepted(LEVEL_DENSE, property, null);
    }

    @Test
    void denseTimeIsWrittenForNetworks() throws IOException {
        String property = "check C on N time dense { sd(p,q,0,1); }";
        String unavailable = "P.ctp 1:14 error E-FEATURE-UNAVAILABLE the option 'time dense' is not implemented in"
                + " this build";
        rejected(LEVEL_READER, 6, N, property, unavailable);
        rejected(LEVEL_NETWORK_CHECKS, 6, N, property, unavailable);
        accepted(LEVEL_DENSE, property, null);
    }

    @Test
    void causalMembersAndTheOptionNamesNeedAnRdtg() throws IOException {
        for (int level : new int[] {LEVEL_READER, LEVEL_NETWORK_CHECKS, LEVEL_DENSE}) {
            rejected(level, 4, N, "check C on N { ec(a,b); }",
                    "P.ctp 1:16 error E-CTP-CAUSAL check C: ec needs an rdtg; N is a network");
            rejected(level, 4, N, "check C on N names identity { sd(a,b,0,1); }",
                    "P.ctp 1:14 error E-CTP-OPTION check C: 'names' applies only to an rdtg; N is a network");
        }
    }

    @Test
    void theDiagnosticsOfANetworkArePublishedByPosition() throws IOException {
        Budget budget = Budget.unlimited();
        ReadStepRoutes.Published published = ReadStepRoutes.routeR(budget, LEVEL_READER, List.of(file("M.ctm",
                "network N { events a, a; clocks true; automaton A { location l; init z; } }")),
                file("P.ctp", "check C on X { sd(a,b,0,1) }"), null, false, () -> { });
        assertEquals(List.of("M.ctm 1:23 error E-CTM-DUP event 'a' is declared twice in network N (first at line 1)",
                "M.ctm 1:33 error E-CTM-RESERVED 'true' is a reserved word and cannot be a name",
                "M.ctm 1:70 error E-CTM-UNDECLARED location 'z' is not declared in automaton A of network N",
                "P.ctp 1:28 error E-CTP-SYNTAX expected '&&', ';' or '||', found '}'"), published.diagnostics());
        assertEquals(OptionalInt.of(4), published.exit());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void anRdtgBesideANetworkIsStillUnavailable() throws IOException {
        rejected(LEVEL_READER, 6, N + "\nrdtg R { events a; }\n", "",
                "M.ctm 2:1 error E-FEATURE-UNAVAILABLE 'rdtg' declarations are not implemented in this build");
    }

    @Test
    void aLimitReachedInsideANetworkStopsTheRun() throws IOException {
        StringBuilder text = new StringBuilder("network N { events a; clocks x; automaton A { location l;");
        for (int i = 0; i < 20_000; i++) {
            text.append(" location l").append(i).append(" inv x <= 1;");
        }
        Path model = file("M.ctm", text.append(" init l; } }").toString());
        Path property = file("P.ctp", "");
        // Nearly all polls and nearly all memory of this run belong to the network.
        AtomicLong readings = new AtomicLong();
        Budget counting = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Long.MAX_VALUE - 1, readings::incrementAndGet);
        ReadStepRoutes.routeA(counting, LEVEL_READER, List.of(model), property, null, false);
        long polls = readings.get();
        assertTrue(polls > 200, "polls: " + polls);

        readings.set(0);
        stopped(new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, polls / 2, readings::incrementAndGet), model, property,
                "LIMIT (time)");
        stopped(new Budget(Budget.NO_LIMIT, 2_000_000, Budget.NO_LIMIT, () -> 0), model, property, "LIMIT (memory)");
    }

    private static void stopped(Budget budget, Path model, Path property, String stop) {
        ReadStepRoutes.Published published = ReadStepRoutes.routeR(budget, LEVEL_READER, List.of(model), property, null,
                false, () -> { });
        assertEquals(List.of(), published.diagnostics());
        assertEquals("stop:       " + stop, published.line("stop:").replace("limit=", ""));
        assertEquals(OptionalInt.of(3), published.exit());
        assertFalse(published.rejected());
        assertEquals(0, published.totalAfterReading());
        assertEquals(0, budget.accountedMemory());
    }
}
