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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Check;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Reads large inputs on a thread with a small stack: a chain dtg of 10^5 states and 10^5 edges, a
 * property file of 10^4 checks, and a check whose formula is nested 10^5 deep, which is compared,
 * hashed and printed.
 */
class LargeInputsTest {

    private static final int STACK = 1 << 18;

    @TempDir
    Path directory;

    private final List<Diagnostic> found = new ArrayList<>();

    /** Runs a task on a thread with a small stack, so that recursion on the input would fail. */
    private static void onSmallStack(ThrowingTask task) throws InterruptedException {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = new Thread(null, () -> {
            try {
                task.run();
            } catch (Throwable e) {
                failure.set(e);
            }
        }, "small-stack", STACK);
        thread.start();
        thread.join();
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
    }

    /** A task that may throw. */
    @FunctionalInterface
    private interface ThrowingTask {
        void run() throws Exception;
    }

    /**
     * Writes a chain dtg of {@code states} states, each with an edge to the next, the last to itself.
     *
     * @param path the file
     * @param states the number of states
     * @throws IOException if the file cannot be written
     */
    static void writeChain(Path path, int states) throws IOException {
        try (BufferedWriter out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            out.write("dtg M {\n  events a;\n");
            for (int i = 0; i < states; i++) {
                out.write("  state s" + i + (i % 2 == 0 ? " {a};\n" : ";\n"));
            }
            for (int i = 0; i < states; i++) {
                out.write("  edge s" + i + " -> s" + Math.min(i + 1, states - 1) + " [0,1];\n");
            }
            out.write("  init s0;\n}\n");
        }
    }

    @Test
    void aChainOfAHundredThousandStatesIsRead() throws Exception {
        Path path = directory.resolve("chain.ctm");
        writeChain(path, 100_000);
        onSmallStack(() -> {
            Budget budget = Budget.unlimited();
            try (ModelFile file = ModelReader.readCtm(path, budget, found::add)) {
                assertEquals(List.of(), found);
                DtgDeclaration chain = assertInstanceOf(DtgDeclaration.class, file.declarations().get(0));
                assertEquals(100_000, chain.dtg().stateCount());
                assertEquals(100_000, chain.dtg().edgeCount());
                assertEquals("s99999", chain.stateName(99_999));
            }
            assertEquals(0, budget.accountedMemory());
        });
    }

    @Test
    void tenThousandChecksAreRead() throws Exception {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 10_000; i++) {
            text.append("check C").append(i).append(" on M { sd(a,b,0,").append(i).append(") || clauseI(a,b; p); }\n");
        }
        Path path = directory.resolve("many.ctp");
        Files.writeString(path, text);
        onSmallStack(() -> {
            Budget budget = Budget.unlimited();
            try (PropertyFile file = PropertyReader.readCtp(path, budget, found::add)) {
                assertEquals(List.of(), found);
                assertEquals(10_000, file.checks().size());
                assertEquals("C9999", file.checks().get(9_999).check().id().text());
            }
            assertEquals(0, budget.accountedMemory());
        });
    }

    private Check deep(String inner) throws IOException {
        int depth = 100_000;
        Path path = directory.resolve("deep.ctp");
        Files.writeString(path, "check D on M { " + "!(".repeat(depth) + "clauseI(a,b; " + "!(".repeat(depth)
                + inner + ")".repeat(depth) + ")" + ")".repeat(depth) + "; }");
        found.clear();
        try (PropertyFile file = PropertyReader.readCtp(path, Budget.unlimited(), found::add)) {
            assertEquals(List.of(), found);
            return file.checks().get(0).check();
        }
    }

    @Test
    void aCheckNestedAHundredThousandDeepIsReadComparedHashedAndPrinted() throws Exception {
        onSmallStack(() -> {
            Check first = deep("p");
            Check same = deep("p");
            Check other = deep("q");
            assertEquals(first, same);
            assertEquals(first.hashCode(), same.hashCode());
            assertNotEquals(first, other, "the copies differ at the innermost leaf");
            assertFalse(first.equals(null));
            assertTrue(first.toString().matches("Check\\[1:1, \\d+ children\\]"), first.toString());
            assertEquals(100_001, first.formula().size());
        });
    }
}
