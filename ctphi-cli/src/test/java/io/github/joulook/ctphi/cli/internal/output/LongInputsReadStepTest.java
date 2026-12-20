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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import java.io.IOException;
import java.io.Writer;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the read step on long inputs: a message lists long model names cut, a {@code --check} name
 * is cut without splitting a character, and a model argument longer than 4096 UTF-16 units as given
 * is not read, whatever path it resolves to.
 *
 * <p>The class is also a program, for runs with large names under a chosen heap: its argument is
 * the number of {@code x} in each model name, and it prints the outcome, the accounted peak seen at
 * the budget's polls, the heap and the garbage collectors.
 */
class LongInputsReadStepTest {

    private static final int LEVEL_READER = 4;
    private static final Runnable NOTHING = () -> { };
    /** U+1F600, one code point of two UTF-16 units. */
    private static final String SMILE = "😀";
    private static final String MODEL = "dtg M { events a; state q; init q; }";

    @TempDir
    Path directory;

    private static Path write(Path path, String text) throws IOException {
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
        return path;
    }

    /** Writes five models named {@code A} to {@code E}, each followed by {@code n} times {@code x}. */
    private static Path fiveLongModels(Path directory, int n) throws IOException {
        Path path = directory.resolve("m.ctm");
        try (Writer out = Files.newBufferedWriter(path, StandardCharsets.US_ASCII)) {
            String tail = "x".repeat(Math.min(n, 1 << 20));
            for (char c = 'A'; c <= 'E'; c++) {
                out.write("dtg " + c);
                for (int left = n; left > 0; left -= tail.length()) {
                    out.write(tail, 0, Math.min(left, tail.length()));
                }
                out.write(" { events a; state q; init q; }\n");
            }
        }
        return path;
    }

    /** The message of the unknown model {@code Q} for five models with names longer than 32. */
    private static String fiveModelsMessage() {
        StringBuilder message = new StringBuilder("check C: no model named 'Q' is given; the models are ");
        for (char c = 'A'; c <= 'E'; c++) {
            message.append(c == 'A' ? "" : ", ").append(c).append("x".repeat(31)).append("...");
        }
        return message.toString();
    }

    /** Runs the five long models against an unknown model through route R. */
    private static ReadStepRoutes.Published fiveLongModels(Path directory, int n, Budget budget) throws IOException {
        Path models = fiveLongModels(directory, n);
        Path property = write(directory.resolve("p.ctp"), "check C on Q { se(a); }");
        return ReadStepRoutes.routeR(budget, LEVEL_READER, List.of(models), property, null, false, NOTHING);
    }

    @Test
    void fiveLongModelNamesGiveOneBoundedMessage() throws IOException {
        Budget budget = Budget.of(Budget.NO_LIMIT, 900L << 20, Budget.NO_LIMIT);
        ReadStepRoutes.Published published = fiveLongModels(directory, 1_000_000, budget);
        String message = fiveModelsMessage();
        assertEquals(236, message.length());
        assertEquals(List.of("p.ctp 1:12 error E-CTP-ON " + message), published.diagnostics());
        assertTrue(published.rejected());
        assertEquals(OptionalInt.of(4), published.exit());
        // When the read step's outcome is closed, before finalisation, the reader's bytes are gone and
        // the context still holds the diagnostic: the object, 64; the code, 64 + 2 * 8; the message,
        // 64 + 2 * 236; the file, 64 + 2 per character; its sort slot, 8; and the two digests, each
        // the object, 64, and its text, 64 + 2 * 64.
        long file = 64 + 2L * directory.resolve("p.ctp").toString().length();
        assertEquals(64 + 80 + 536 + file + 8 + 2 * (64 + 64 + 128), published.totalAfterRejection());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aCheckNameIsCutAfter32CodePointsWithoutSplittingACharacter() throws IOException {
        Path model = write(directory.resolve("M.ctm"), MODEL);
        Path property = write(directory.resolve("P.ctp"), "check C { se(a); }");
        String whole = "c".repeat(31) + SMILE;
        assertEquals(32, whole.codePointCount(0, whole.length()));
        String longer = whole + "d";
        for (String[] named : new String[][] {{whole, whole}, {longer, whole + "..."}}) {
            ReadStepRoutes.Published published = ReadStepRoutes.routeR(Budget.unlimited(), LEVEL_READER,
                    List.of(model), property, List.of(named[0]), false, NOTHING);
            assertEquals(List.of("- error E-CHECK-UNKNOWN no check named '" + named[1] + "' in the property file"),
                    published.diagnostics());
            assertEquals(OptionalInt.of(4), published.exit());
        }
    }

    @Test
    void aModelArgumentOf4097CharactersIsNotReadAndIsReportedWhole() throws IOException {
        Path property = write(directory.resolve("P.ctp"), "check C { se(a); }");
        String argument = directory.resolve("n".repeat(4096 - directory.toString().length())).toString();
        assertEquals(4097, argument.length());
        MemoryFaults recording = MemoryFaults.recording();
        ReadStepRoutes.Published published = ReadStepRoutes.argumentRouteR(recording.budget(), LEVEL_READER,
                List.of(argument), property.toString(), null, false, NOTHING);
        String file = argument.substring(argument.lastIndexOf('/') + 1);
        assertEquals(List.of(file + " error E-IO-READ cannot read the file: not a valid path"),
                published.diagnostics());
        assertTrue(published.report().contains("diagnostic: error E-IO-READ \"" + argument + "\" \"cannot read the"
                + " file: not a valid path\""), "the file field holds the whole argument");
        assertEquals("input:      \"" + argument + "\" ctm none", published.line("input:      \"" + argument));
        assertTrue(published.line("input:      \"" + property).matches(".* ctp [0-9a-f]{64}"));
        assertTrue(published.rejected());
        assertEquals(OptionalInt.of(4), published.exit());
        // The run context reserves for the diagnostic the object, 64; the code, 64 + 2 * 9; the
        // message, 64 + 2 * 38; the file, 64 + 2 * 4097; and its sort slot, 8.
        long diagnostic = 64 + 82 + 140 + 8258 + 8;
        assertEquals(8552, diagnostic);
        List<Long> recorded = recording.requests().stream()
                .filter(request -> request.site().equals("RunContext.diagnostic"))
                .map(MemoryFaults.Request::bytes)
                .toList();
        assertEquals(List.of(diagnostic), recorded, "the run context's one reservation for the diagnostic");
        // Before finalisation the reader's bytes are gone and the context holds the diagnostic and the
        // property file's digest: the object, 64, and its text, 64 + 2 * 64.
        assertEquals(diagnostic + 64 + 64 + 2 * 64, published.totalAfterRejection(),
                "only the context's storage is held when the read step's outcome is closed");
        assertEquals(0, recording.budget().accountedMemory(), "the run releases the context");
    }

    @Test
    void aPropertyArgumentOf4097CharactersIsNotReadAndTheModelsStillAre() throws IOException {
        Path model = write(directory.resolve("M.ctm"), MODEL);
        String argument = directory.resolve("p".repeat(4096 - directory.toString().length())).toString();
        assertEquals(4097, argument.length());
        ReadStepRoutes.Published published = ReadStepRoutes.argumentRouteR(Budget.unlimited(), LEVEL_READER,
                List.of(model.toString()), argument, null, false, NOTHING);
        String file = argument.substring(argument.lastIndexOf('/') + 1);
        assertEquals(List.of(file + " error E-IO-READ cannot read the file: not a valid path"),
                published.diagnostics());
        assertTrue(published.line("input:      \"" + model).matches(".* ctm [0-9a-f]{64}"));
        assertEquals("input:      \"" + argument + "\" ctp none", published.line("input:      \"" + argument));
        assertEquals(OptionalInt.of(4), published.exit());
    }

    /** A spelling of a readable file with redundant separators, of exactly {@code units} UTF-16 units. */
    private static String spelled(String directory, int units) {
        String spelling = directory + "/".repeat(units - directory.length() - "M.ctm".length()) + "M.ctm";
        assertEquals(units, spelling.length());
        assertTrue(Path.of(spelling).toString().length() < 4096, "the parsed path is short");
        return spelling;
    }

    private void assertAccepted(String argument, Path property) {
        ReadStepRoutes.Accepted accepted = ReadStepRoutes.argumentRouteA(Budget.unlimited(), LEVEL_READER,
                List.of(argument), property.toString(), null, false);
        assertEquals(List.of(), accepted.diagnostics());
        assertEquals(List.of(), accepted.selected());
    }

    private void assertRefused(String argument, Path property) {
        ReadStepRoutes.Published published = ReadStepRoutes.argumentRouteR(Budget.unlimited(), LEVEL_READER,
                List.of(argument), property.toString(), null, false, NOTHING);
        assertEquals(List.of("M.ctm error E-IO-READ cannot read the file: not a valid path"), published.diagnostics());
        assertTrue(published.report().contains("\"cannot read the file: not a valid path\""));
        assertEquals(OptionalInt.of(4), published.exit());
    }

    @Test
    void theLimitIsOnTheArgumentAsGivenNotOnThePathItNames() throws IOException {
        write(directory.resolve("M.ctm"), MODEL);
        Path property = write(directory.resolve("P.ctp"), "");
        String base = directory.toString();
        assertAccepted(spelled(base, 4096), property);
        assertRefused(spelled(base, 4097), property);
    }

    @Test
    void theLimitCountsUtf16UnitsNotCodePoints() throws IOException {
        String sub = "s" + SMILE;
        String readable = null;
        try {
            Path folder = Files.createDirectories(Path.of(directory.toString(), sub));
            write(folder.resolve("M.ctm"), MODEL);
            readable = Files.readString(Path.of(directory + "/" + sub + "/M.ctm"), StandardCharsets.UTF_8);
        } catch (IOException | InvalidPathException e) {
            assumeTrue(false, "the file system does not keep the name " + sub + ": " + e);
        }
        assumeTrue(MODEL.equals(readable), "the file is not readable under the name " + sub);
        Path property = write(directory.resolve("P.ctp"), "");
        String base = directory + "/" + sub;
        String refused = spelled(base, 4097);
        assertEquals(4096, refused.codePointCount(0, refused.length()));
        assertRefused(refused, property);
        String accepted = spelled(base, 4096);
        assertEquals(4095, accepted.codePointCount(0, accepted.length()));
        assertAccepted(accepted, property);
    }

    /**
     * Runs the five long model names with a memory limit of 900 MiB and prints the outcome.
     *
     * @param args the number of {@code x} in each name, and a directory for the files
     * @throws IOException if the files cannot be written
     */
    public static void main(String[] args) throws IOException {
        int n = Integer.parseInt(args[0]);
        Path directory = Files.createDirectories(Path.of(args[1]));
        AtomicLong peak = new AtomicLong();
        Budget[] holder = new Budget[1];
        holder[0] = new Budget(Budget.NO_LIMIT, 900L << 20, Budget.NO_LIMIT - 1, () -> {
            Budget budget = holder[0];
            if (budget != null) {
                peak.accumulateAndGet(budget.accountedMemory(), Math::max);
            }
            return 0;
        });
        long start = System.nanoTime();
        ReadStepRoutes.Published published = fiveLongModels(directory, n, holder[0]);
        System.out.println("n=" + n + " millis=" + (System.nanoTime() - start) / 1_000_000);
        System.out.println("exit=" + published.exit() + " rejected=" + published.rejected());
        System.out.println("diagnostics=" + published.diagnostics().size());
        for (String diagnostic : published.diagnostics()) {
            System.out.println("diagnostic-length=" + diagnostic.length() + " head="
                    + diagnostic.substring(0, Math.min(80, diagnostic.length())));
        }
        System.out.println("expected-match=" + published.diagnostics().equals(
                List.of("p.ctp 1:12 error E-CTP-ON " + fiveModelsMessage())));
        System.out.println("accounted-after-reading=" + published.totalAfterReading() + " accounted-at-end="
                + holder[0].accountedMemory() + " peak-at-polls=" + peak.get());
        System.out.println("max-heap=" + Runtime.getRuntime().maxMemory());
        for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            System.out.println("collector=" + collector.getName());
        }
    }
}
