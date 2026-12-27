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

package io.github.joulook.ctphi.syntax.internal;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * What the tokenizers of all input files share, whatever tokens they form: the bytes of the file
 * with their buffer, the lines and columns, the decoding of UTF-8, the text of the current word or
 * number, and the text by which a message names what was found.
 *
 * <h2>The text</h2>
 *
 * <ul>
 *   <li>The file is UTF-8. A byte-order mark at its very beginning is skipped and takes no column.
 *       Bytes that are not well-formed UTF-8 raise {@link EncodingError} at the first byte of the
 *       bad sequence, when a tokenizer decodes them with {@link #readCodePoint}.
 *   <li>A line ends with LF, with CR LF, or with a CR that no LF follows. Lines and columns count
 *       from 1, and a column counts characters: a tab is one column, and so is each character of a
 *       comment, however many bytes it has.
 *   <li>A found text longer than {@value #FOUND_LENGTH} characters is cut to its first
 *       {@value #FOUND_LENGTH} characters, followed by {@code ...}.
 *   <li>A number keeps at most its first {@value #MAX_DIGITS} digits as text; the digits beyond are
 *       read and only counted, so the text of a number never grows past that length.
 * </ul>
 *
 * <h2>Resources</h2>
 *
 * <p>The input is read once through a buffer of {@value #BUFFER_SIZE} bytes, and only the current
 * token is kept. The buffer has a fixed size and is not accounted. The current word or number is
 * reserved with the budget, {@value #CHARACTER_BYTES} bytes per character of its capacity, before
 * it is allocated, and given back on {@link #close}; a word or number that would exceed the memory
 * limit or the largest array raises {@link LimitExceeded}. Every byte read counts as a unit of work
 * on a meter of the budget, one batch per filling of the buffer, charged after the bytes of that
 * filling have been read. A meter polls when its count since the last poll reaches its interval of
 * 1024 units, so after a completed batch charge fewer than 1024 units are pending; each full filling
 * of {@value #BUFFER_SIZE} bytes polls, while the bytes of short fillings carry over to the next
 * batch. Up to {@value #BUFFER_SIZE} + 1023 newly read bytes can therefore precede the next poll
 * caused by a filling. This bounds the bytes read between such polls, not the processing of bytes
 * already in the buffer. A lexer is confined to one thread. It does not close the input.
 */
abstract class Lexer implements AutoCloseable {

    /** The size of the read buffer, in bytes. */
    static final int BUFFER_SIZE = 1 << 16;

    /** The capacity of the buffer of the current word or number when the tokenizer starts. */
    private static final int INITIAL_LEXEME = 64;

    /** The accounted bytes per character of the current token, the estimate for a character of text. */
    static final long CHARACTER_BYTES = 2;

    /** The longest word or number, in characters: the largest array the JVM allocates safely. */
    static final int MAX_LEXEME = Integer.MAX_VALUE - 8;

    /** The most digits a number may have, and the most a number token keeps as text. */
    static final int MAX_DIGITS = 1000;

    /** The longest found text kept whole, in characters. */
    static final int FOUND_LENGTH = 32;

    private final InputStream input;
    private final Budget.Meter meter;
    private final Reservation storage;
    private final byte[] buffer;
    private int position;
    private int limit;
    private boolean endOfInput;

    /** The line of the next byte. */
    private long line = 1;
    /** The column of the next byte. */
    private long column = 1;

    private byte[] lexeme;
    private int lexemeLength;
    /** The number of digits of the current number or location, all counted; 0 for other tokens. */
    private long digitCount;
    private long tokenLine;
    private long tokenColumn;

    /**
     * Creates a lexer positioned before the first byte. Polls the budget once and reserves the
     * initial storage of the current token.
     *
     * @param input the bytes of the file; the caller closes it
     * @param budget the budget of the read
     * @throws NullPointerException if {@code input} or {@code budget} is null
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if the deadline has passed, or the storage of the token exceeds the memory
     *     limit
     */
    Lexer(InputStream input, Budget budget) {
        if (input == null) {
            throw new NullPointerException("input");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        this.input = input;
        this.meter = budget.meter();
        Reservation reserved = budget.reserve(CHARACTER_BYTES * INITIAL_LEXEME);
        boolean handedOver = false;
        try {
            this.buffer = new byte[BUFFER_SIZE];
            this.lexeme = new byte[INITIAL_LEXEME];
            this.storage = reserved;
            handedOver = true;
        } finally {
            if (!handedOver) {
                reserved.close();
            }
        }
    }

    /**
     * Returns the line where the current token begins.
     *
     * @return the line, from 1
     */
    final long line() {
        return tokenLine;
    }

    /**
     * Returns the column where the current token begins.
     *
     * @return the column, from 1
     */
    final long column() {
        return tokenColumn;
    }

    /**
     * Returns the length of the text of the current token, without copying it.
     *
     * @return the number of characters, 0 for a token without text
     */
    final int textLength() {
        return lexemeLength;
    }

    /**
     * Reads the rest of the input to its end without looking at it, counting the bytes as work.
     *
     * @throws IOException if the input cannot be read
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if the deadline has passed
     */
    final void skipRest() throws IOException {
        position = limit;
        while (fill()) {
            position = limit;
        }
    }

    /** Gives back the buffers. Does nothing if already closed; does not close the input. */
    @Override
    public final void close() {
        storage.close();
    }

    // ------------------------------------------------------------------ the current token

    /**
     * Tells whether the buffers were given back.
     *
     * @return whether {@link #close} was called
     */
    final boolean isClosed() {
        return storage.isClosed();
    }

    /** Begins a token at the next byte: its position is that of the byte, its text is empty. */
    final void beginToken() {
        beginToken(line, column);
    }

    /**
     * Begins a token at the given position, with an empty text.
     *
     * @param atLine the line, from 1
     * @param atColumn the column, from 1
     */
    final void beginToken(long atLine, long atColumn) {
        tokenLine = atLine;
        tokenColumn = atColumn;
        cutText(0);
        digitCount = 0;
    }

    /**
     * Returns the line of the next byte.
     *
     * @return the line, from 1
     */
    final long nextLine() {
        return line;
    }

    /**
     * Returns the column of the next byte.
     *
     * @return the column, from 1
     */
    final long nextColumn() {
        return column;
    }

    /**
     * Returns the text of the current token as a new string, which the lexer does not account.
     *
     * @return the text
     */
    final String copyOfText() {
        return new String(lexeme, 0, lexemeLength, StandardCharsets.US_ASCII);
    }

    /**
     * Keeps only the first {@code length} characters of the text of the current token.
     *
     * @param length the number of characters to keep, at most the length of the text
     */
    final void cutText(int length) {
        lexemeLength = length;
    }

    /**
     * Returns the number of digits that the last {@link #readDigits} of this token counted, or 0.
     *
     * @return the number of digits
     */
    final long countedDigits() {
        return digitCount;
    }

    /**
     * Returns the text of the current token from the character {@code from} to its end in quotes,
     * cut to {@value #FOUND_LENGTH} characters.
     *
     * @param from the number of characters to leave out at the beginning
     * @return the quoted text
     */
    final String quoteText(int from) {
        int length = lexemeLength - from;
        int kept = Math.min(length, FOUND_LENGTH);
        return "'" + new String(lexeme, from, kept, StandardCharsets.US_ASCII) + (length > kept ? "...'" : "'");
    }

    /**
     * Returns how a message names a character that begins no token.
     *
     * @param codePoint the character
     * @return the name, as in {@code character U+0040}
     */
    static String character(int codePoint) {
        return String.format("character U+%04X", codePoint);
    }

    /**
     * Reads the digits of a number, to the first character that is not a digit; returns whether
     * that character ends the number, that is, is not a letter or an underscore. {@code taken}
     * digits of the number are already in the text. The text keeps at most {@link #MAX_DIGITS}
     * digits; all of them are counted in {@link #digitCount}.
     *
     * @param taken the number of digits already in the text
     * @return whether the number ends there
     * @throws IOException if the input cannot be read
     */
    final boolean readDigits(int taken) throws IOException {
        long count = taken;
        while (isDigit(peek())) {
            int digit = take();
            if (count < MAX_DIGITS) {
                append(digit);
            }
            count++;
        }
        digitCount = count;
        return !isLetter(peek());
    }

    /**
     * Appends the letters, digits and underscores that come next to the current token.
     *
     * @throws IOException if the input cannot be read
     */
    final void readWord() throws IOException {
        int c = peek();
        while (isLetter(c) || isDigit(c)) {
            append(take());
            c = peek();
        }
    }

    /**
     * Tells whether the text of the current token is {@code word}.
     *
     * @param word the word, in ASCII
     * @return whether the text equals it
     */
    final boolean lexemeEquals(String word) {
        if (lexemeLength != word.length()) {
            return false;
        }
        for (int i = 0; i < lexemeLength; i++) {
            if (lexeme[i] != word.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Appends one ASCII character to the current token. An implementation asks {@link #growth}
     * for the bytes of a larger text, reserves them with {@link #storage}, calls {@link #grow}, and
     * then {@link #put}. The request is made by the tokenizer itself, so that an observer of the
     * budget's requests sees which tokenizer made it.
     *
     * @param c the character
     * @throws LimitExceeded if the text exceeds the memory limit or the largest array
     */
    abstract void append(int c);

    /**
     * Returns the reservation of the current token's text.
     *
     * @return the reservation
     */
    final Reservation storage() {
        return storage;
    }

    /**
     * Returns the bytes to reserve for a larger text before the next character, 0 if it has room.
     *
     * @return the bytes of the larger text, or 0
     * @throws LimitExceeded if the text has the largest length already
     */
    final long growth() {
        if (lexemeLength < lexeme.length) {
            return 0;
        }
        if (lexemeLength == MAX_LEXEME) {
            throw new LimitExceeded(LimitExceeded.Kind.MEMORY,
                    "a word or number is longer than " + MAX_LEXEME + " characters");
        }
        return CHARACTER_BYTES * Math.min(MAX_LEXEME, 2L * lexemeLength);
    }

    /**
     * Moves the text into a larger array, for which {@code bytes} have just been reserved, and
     * gives back the bytes of the old one, or those of the new one if this fails.
     *
     * @param bytes the bytes of the larger text, as {@link #growth} returned them
     */
    final void grow(long bytes) {
        boolean grown = false;
        try {
            byte[] larger = new byte[(int) (bytes / CHARACTER_BYTES)];
            System.arraycopy(lexeme, 0, larger, 0, lexemeLength);
            meter.add(lexemeLength);
            int old = lexeme.length;
            lexeme = larger;
            grown = true;
            storage.remove(CHARACTER_BYTES * old);
        } finally {
            if (!grown) {
                storage.remove(bytes);
            }
        }
    }

    /**
     * Stores one ASCII character at the end of the text, which has room for it.
     *
     * @param c the character
     */
    final void put(int c) {
        lexeme[lexemeLength++] = (byte) c;
    }

    // ------------------------------------------------------------------ characters of the file

    /**
     * Skips a byte-order mark at the beginning of the file, if there is one.
     *
     * @throws IOException if the input cannot be read
     */
    final void skipByteOrderMark() throws IOException {
        if (peek() == 0xEF && peekAt(1) == 0xBB && peekAt(2) == 0xBF) {
            takeByte();
            takeByte();
            takeByte();
        }
    }

    /**
     * Takes one character of two to four bytes, which begins at the next byte, as one column, and
     * returns its code point.
     *
     * @return the code point
     * @throws IOException if the input cannot be read
     * @throws EncodingError if the bytes are not well-formed UTF-8
     */
    final int readCodePoint() throws IOException, EncodingError {
        int lead = peek();
        int continuation;
        int minimum;
        if (lead >= 0xC2 && lead <= 0xDF) {
            continuation = 1;
            minimum = 0x80;
        } else if (lead >= 0xE0 && lead <= 0xEF) {
            continuation = 2;
            minimum = 0x800;
        } else if (lead >= 0xF0 && lead <= 0xF4) {
            continuation = 3;
            minimum = 0x10000;
        } else {
            throw new EncodingError(line, column, lead);
        }
        int codePoint = lead & (0x3F >> continuation);
        for (int i = 1; i <= continuation; i++) {
            int next = peekAt(i);
            if (next < 0x80 || next > 0xBF) {
                throw new EncodingError(line, column, lead);
            }
            codePoint = codePoint << 6 | next & 0x3F;
        }
        if (codePoint < minimum || codePoint > 0x10FFFF || codePoint >= 0xD800 && codePoint <= 0xDFFF) {
            throw new EncodingError(line, column, lead);
        }
        take();
        for (int i = 0; i < continuation; i++) {
            takeByte();
        }
        return codePoint;
    }

    // ------------------------------------------------------------------ bytes

    /**
     * Returns the next byte without taking it, or -1 at the end of the input.
     *
     * @return the byte, from 0 to 255, or -1
     * @throws IOException if the input cannot be read
     */
    final int peek() throws IOException {
        if (position == limit && !fill()) {
            return -1;
        }
        return buffer[position] & 0xFF;
    }

    /**
     * Returns the byte {@code ahead} places after the next one, from 1 to 3, without taking
     * anything, or -1 if the input ends before it. Moves the bytes not yet taken to the front of
     * the buffer when it must read more.
     *
     * @param ahead the number of places, from 1 to 3
     * @return the byte, from 0 to 255, or -1
     * @throws IOException if the input cannot be read
     */
    final int peekAt(int ahead) throws IOException {
        if (peek() < 0) {
            return -1;
        }
        while (position + ahead >= limit && !endOfInput) {
            if (position > 0) {
                System.arraycopy(buffer, position, buffer, 0, limit - position);
                limit -= position;
                position = 0;
            }
            int read = input.read(buffer, limit, buffer.length - limit);
            if (read < 0) {
                endOfInput = true;
            } else {
                meter.add(read);
                limit += read;
            }
        }
        return position + ahead < limit ? buffer[position + ahead] & 0xFF : -1;
    }

    /**
     * Takes the next byte, which exists, on the current line: one column further.
     *
     * @return the byte, from 0 to 255
     * @throws IOException if the input cannot be read
     */
    final int take() throws IOException {
        column++;
        return takeByte();
    }

    /** Takes the next byte, which exists, without moving the column. */
    private int takeByte() throws IOException {
        if (position == limit && !fill()) {
            throw new IllegalStateException("no byte to take");
        }
        return buffer[position++] & 0xFF;
    }

    /**
     * Takes the next byte if it is {@code c}.
     *
     * @param c the byte
     * @return whether it was taken
     * @throws IOException if the input cannot be read
     */
    final boolean takeIf(int c) throws IOException {
        if (peek() == c) {
            take();
            return true;
        }
        return false;
    }

    /**
     * Takes a line end that begins at the next byte: LF, CR LF, or CR.
     *
     * @throws IOException if the input cannot be read
     */
    final void takeLineEnd() throws IOException {
        int c = takeByte();
        if (c == '\r' && peek() == '\n') {
            takeByte();
        }
        line++;
        column = 1;
    }

    /** Refills the empty buffer; returns whether a byte is now available. */
    private boolean fill() throws IOException {
        if (endOfInput) {
            return false;
        }
        int read;
        do {
            read = input.read(buffer, 0, buffer.length);
        } while (read == 0);
        if (read < 0) {
            endOfInput = true;
            return false;
        }
        meter.add(read);
        position = 0;
        limit = read;
        return true;
    }

    // ------------------------------------------------------------------ characters

    /**
     * Tells whether a byte is a decimal digit.
     *
     * @param c the byte, or -1
     * @return whether it is one
     */
    static boolean isDigit(int c) {
        return c >= '0' && c <= '9';
    }

    /**
     * Tells whether a byte is an ASCII letter or an underscore.
     *
     * @param c the byte, or -1
     * @return whether it is one
     */
    static boolean isLetter(int c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_';
    }
}
