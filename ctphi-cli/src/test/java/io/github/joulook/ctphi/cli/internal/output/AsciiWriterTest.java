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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests the writer that turns the report's characters into bytes. */
class AsciiWriterTest {

    @Test
    void asciiCharactersAreWrittenAsTheirBytes() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        AsciiWriter writer = new AsciiWriter(bytes);
        writer.write("a\u0000~\u007f\n");
        writer.flush();
        assertArrayEquals("a\u0000~\u007f\n".getBytes(StandardCharsets.US_ASCII), bytes.toByteArray());
    }

    /**
     * Bytes are handed on as the buffer fills, in writes of at most one buffer, so that writing a
     * report needs no copy of it.
     */
    @Test
    void bytesAreHandedOnAsTheBufferFills() throws IOException {
        List<Integer> writes = new ArrayList<>();
        OutputStream stream = new OutputStream() {
            @Override
            public void write(int b) {
                writes.add(1);
            }

            @Override
            public void write(byte[] bytes, int offset, int length) {
                writes.add(length);
            }
        };
        AsciiWriter writer = new AsciiWriter(stream);
        writer.write("a".repeat(3 * AsciiWriter.BUFFER_SIZE + 1));
        assertEquals(List.of(AsciiWriter.BUFFER_SIZE, AsciiWriter.BUFFER_SIZE, AsciiWriter.BUFFER_SIZE), writes);
        writer.flush();
        assertEquals(1, writes.get(3));
    }

    /** The writers escape every other character; one that reaches this writer is a defect. */
    @Test
    void anyOtherCharacterIsRefused() throws IOException {
        for (String text : new String[] {"\u0080", "é", "😀", "\ud800"}) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            AsciiWriter writer = new AsciiWriter(bytes);
            assertThrows(IllegalArgumentException.class, () -> writer.write("ok" + text));
            writer.flush();
            assertEquals("ok", bytes.toString(StandardCharsets.US_ASCII));
        }
    }
}
