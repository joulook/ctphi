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
import io.github.joulook.ctphi.core.api.CheckDeclaration;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests that the work done after the last byte of a large valid input, the static checks of the
 * file and the availability of its features, polls the budget, so that an interrupt or a deadline
 * is seen there and leaves nothing accounted.
 */
class LargeInputPollsTest {

    private static final int MEMBERS = 100_000;
    private static final byte[] LARGE = ("check C on M {" + " sd(a,b,0,1) &&".repeat(MEMBERS - 1)
            + " sd(a,b,0,1); }\n").getBytes(StandardCharsets.UTF_8);

    /** A stream that notes when it has given its last byte. */
    private static final class Ending extends ByteArrayInputStream {
        private boolean ended;

        Ending(byte[] bytes) {
            super(bytes);
        }

        @Override
        public synchronized int read(byte[] b, int off, int len) {
            int read = super.read(b, off, len);
            ended |= pos == count;
            return read;
        }

        @Override
        public synchronized int read() {
            int read = super.read();
            ended |= pos == count;
            return read;
        }
    }

    /** A budget whose clock notes, at each poll, whether the input had ended, and acts at a poll. */
    private static final class Recording {
        final List<Boolean> afterEnd = new ArrayList<>();
        final Budget budget;
        Ending input;

        Recording(long acting, boolean interrupts) {
            Budget[] made = new Budget[1];
            made[0] = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> {
                if (input == null) {
                    return 0;
                }
                afterEnd.add(input.ended);
                if (afterEnd.size() == acting && interrupts) {
                    made[0].interrupt();
                }
                return afterEnd.size() >= acting && !interrupts ? 1 : 0;
            });
            budget = made[0];
        }

        PropertyFile read() throws IOException {
            input = new Ending(LARGE);
            return PropertyReader.readCtp(input, "p.ctp", budget, d -> { });
        }
    }

    @Test
    void theStaticChecksOfALargeFilePollAfterItsLastByte() throws IOException {
        Recording counting = new Recording(Long.MAX_VALUE, false);
        try (PropertyFile file = counting.read()) {
            assertTrue(file.parsed());
            assertFalse(file.checks().get(0).hasError());
        }
        int first = counting.afterEnd.indexOf(true);
        long after = counting.afterEnd.stream().filter(b -> b).count();
        assertTrue(first >= 0 && after >= MEMBERS / Budget.POLL_INTERVAL,
                "polls after the last byte: " + after);
        for (int poll : new int[] {first + 1, first + 1 + (int) after / 2, counting.afterEnd.size()}) {
            Recording time = new Recording(poll, false);
            LimitExceeded limit = assertThrows(LimitExceeded.class, time::read, "poll " + poll);
            assertEquals(LimitExceeded.Kind.TIME, limit.kind());
            assertTrue(time.afterEnd.get(poll - 1));
            assertEquals(0, time.budget.accountedMemory());
            Recording interrupt = new Recording(poll - 1, true);
            assertThrows(Interrupted.class, interrupt::read, "poll " + poll);
            assertEquals(0, interrupt.budget.accountedMemory());
        }
    }

    @Test
    void theAvailabilityOfALargeCheckPolls() throws IOException {
        Budget budget = Budget.unlimited();
        try (PropertyFile file = PropertyReader.readCtp(new ByteArrayInputStream(LARGE), "p.ctp", budget, d -> { });
                ModelFile model = ModelReader.readCtm(new ByteArrayInputStream(
                        "dtg M { events a, b; state q; init q; }".getBytes(StandardCharsets.UTF_8)), "m.ctm", budget,
                        d -> { })) {
            CheckDeclaration check = file.checks().get(0);
            DtgDeclaration dtg = (DtgDeclaration) model.declarations().get(0);
            int[] polls = {0};
            Budget counting = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> {
                polls[0]++;
                return 0;
            });
            assertTrue(Availability.firstUnavailable(check, dtg, 1, counting).isPresent());
            assertTrue(polls[0] >= 2 * MEMBERS / Budget.POLL_INTERVAL, "polls: " + polls[0]);
            // A deadline that passes, and an interrupt that arrives, half way through the scan.
            int middle = polls[0] / 2;
            int[] seen = {0};
            Budget late = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> ++seen[0] >= middle ? 1 : 0);
            LimitExceeded passed = assertThrows(LimitExceeded.class,
                    () -> Availability.firstUnavailable(check, dtg, 1, late));
            assertEquals(LimitExceeded.Kind.TIME, passed.kind());
            assertEquals(middle, seen[0], "the scan stops at the first poll after the deadline");
            Budget[] stopping = new Budget[1];
            int[] counted = {0};
            stopping[0] = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> {
                if (++counted[0] == middle) {
                    stopping[0].interrupt();
                }
                return 0;
            });
            assertThrows(Interrupted.class, () -> Availability.firstUnavailable(check, dtg, 1, stopping[0]));
            assertEquals(middle, counted[0], "the next poll finds the interrupt before it reads the clock");
            Budget interrupted = Budget.unlimited();
            interrupted.interrupt();
            assertThrows(Interrupted.class, () -> Availability.firstUnavailable(check, dtg, 1, interrupted));
        }
        assertEquals(0, budget.accountedMemory());
    }

    /** The names {@code prefix0} to {@code prefix(count - 1)}, separated by commas. */
    private static String names(String prefix, int count) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) {
            text.append(i == 0 ? "" : ", ").append(prefix).append(i);
        }
        return text.toString();
    }

    /**
     * Reads a file and returns, for each poll of a meter, the method that counted the work and
     * how: {@code "Class.method#tick"} for one unit, {@code "Class.method#add"} for a batch.
     */
    private static List<String> pollingWork(String text, boolean model) throws IOException {
        List<String> polls = new ArrayList<>();
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> {
            polls.add(StackWalker.getInstance().walk(frames -> {
                List<StackWalker.StackFrame> list = frames.toList();
                for (int i = 0; i + 1 < list.size(); i++) {
                    StackWalker.StackFrame frame = list.get(i);
                    if (frame.getClassName().endsWith("Budget$Meter")
                            && (frame.getMethodName().equals("tick") || frame.getMethodName().equals("add"))) {
                        String caller = list.get(i + 1).getClassName();
                        return caller.substring(caller.lastIndexOf('.') + 1) + "."
                                + list.get(i + 1).getMethodName() + "#" + frame.getMethodName();
                    }
                }
                return "?";
            }));
            return 0;
        });
        ByteArrayInputStream input = new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
        if (model) {
            ModelReader.readCtm(input, "m.ctm", budget, d -> { }).close();
        } else {
            PropertyReader.readCtp(input, "p.ctp", budget, d -> { }).close();
        }
        assertEquals(0, budget.accountedMemory());
        return polls;
    }

    @Test
    void aDeadlineStopsTheFormulasFinalisationAndTheStaticChecksEachInItsOwnPhase() throws IOException {
        String text = new String(LARGE, StandardCharsets.UTF_8);
        List<String> polls = pollingWork(text, false);
        String[][] phases = {
            {"BooleanFormula$Builder.build#add", "BooleanFormula$Builder", "build"},
            {"CheckRules.", "CheckRules", null},
        };
        for (String[] phase : phases) {
            int index = -1;
            for (int i = 0; i < polls.size() && index < 0; i++) {
                index = polls.get(i).startsWith(phase[0]) ? i : -1;
            }
            assertTrue(index >= 0, "a poll in " + phase[0]);
            int stopAt = index + 1;
            int[] seen = {0};
            Budget late = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> ++seen[0] >= stopAt ? 1 : 0);
            LimitExceeded stop = assertThrows(LimitExceeded.class, () -> PropertyReader.readCtp(
                    new ByteArrayInputStream(LARGE), "p.ctp", late, d -> { }));
            assertEquals(LimitExceeded.Kind.TIME, stop.kind());
            boolean inPhase = false;
            for (StackTraceElement element : stop.getStackTrace()) {
                inPhase |= element.getClassName().endsWith(phase[1])
                        && (phase[2] == null || element.getMethodName().equals(phase[2]));
            }
            assertTrue(inPhase, "the stop is in " + phase[1]);
            assertEquals(0, late.accountedMemory());
            // An interrupt set at the poll before is seen at the same poll, in the same phase.
            assertTrue(stopAt > 1, "a poll before " + phase[0]);
            Budget[] holder = new Budget[1];
            int[] read = {0};
            holder[0] = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> {
                if (++read[0] == stopAt - 1) {
                    holder[0].interrupt();
                }
                return 0;
            });
            Interrupted interrupt = assertThrows(Interrupted.class, () -> PropertyReader.readCtp(
                    new ByteArrayInputStream(LARGE), "p.ctp", holder[0], d -> { }));
            boolean interruptInPhase = false;
            for (StackTraceElement element : interrupt.getStackTrace()) {
                interruptInPhase |= element.getClassName().endsWith(phase[1])
                        && (phase[2] == null || element.getMethodName().equals(phase[2]));
            }
            assertTrue(interruptInPhase, "the interrupt is seen in " + phase[1]);
            assertEquals(0, holder[0].accountedMemory());
        }
    }

    @Test
    void eachLargeLoopOrCopyOfTheReadersPollsWhileItRuns() throws IOException {
        int n = MEMBERS;
        StringBuilder declarations = new StringBuilder();
        for (int i = 0; i < 2048; i++) {
            declarations.append("dtg D").append(i).append(" { events a; state q; init q; }\n");
        }
        // Each case: what it exercises, the file, whether it is a model, and the counting it needs.
        String[][] cases = {
            {"pending diagnostics", "dtg M { events a; state q {" + names("u", n) + "}; init q; }\n", "m",
                "DiagnosticList.flush#tick"},
            {"invalidation", "dtg M { events " + names("e", n) + "; state q; init z; }\n", "m",
                "CtmParser$DtgReading.invalidate#tick"},
            {"label scan", "dtg M { events " + names("e", n) + "; state q {" + names("e", n) + "}; init q; }\n",
                "m", "CtmParser$DtgReading.state#tick"},
            {"repeated state", "dtg M { events " + names("e", n) + "; state q; state q {" + names("e", n)
                    + "}; init q; }\n", "m", "CtmParser$DtgReading.state#tick"},
            {"label copied", "dtg M { events a; props " + names("p", n) + "; state q {" + names("p", n)
                    + "}; init q; }\n", "m", "CtmParser$DtgReading.state#add"},
            {"declarations copied", declarations.toString(), "m", "CtmParser.takeDeclarations#add"},
            {"many checks", "check " + names("C", n).replace(", ", " { order(a,b); }\ncheck ")
                    + " { order(a,b); }\n", "p", "CtpParser.takeChecks#tick"},
            {"checks copied", "check " + names("C", 2048).replace(", ", " { order(a,b); }\ncheck ")
                    + " { order(a,b); }\n", "p", "CtpParser.takeChecks#add"},
            {"member list copied", "check C { strongsync(" + names("e", 2048) + "; 1); }\n", "p",
                "CtpParser.retain#add"},
        };
        for (String[] c : cases) {
            List<String> polls = pollingWork(c[1], c[2].equals("m"));
            assertTrue(polls.contains(c[3]), c[0] + ": no poll counted by " + c[3] + " among " + polls.size());
        }
    }
}
