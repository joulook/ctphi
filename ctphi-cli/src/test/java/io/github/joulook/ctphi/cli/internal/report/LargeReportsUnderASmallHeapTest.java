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

package io.github.joulook.ctphi.cli.internal.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.cli.api.ExitCode;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Writes reports whose size is far beyond their writers' buffers in a separate Java process with a
 * small heap: a report of a million records, and a report with a value of ten million characters,
 * each of which grows sixfold when escaped. A writer that copied the whole document, a whole line
 * or a whole escaped value would run out of memory.
 */
class LargeReportsUnderASmallHeapTest {

    /** The number of records of the large report. */
    static final int RECORDS = 1_000_000;

    /** The length of the long value. */
    static final int LENGTH = 10_000_000;

    @Test
    void millionRecordsAreWrittenInBothForms() throws IOException, InterruptedException {
        assertEquals("ok", child("records", "256m"));
    }

    @Test
    void tenMillionCharacterValueIsWrittenInBothForms() throws IOException, InterruptedException {
        assertEquals("ok", child("value", "64m"));
    }

    /** Runs {@link #main} in a new Java process with the heap {@code heap} and returns its output. */
    private static String child(String mode, String heap) throws IOException, InterruptedException {
        String java = ProcessHandle.current().info().command().orElseThrow();
        Process process = new ProcessBuilder(java, "-Xmx" + heap, "-XX:-UsePerfData",
                "-Djava.io.tmpdir=" + System.getProperty("java.io.tmpdir"),
                "-cp", System.getProperty("java.class.path"), LargeReportsUnderASmallHeapTest.class.getName(), mode)
                .redirectErrorStream(true).start();
        process.getOutputStream().close();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        assertTrue(process.waitFor(5, TimeUnit.MINUTES), "the child process ends");
        assertEquals(0, process.exitValue(), output);
        return output;
    }

    /**
     * Writes the large report named by the argument in both forms to a writer that only counts and
     * checks the end of the document, then prints {@code ok}.
     *
     * @param args {@code records} or {@code value}
     * @throws IOException never: the writer does not fail
     */
    public static void main(String[] args) throws IOException {
        Report report = args[0].equals("records") ? manyRecords() : longValue();
        for (ReportFormat format : ReportFormat.values()) {
            CountingWriter out = new CountingWriter();
            ReportWriter writer = ReportWriter.of(format, out);
            writer.writeBody(report);
            writer.writeTail(false, ExitRule.of(report));
            if (!out.tail.toString().contains(Report.SCHEMA) || out.count < LENGTH) {
                throw new AssertionError("the report is incomplete: " + out.count + " characters");
            }
        }
        System.out.println("ok");
    }

    private static List<InputFile> inputs() {
        return List.of(new InputFile("m.ctm", InputKind.CTM, "0".repeat(64)),
                new InputFile("p.ctp", InputKind.CTP, "1".repeat(64)));
    }

    private static Report manyRecords() {
        List<CheckRecord> checks = new ArrayList<>(RECORDS);
        for (int i = 0; i < RECORDS; i++) {
            checks.add(new UnevaluatedCheck("c" + i, OperationalStatus.LIMIT, LimitExceeded.Kind.TIME));
        }
        return new Report(Report.Kind.CHECK, "v", inputs(), List.of(), true, null, checks, List.of(),
                new RunStop(OperationalStatus.LIMIT, LimitExceeded.Kind.TIME));
    }

    private static Report longValue() {
        String value = "é".repeat(LENGTH);
        return new Report(Report.Kind.CHECK, "v", inputs(), List.of(new Diagnostic(Diagnostic.Severity.ERROR,
                "E-X", value, 1, 1, value)), false, null, List.of(), List.of(), null);
    }

    /** Counts what is written and keeps its last characters. */
    private static final class CountingWriter extends Writer {
        private long count;
        private final StringBuilder tail = new StringBuilder();

        @Override
        public void write(char[] chars, int offset, int length) {
            count += length;
            tail.append(chars, offset, length);
            if (tail.length() > 200) {
                tail.delete(0, tail.length() - 100);
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
