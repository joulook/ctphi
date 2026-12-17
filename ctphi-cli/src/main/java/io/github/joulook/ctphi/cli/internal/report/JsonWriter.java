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

import java.io.IOException;
import java.io.Writer;
import java.util.Arrays;

/**
 * A streaming writer of one JSON text (RFC 8259) in ASCII.
 *
 * <p>Each value is written as it is given, and a string is escaped as it is written, through a
 * buffer of {@value #SCRATCH} characters; no string is copied whole. Besides that buffer, the writer
 * needs two bytes per open container and uses no recursion. Members and elements go on lines of
 * their own, indented by two spaces per level; an empty object or array is written as
 * <code>{}</code> or {@code []}. Strings are escaped as {@link #writeString} describes. Numbers are
 * integers of type {@code long}; values that may exceed that range are written as strings of
 * digits by the caller.
 *
 * <p>Misuse, such as a value where a member name is due or a document closed twice, throws
 * {@link IllegalStateException}. Errors of the underlying writer are passed on; after one, the
 * writer must not be used again.
 */
public final class JsonWriter {

    /** In a container, before its first member or element. */
    private static final byte EMPTY = 0;
    /** In a container, after at least one member or element. */
    private static final byte NONEMPTY = 1;
    /** In an object, after a member name and before its value. */
    private static final byte NAMED = 2;

    /** The size, in characters, of the buffer through which strings are escaped. */
    static final int SCRATCH = 64;

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private final Writer out;
    private final char[] scratch = new char[SCRATCH];
    /** For each open container: whether it is an object. */
    private boolean[] objects = new boolean[8];
    /** For each open container: its state. */
    private byte[] states = new byte[8];
    private int depth;
    private boolean started;

    /**
     * Creates a writer of one JSON text onto {@code out}.
     *
     * @param out where the text goes; it is not flushed or closed by this writer
     * @throws NullPointerException if {@code out} is null
     */
    public JsonWriter(Writer out) {
        this.out = Args.nonNull(out, "out");
    }

    /**
     * Opens an object.
     *
     * @return this writer
     * @throws IOException if the underlying writer fails
     */
    public JsonWriter beginObject() throws IOException {
        return open(true, '{');
    }

    /**
     * Opens an array.
     *
     * @return this writer
     * @throws IOException if the underlying writer fails
     */
    public JsonWriter beginArray() throws IOException {
        return open(false, '[');
    }

    /**
     * Closes the innermost object.
     *
     * @return this writer
     * @throws IOException if the underlying writer fails
     */
    public JsonWriter endObject() throws IOException {
        return close(true, '}');
    }

    /**
     * Closes the innermost array.
     *
     * @return this writer
     * @throws IOException if the underlying writer fails
     */
    public JsonWriter endArray() throws IOException {
        return close(false, ']');
    }

    /**
     * Writes the name of the next member of the innermost object.
     *
     * @param name the name
     * @return this writer
     * @throws NullPointerException if {@code name} is null
     * @throws IOException if the underlying writer fails
     */
    public JsonWriter name(String name) throws IOException {
        Args.nonNull(name, "name");
        if (depth == 0 || !objects[depth - 1] || states[depth - 1] == NAMED) {
            throw new IllegalStateException("a member name is not expected here");
        }
        separate();
        writeString(out, name, scratch);
        out.write(": ");
        states[depth - 1] = NAMED;
        return this;
    }

    /**
     * Writes a string, or {@code null} if {@code value} is null.
     *
     * @param value the string, or null
     * @return this writer
     * @throws IOException if the underlying writer fails
     */
    public JsonWriter value(String value) throws IOException {
        if (value == null) {
            return scalar("null");
        }
        beforeValue();
        writeString(out, value, scratch);
        return this;
    }

    /**
     * Writes an integer.
     *
     * @param value the integer
     * @return this writer
     * @throws IOException if the underlying writer fails
     */
    public JsonWriter value(long value) throws IOException {
        return scalar(Long.toString(value));
    }

    /**
     * Writes {@code true} or {@code false}, or {@code null} if {@code value} is null.
     *
     * @param value the Boolean, or null
     * @return this writer
     * @throws IOException if the underlying writer fails
     */
    public JsonWriter value(Boolean value) throws IOException {
        return scalar(value == null ? "null" : value.toString());
    }

    /**
     * Writes {@code null}.
     *
     * @return this writer
     * @throws IOException if the underlying writer fails
     */
    public JsonWriter nullValue() throws IOException {
        return scalar("null");
    }

    /**
     * Writes {@code text} as a JSON string literal in ASCII: in double quotes, with the quote and the
     * backslash escaped by a backslash, the control characters U+0008, U+0009, U+000A, U+000C and
     * U+000D written as {@code \b}, {@code \t}, {@code \n}, {@code \f} and {@code \r}, and every
     * other character below U+0020, U+007F and every character above it written as
     * {@code \}{@code u} and four lower-case hexadecimal digits, one escape per UTF-16 unit. A
     * surrogate without its partner is written as its own escape, like any other unit. The
     * characters go to {@code out} through {@code scratch}, whatever the length of {@code text}.
     *
     * @param out where the literal goes
     * @param text the text
     * @param scratch a buffer of at least 6 characters, whose contents are overwritten
     * @throws IOException if {@code out} fails
     */
    static void writeString(Writer out, String text, char[] scratch) throws IOException {
        int used = 0;
        scratch[used++] = '"';
        for (int i = 0; i < text.length(); i++) {
            if (used > scratch.length - 6) {
                out.write(scratch, 0, used);
                used = 0;
            }
            char c = text.charAt(i);
            char escape = switch (c) {
                case '"' -> '"';
                case '\\' -> '\\';
                case '\b' -> 'b';
                case '\t' -> 't';
                case '\n' -> 'n';
                case '\f' -> 'f';
                case '\r' -> 'r';
                default -> 0;
            };
            if (escape != 0) {
                scratch[used++] = '\\';
                scratch[used++] = escape;
            } else if (c < 0x20 || c >= 0x7f) {
                scratch[used++] = '\\';
                scratch[used++] = 'u';
                scratch[used++] = HEX[c >>> 12];
                scratch[used++] = HEX[(c >>> 8) & 15];
                scratch[used++] = HEX[(c >>> 4) & 15];
                scratch[used++] = HEX[c & 15];
            } else {
                scratch[used++] = c;
            }
        }
        if (used == scratch.length) {
            out.write(scratch, 0, used);
            used = 0;
        }
        scratch[used++] = '"';
        out.write(scratch, 0, used);
    }

    private JsonWriter open(boolean object, char bracket) throws IOException {
        beforeValue();
        out.write(bracket);
        if (depth == objects.length) {
            objects = Arrays.copyOf(objects, depth * 2);
            states = Arrays.copyOf(states, depth * 2);
        }
        objects[depth] = object;
        states[depth] = EMPTY;
        depth++;
        return this;
    }

    private JsonWriter close(boolean object, char bracket) throws IOException {
        if (depth == 0 || objects[depth - 1] != object || states[depth - 1] == NAMED) {
            throw new IllegalStateException("no " + (object ? "object" : "array") + " to close here");
        }
        boolean empty = states[depth - 1] == EMPTY;
        depth--;
        if (!empty) {
            newline();
        }
        out.write(bracket);
        return this;
    }

    private JsonWriter scalar(String text) throws IOException {
        beforeValue();
        out.write(text);
        return this;
    }

    /** Checks that a value may come here, and writes the separator before it. */
    private void beforeValue() throws IOException {
        if (depth == 0) {
            if (started) {
                throw new IllegalStateException("the document has ended");
            }
            started = true;
            return;
        }
        if (objects[depth - 1]) {
            if (states[depth - 1] != NAMED) {
                throw new IllegalStateException("a member needs a name");
            }
            states[depth - 1] = NONEMPTY;
            return;
        }
        separate();
        states[depth - 1] = NONEMPTY;
    }

    /** Writes the comma, if needed, and the line break before a member or element. */
    private void separate() throws IOException {
        if (states[depth - 1] == NONEMPTY) {
            out.write(',');
        }
        newline();
    }

    private void newline() throws IOException {
        out.write('\n');
        for (int i = 0; i < depth; i++) {
            out.write("  ");
        }
    }
}
