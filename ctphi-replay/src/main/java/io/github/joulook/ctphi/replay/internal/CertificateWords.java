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

package io.github.joulook.ctphi.replay.internal;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * The bytes of a certificate file as words, single spaces and line feeds, with their places and with
 * the digest of the whole file. A word is a longest run of the printable ASCII characters other than
 * the space. Lines and columns count from 1, a column counts bytes.
 *
 * <p>The file is read once through a buffer of fixed size, which is not accounted. Only the current
 * word is kept; its storage is reserved before it grows and given back by {@link #close}. Every byte
 * read is a unit of work. The input is not closed here. Confined to one thread.
 */
final class CertificateWords implements AutoCloseable {

    /** The code of a file that does not have the required form. */
    static final String SYNTAX = "E-CTC-SYNTAX";

    private static final int BUFFER_SIZE = 1 << 16;
    private static final int FIRST_LENGTH = 64;

    private final InputStream input;
    private final MessageDigest digest;
    private final Budget.Meter meter;
    private final Reservation storage;
    private final byte[] buffer;
    private int position;
    private int limit;
    private boolean ended;

    /** The place of the next byte. */
    private long line = 1;
    private long column = 1;

    private byte[] word;
    private int length;
    private long wordColumn;

    /**
     * Creates the reader of a file, before its first byte.
     *
     * @param input the bytes of the file
     * @param budget the budget of the read
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if the deadline has passed or the first storage exceeds the memory limit
     */
    CertificateWords(InputStream input, Budget budget) {
        this.input = input;
        this.meter = budget.meter();
        this.storage = budget.reserve(Sizes.ARRAY + FIRST_LENGTH);
        boolean made = false;
        try {
            digest = MessageDigest.getInstance("SHA-256");
            buffer = new byte[BUFFER_SIZE];
            word = new byte[FIRST_LENGTH];
            made = true;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java platform provides SHA-256", e);
        } finally {
            if (!made) {
                storage.close();
            }
        }
    }

    /**
     * Returns the meter of the read.
     *
     * @return the meter
     */
    Budget.Meter meter() {
        return meter;
    }

    /** Gives back the storage of the word. */
    @Override
    public void close() {
        storage.close();
    }

    // ------------------------------------------------------------------ places of the file

    /**
     * Reads the word that begins at the next byte.
     *
     * @param what what stands there in a certificate, for the message if no word does
     * @throws IOException if the input cannot be read
     * @throws CertificateError if no word begins there
     */
    void next(String what) throws IOException, CertificateError {
        if (!isWordByte(peek())) {
            throw expected(what);
        }
        readWord();
    }

    /**
     * Takes the space between two words.
     *
     * @throws IOException if the input cannot be read
     * @throws CertificateError if the next byte is not a space
     */
    void space() throws IOException, CertificateError {
        if (peek() != ' ') {
            throw expected("a space");
        }
        position++;
        column++;
    }

    /**
     * Takes the line feed after the last word of a line.
     *
     * @throws IOException if the input cannot be read
     * @throws CertificateError if the next byte is not a line feed
     */
    void lineEnd() throws IOException, CertificateError {
        if (peek() != '\n') {
            throw expected("end of line");
        }
        position++;
        line++;
        column = 1;
    }

    /**
     * Checks that the file ends here.
     *
     * @throws IOException if the input cannot be read
     * @throws CertificateError if another byte follows
     */
    void fileEnd() throws IOException, CertificateError {
        if (peek() >= 0) {
            throw expected("end of file");
        }
    }

    /**
     * Reads the rest of the file without looking at it.
     *
     * @throws IOException if the input cannot be read
     */
    void skipRest() throws IOException {
        do {
            position = limit;
        } while (fill());
    }

    /**
     * Returns the digest of the file, which has been read to its end.
     *
     * @return 64 lower-case hexadecimal digits
     */
    String sha256() {
        return HexFormat.of().formatHex(digest.digest());
    }

    // ------------------------------------------------------------------ the current word

    /**
     * Returns the line of the current word.
     *
     * @return the line, from 1
     */
    long wordLine() {
        return line;
    }

    /**
     * Returns the column of the first character of the current word.
     *
     * @return the column, from 1
     */
    long wordColumn() {
        return wordColumn;
    }

    /**
     * Returns the length of the current word.
     *
     * @return the number of characters
     */
    int length() {
        return length;
    }

    /**
     * Returns a character of the current word.
     *
     * @param index its index
     * @return the character
     */
    char charAt(int index) {
        return (char) word[index];
    }

    /**
     * Tells whether the current word is {@code text}.
     *
     * @param text the text
     * @return whether they are equal
     */
    boolean is(String text) {
        return length == text.length() && startsWith(text);
    }

    /**
     * Tells whether the current word begins with {@code text}.
     *
     * @param text the text
     * @return whether it does
     */
    boolean startsWith(String text) {
        if (length < text.length()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (word[i] != text.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns a part of the current word as a new string.
     *
     * @param from the index of the first character
     * @param to the index after the last one
     * @return the text
     */
    String text(int from, int to) {
        return new String(word, from, to - from, StandardCharsets.US_ASCII);
    }

    /**
     * Returns the error that the current word stands where something else is required.
     *
     * @param what what is required
     * @return the error
     */
    CertificateError notAWordFor(String what) {
        String found = length > Texts.LENGTH ? text(0, Texts.LENGTH) + "..." : text(0, length);
        return atWord(SYNTAX, "expected " + what + ", found '" + found + "'");
    }

    /**
     * Returns an error at the first character of the current word.
     *
     * @param code the code
     * @param message the message
     * @return the error
     */
    CertificateError atWord(String code, String message) {
        return new CertificateError(code, line, wordColumn, message);
    }

    // ------------------------------------------------------------------ bytes

    /** Returns the error that something else than the next byte is required; reads a word to quote it. */
    private CertificateError expected(String what) throws IOException {
        int c = peek();
        if (isWordByte(c)) {
            readWord();
            return notAWordFor(what);
        }
        String found = switch (c) {
            case -1 -> "end of file";
            case ' ' -> "a space";
            case '\n' -> "end of line";
            default -> String.format("byte 0x%02X", c);
        };
        return new CertificateError(SYNTAX, line, column, "expected " + what + ", found " + found);
    }

    private static boolean isWordByte(int c) {
        return c > ' ' && c < 0x7F;
    }

    /** Reads the word that begins at the next byte to its end. */
    private void readWord() throws IOException {
        wordColumn = column;
        length = 0;
        int c = peek();
        while (isWordByte(c)) {
            if (length == word.length) {
                grow();
            }
            word[length++] = (byte) c;
            position++;
            c = peek();
        }
        column += length;
    }

    private void grow() {
        int old = word.length;
        int capacity = Sizes.grown(old);
        storage.add(Sizes.ARRAY + capacity);
        meter.add(old);
        word = Arrays.copyOf(word, capacity);
        storage.remove(Sizes.ARRAY + old);
    }

    /** Returns the next byte without taking it, or -1 at the end of the file. */
    private int peek() throws IOException {
        return position < limit || fill() ? buffer[position] & 0xFF : -1;
    }

    /** Reads more bytes into the empty buffer; returns whether there are any. */
    private boolean fill() throws IOException {
        if (ended) {
            return false;
        }
        int read;
        do {
            read = input.read(buffer, 0, buffer.length);
        } while (read == 0);
        if (read < 0) {
            ended = true;
            return false;
        }
        digest.update(buffer, 0, read);
        meter.add(read);
        position = 0;
        limit = read;
        return true;
    }
}
