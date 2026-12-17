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

import java.io.IOException;
import java.io.OutputStream;
import java.io.Writer;

/**
 * A writer of ASCII text onto a byte stream, with a buffer of its own so that it is known which
 * write hands the last bytes of a document to the stream: the one made by {@link #flushBuffer}
 * after the document ends. Each buffer is handed down in one write call.
 *
 * <p>Used by one thread.
 */
final class AsciiWriter extends Writer {

    /** The size of the buffer in bytes. */
    static final int BUFFER_SIZE = 8192;

    private final OutputStream out;
    private final byte[] buffer = new byte[BUFFER_SIZE];
    private int count;

    /**
     * Creates the writer.
     *
     * @param out the byte stream
     */
    AsciiWriter(OutputStream out) {
        this.out = out;
    }

    @Override
    public void write(char[] chars, int offset, int length) throws IOException {
        for (int i = offset; i < offset + length; i++) {
            char c = chars[i];
            if (c > 0x7f) {
                throw new IllegalArgumentException("not an ASCII character: U+" + Integer.toHexString(c));
            }
            if (count == buffer.length) {
                flushBuffer();
            }
            buffer[count++] = (byte) c;
        }
    }

    /**
     * Hands the buffered bytes to the stream in one write call, without flushing the stream.
     *
     * @throws IOException if the stream's write fails; the buffer is then discarded
     */
    void flushBuffer() throws IOException {
        int length = count;
        count = 0;
        if (length > 0) {
            out.write(buffer, 0, length);
        }
    }

    /**
     * Hands the buffered bytes to the stream; does not flush the stream, which is the delivery's
     * step.
     */
    @Override
    public void flush() throws IOException {
        flushBuffer();
    }

    /** Does nothing: the stream belongs to the delivery. */
    @Override
    public void close() {
    }
}
