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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Ext;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.math.BigInteger;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Tests the JSON writer's escaping, its bounded writes, its layout and its misuse guards. */
class JsonWriterTest {

    private static String quote(String text) {
        StringWriter out = new StringWriter();
        try {
            JsonWriter.writeString(out, text, new char[JsonWriter.SCRATCH]);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toString();
    }

    @Test
    void escapesQuotesBackslashesAndControlCharacters() {
        assertEquals("\"a\\\"b\\\\c\"", quote("a\"b\\c"));
        assertEquals("\"\\b\\t\\n\\f\\r\"", quote("\b\t\n\f\r"));
        assertEquals("\"\\u0000\\u0007\\u001f \\u007f\"", quote("\u0000\u0007\u001f \u007f"));
        assertEquals("\"\"", quote(""));
    }

    @Test
    void escapesEveryNonAsciiCharacterAsUtf16Units() {
        assertEquals("\"\\u00e9\\u2028\\ud83d\\ude00\"", quote("\u00e9\u2028\ud83d\ude00"));
        assertEquals("\"/~\"", quote("/~"));
    }

    /** A surrogate without its partner, or a pair in the wrong order, keeps each unit as its escape. */
    @Test
    void loneSurrogatesAreKeptAsTheirOwnEscapes() {
        assertEquals("\"\\ud800\"", quote("\ud800"));
        assertEquals("\"\\udc00\"", quote("\udc00"));
        assertEquals("\"a\\ud800b\\udfff\"", quote("a\ud800b\udfff"));
        assertEquals("\"\\ude00\\ud83d\"", quote("\ude00\ud83d"));
    }

    /**
     * A string far longer than the buffer is written in pieces of at most the buffer's size, and
     * every piece boundary, wherever an escape falls, gives the same text.
     */
    @Test
    void longStringsAreWrittenInBoundedPieces() throws IOException {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 10_000; i++) {
            text.append(i % 3 == 0 ? '\u00e9' : i % 3 == 1 ? 'a' : '\n');
        }
        StringBuilder expected = new StringBuilder("\"");
        for (int i = 0; i < 10_000; i++) {
            expected.append(i % 3 == 0 ? "\\u00e9" : i % 3 == 1 ? "a" : "\\n");
        }
        expected.append('"');
        for (int size : new int[] {6, 7, 11, JsonWriter.SCRATCH}) {
            BoundedWriter out = new BoundedWriter(size);
            JsonWriter.writeString(out, text.toString(), new char[size]);
            assertEquals(expected.toString(), out.text.toString(), "buffer " + size);
            assertTrue(out.largest <= size, "buffer " + size);
        }
        BoundedWriter out = new BoundedWriter(JsonWriter.SCRATCH);
        new JsonWriter(out).beginArray().value(text.toString()).endArray();
        assertTrue(out.largest <= JsonWriter.SCRATCH);
    }

    @Test
    void layoutIsIndentedWithEmptyContainersOnOneLine() throws IOException {
        StringWriter out = new StringWriter();
        new JsonWriter(out).beginObject()
                .name("a").beginArray().value(1).value("x").nullValue().value(Boolean.TRUE).endArray()
                .name("b").beginObject().endObject()
                .name("c").beginArray().endArray()
                .endObject();
        assertEquals("{\n  \"a\": [\n    1,\n    \"x\",\n    null,\n    true\n  ],\n  \"b\": {},\n  \"c\": []\n}",
                out.toString());
    }

    @Test
    void largeNumbersComeFromInputsAsStrings() {
        assertEquals("123456789012345678901234567890",
                JsonReportWriter.lagBound(Ext.of(new BigInteger("123456789012345678901234567890"))));
        assertEquals("infinite", JsonReportWriter.lagBound(Ext.POS_INF));
    }

    @Test
    void misuseIsRefused() {
        List<Consumer<JsonWriter>> misuses = List.of(
                json -> call(() -> json.beginObject().endArray()),
                json -> call(() -> json.beginArray().endObject()),
                json -> call(() -> json.endObject()),
                json -> call(() -> json.beginObject().value("no name")),
                json -> call(() -> json.beginObject().name("a").name("b")),
                json -> call(() -> json.beginObject().name("a").endObject()),
                json -> call(() -> json.beginArray().name("a")),
                json -> call(() -> json.name("a")),
                json -> call(() -> json.value(1).value(2)),
                json -> call(() -> json.beginObject().endObject().beginObject()));
        for (Consumer<JsonWriter> misuse : misuses) {
            assertThrows(IllegalStateException.class, () -> misuse.accept(new JsonWriter(new StringWriter())));
        }
        assertThrows(NullPointerException.class, () -> new JsonWriter(null));
        assertThrows(NullPointerException.class, () -> new JsonWriter(new StringWriter()).beginObject().name(null));
    }

    @Test
    void reportWriterWritesTheBodyOnceAndThenTheTailOnce() throws IOException {
        Report report = new Report(Report.Kind.CHECK, "v", List.of(new InputFile("m.ctm", InputKind.CTM, null),
                new InputFile("p.ctp", InputKind.CTP, null)),
                List.of(), false, null, List.of(), List.of(), new RunStop(OperationalStatus.INTERRUPTED, null));
        for (ReportFormat format : ReportFormat.values()) {
            ReportWriter early = ReportWriter.of(format, new StringWriter());
            assertThrows(IllegalStateException.class, () -> early.writeTail(true, null));
            ReportWriter writer = ReportWriter.of(format, new StringWriter());
            writer.writeBody(report);
            assertThrows(IllegalStateException.class, () -> writer.writeBody(report));
            assertThrows(IllegalArgumentException.class, () -> writer.writeTail(true,
                    io.github.joulook.ctphi.cli.api.ExitCode.SUCCESS));
            assertThrows(IllegalArgumentException.class, () -> writer.writeTail(false, null));
            writer.writeTail(true, null);
            assertThrows(IllegalStateException.class, () -> writer.writeTail(true, null));
        }
    }

    /** Runs a sequence of writer calls, turning a checked exception into an unchecked one. */
    private static void call(IoAction action) {
        try {
            action.run();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A writer call that may throw {@link IOException}. */
    @FunctionalInterface
    private interface IoAction {
        void run() throws IOException;
    }

    /** Collects what is written and the largest number of characters in one write call. */
    private static final class BoundedWriter extends Writer {
        private final StringBuilder text = new StringBuilder();
        private final int limit;
        private int largest;

        BoundedWriter(int limit) {
            this.limit = limit;
        }

        @Override
        public void write(char[] chars, int offset, int length) {
            largest = Math.max(largest, length);
            text.append(chars, offset, length);
        }

        @Override
        public void write(String string) {
            if (string.length() > limit) {
                largest = Math.max(largest, string.length());
            }
            text.append(string);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
