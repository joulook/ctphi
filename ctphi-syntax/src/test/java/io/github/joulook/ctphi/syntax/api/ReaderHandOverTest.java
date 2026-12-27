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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Budget;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests that the readers hand over their results safely: the input is closed before a result is
 * returned, a failing close closes the result and passes the exception on, and an error thrown at
 * any read of the input leaves nothing accounted.
 */
class ReaderHandOverTest {

    private static final byte[] MODEL = ("dtg M { events a, b; props p; state q {a, p}; state r;\n"
            + "  edge q -> r [0,1]; init q; }\ndtg N { events a; state s; init z; }\n"
            + "network K { events a; clocks x; automaton A { location l; init l;\n"
            + "  edge l -> l guard x > 1 reset x emit {a}; } }\nrdtg R { events a; }\n")
            .getBytes(StandardCharsets.UTF_8);
    private static final byte[] PROPERTIES = ("check C on M backend lbl budget (a,b) 1 { sd(a,b,0,1) && "
            + "!(clauseI(a,b; p || q)); }\ncheck D { order(a,b); }\n").getBytes(StandardCharsets.UTF_8);

    /** Reads one kind of file from a stream. */
    private interface Reader {
        Accounted read(InputStream input, Budget budget) throws IOException;
    }

    private static final Reader MODELS = (input, budget) -> ModelReader.readCtm(input, "m.ctm", budget, d -> { });
    private static final Reader CHECKS = (input, budget) -> PropertyReader.readCtp(input, "p.ctp", budget, d -> { });

    /** A stream whose close throws, or which throws an error at its n-th read. */
    private static final class Failing extends ByteArrayInputStream {
        private final boolean closeFails;
        private final long failingRead;
        private long reads;
        private boolean closed;

        Failing(byte[] bytes, boolean closeFails, long failingRead) {
            super(bytes);
            this.closeFails = closeFails;
            this.failingRead = failingRead;
        }

        private void count() {
            if (++reads == failingRead) {
                throw new OutOfMemoryError("injected");
            }
        }

        @Override
        public synchronized int read() {
            count();
            return super.read();
        }

        @Override
        public synchronized int read(byte[] b, int off, int len) {
            count();
            return super.read(b, off, len);
        }

        @Override
        public void close() throws IOException {
            closed = true;
            if (closeFails) {
                throw new IOException("close failed");
            }
        }
    }

    @Test
    void aFailingCloseOfTheInputClosesTheResult() {
        for (Reader reader : new Reader[] {MODELS, CHECKS}) {
            for (byte[] bytes : new byte[][] {MODEL, PROPERTIES}) {
                Budget budget = Budget.unlimited();
                Failing input = new Failing(bytes, true, -1);
                IOException e = assertThrows(IOException.class, () -> reader.read(input, budget));
                assertEquals("close failed", e.getMessage());
                assertTrue(input.closed);
                assertEquals(0, budget.accountedMemory(), "the result read before the close is closed");
            }
        }
    }

    @Test
    void theInputIsClosedBeforeTheResultIsReturned() throws IOException {
        for (Reader reader : new Reader[] {MODELS, CHECKS}) {
            Budget budget = Budget.unlimited();
            Failing input = new Failing(reader == MODELS ? MODEL : PROPERTIES, false, -1);
            Accounted result = reader.read(input, budget);
            assertTrue(input.closed);
            assertTrue(budget.accountedMemory() > 0);
            result.close();
            assertEquals(0, budget.accountedMemory());
        }
    }

    @Test
    void anErrorAtAnyReadOfTheInputLeavesNothingAccounted() throws IOException {
        for (Reader reader : new Reader[] {MODELS, CHECKS}) {
            byte[] bytes = reader == MODELS ? MODEL : PROPERTIES;
            Failing counting = new Failing(bytes, false, -1);
            reader.read(counting, Budget.unlimited()).close();
            assertTrue(counting.reads >= 2, "the read ends with a read that finds the end");
            for (long n = 1; n <= counting.reads; n++) {
                Budget budget = Budget.unlimited();
                Failing input = new Failing(bytes, false, n);
                OutOfMemoryError error = assertThrows(OutOfMemoryError.class, () -> reader.read(input, budget));
                assertEquals("injected", error.getMessage());
                assertTrue(input.closed, "read " + n);
                assertEquals(0, budget.accountedMemory(), "read " + n);
            }
        }
    }

    @Test
    void anErrorWhileTheResultIsConstructedLeavesNothingAccounted() {
        try {
            ModelReader.constructionHook = () -> {
                throw new OutOfMemoryError("injected");
            };
            for (Reader reader : new Reader[] {MODELS, CHECKS}) {
                byte[] bytes = reader == MODELS ? MODEL : PROPERTIES;
                Budget budget = Budget.unlimited();
                Failing input = new Failing(bytes, false, -1);
                OutOfMemoryError error = assertThrows(OutOfMemoryError.class, () -> reader.read(input, budget));
                assertEquals("injected", error.getMessage());
                assertTrue(input.closed);
                assertEquals(0, budget.accountedMemory(), "what was read is closed");
            }
        } finally {
            ModelReader.constructionHook = null;
        }
    }

    @Test
    void anErrorWhileTheCrossFileResultIsConstructedClosesTheOutcome() throws IOException {
        Budget budget = Budget.unlimited();
        try (ModelFile model = ModelReader.readCtm(new ByteArrayInputStream(MODEL), "m.ctm", budget, d -> { });
                PropertyFile properties = PropertyReader.readCtp(new ByteArrayInputStream(PROPERTIES), "p.ctp",
                        budget, d -> { })) {
            long read = budget.accountedMemory();
            try (CrossFileResult result = CrossFileStep.run(List.of(model), properties, budget, d -> { })) {
                assertTrue(result.accountedBytes() > 0, "the result holds a reservation");
            }
            try {
                ModelReader.constructionHook = () -> {
                    throw new OutOfMemoryError("injected");
                };
                OutOfMemoryError error = assertThrows(OutOfMemoryError.class,
                        () -> CrossFileStep.run(List.of(model), properties, budget, d -> { }));
                assertEquals("injected", error.getMessage());
            } finally {
                ModelReader.constructionHook = null;
            }
            assertEquals(read, budget.accountedMemory(), "only the files read stay accounted");
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aFailingCloseAfterAFailedReadKeepsTheFirstException() {
        Budget budget = Budget.unlimited();
        Failing input = new Failing(MODEL, true, 1);
        OutOfMemoryError error = assertThrows(OutOfMemoryError.class, () -> MODELS.read(input, budget));
        assertSame(IOException.class, error.getSuppressed()[0].getClass());
        assertEquals(0, budget.accountedMemory());
    }
}
