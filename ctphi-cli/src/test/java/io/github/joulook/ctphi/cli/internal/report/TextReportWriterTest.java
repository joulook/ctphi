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

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Tests that the text form writes a check id as an escaped literal on every kind of check block,
 * and that it writes long diagnostic codes and measurement names, which are unquoted, without
 * copying them whole.
 */
class TextReportWriterTest {

    private static final String DIGEST = "0".repeat(64);

    /** A check id with a quote and a non-ASCII letter is an escaped literal on each kind of block. */
    @Test
    void checkIdsAreEscapedLiteralsOnEveryBlock() throws IOException {
        Report report = new Report(Report.Kind.CHECK, "v", List.of(new InputFile("m.ctm", InputKind.CTM, DIGEST),
                new InputFile("p.ctp", InputKind.CTP, DIGEST)), List.of(), true,
                new ModelFacts("d", ModelFacts.Kind.DTG, 1, 1, null, false, List.of()), List.of(
                        new CompletedCheck(id(1), CompletedCheck.Verdict.HOLDS, Semantics.INTEGER, "p",
                                new Compiled(List.of(new Compiled.Job("j", "d")), List.of()),
                                DenseResult.NOT_REQUESTED, List.of(), List.of(Guarantee.SD_OBSERVER_EXACT), List.of(),
                                List.of(), List.of(), Stats.NONE),
                        new StartedCheck(id(2), OperationalStatus.LIMIT, LimitExceeded.Kind.TIME,
                                Semantics.INTEGER, List.of(), Stats.NONE),
                        new UnevaluatedCheck(id(3), OperationalStatus.LIMIT, LimitExceeded.Kind.TIME)),
                List.of(), null);
        StringWriter out = new StringWriter();
        ReportWriter writer = ReportWriter.of(ReportFormat.TEXT, out);
        writer.writeBody(report);
        writer.writeTail(false, ExitRule.of(report));
        String text = out.toString();
        for (int i = 1; i <= 3; i++) {
            assertTrue(text.contains("\nCTPHI-CHECK \"x\\\"" + i + "\\u00e9\" "), text);
        }
    }

    /** A check id with a quote, the number {@code i} and a non-ASCII letter. */
    private static String id(int i) {
        return "x\"" + i + "\u00e9";
    }

    /**
     * A diagnostic code and a measurement name of a million characters reach the sink in pieces:
     * neither form copies them whole.
     */
    @Test
    void longCodesAndMeasurementNamesAreNotCopiedWhole() throws IOException {
        int length = 1_000_000;
        List<InputFile> inputs = List.of(new InputFile("m.ctm", InputKind.CTM, DIGEST),
                new InputFile("p.ctp", InputKind.CTP, DIGEST));
        Report rejected = new Report(Report.Kind.CHECK, "v", inputs,
                List.of(new Diagnostic(Diagnostic.Severity.ERROR, "E-" + "A".repeat(length), null, 0, 0, "m")),
                false, null, List.of(), List.of(), null);
        Report measured = new Report(Report.Kind.CHECK, "v", inputs, List.of(), true,
                new ModelFacts("d", ModelFacts.Kind.DTG, 1, 1, null, false, List.of()),
                List.of(new CompletedCheck("c", CompletedCheck.Verdict.HOLDS, Semantics.INTEGER, "p",
                        new Compiled(List.of(new Compiled.Job("j", "d")), List.of()), DenseResult.NOT_REQUESTED,
                        List.of(), List.of(Guarantee.SD_OBSERVER_EXACT), List.of(), List.of(), List.of(),
                        new Stats(Map.of("a".repeat(length), 1L)))),
                List.of(), null);
        for (ReportFormat format : ReportFormat.values()) {
            for (Report report : List.of(rejected, measured)) {
                PieceCountingWriter sink = new PieceCountingWriter();
                ReportWriter writer = ReportWriter.of(format, sink);
                writer.writeBody(report);
                writer.writeTail(false, ExitRule.of(report));
                assertTrue(sink.total > length, format + ": everything is written");
                assertTrue(sink.largest <= 4096, format + ": the largest piece has " + sink.largest + " characters");
            }
        }
    }

    /** A sink that keeps only the number of characters it receives and the size of its largest piece. */
    private static final class PieceCountingWriter extends Writer {

        long total;
        int largest;

        private void piece(int length) {
            total += length;
            largest = Math.max(largest, length);
        }

        @Override
        public void write(char[] chars, int offset, int length) {
            piece(length);
        }

        @Override
        public void write(String text, int offset, int length) {
            piece(length);
        }

        @Override
        public void write(int c) {
            piece(1);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
