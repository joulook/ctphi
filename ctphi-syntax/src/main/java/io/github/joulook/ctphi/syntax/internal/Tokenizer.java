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
 * Splits the bytes of a model or property file into tokens, one at a time, with the line and
 * column where each begins.
 *
 * <h2>The text</h2>
 *
 * <ul>
 *   <li>The file is UTF-8. A byte-order mark at its very beginning is skipped and takes no column;
 *       anywhere else it is the character U+FEFF. Bytes that are not well-formed UTF-8, in a
 *       comment or not, raise {@link EncodingError} at the first byte of the bad sequence.
 *   <li>Outside comments only ASCII occurs: spaces, tabs, line ends and the characters of tokens.
 *       Any other character, and a printable character that begins no token, is an
 *       {@link TokenKind#INVALID} token at its position, found as {@code character U+XXXX}.
 *   <li>A comment runs from {@code //} to the end of its line and may hold any character. A
 *       comment may end the file without a line end. A {@code /} that does not begin {@code //}
 *       is an invalid token, found as {@code '/'} with a hint that only {@code //} comments exist.
 *   <li>A line ends with LF, with CR LF, or with a CR that no LF follows. Lines and columns count
 *       from 1, and a column counts characters: a tab is one column, and so is each character of a
 *       comment. The end of a file that ends with a line end is on the next line, at column 1.
 *   <li>A word is a letter or underscore, then letters, digits and underscores. A word directly
 *       followed by {@code @} and a number is one location token. A number is one or more decimal
 *       digits, not followed by a letter, digit or underscore; leading zeros are allowed. A minus
 *       sign directly followed by a number is one negative number, by {@code inf} (and no letter,
 *       digit or underscore) minus infinity, and by {@code >} an arrow. {@code $x} is the freeze
 *       variable.
 *   <li>The longest operator wins: {@code :=}, {@code ->}, {@code ||}, {@code &&}, {@code ==},
 *       {@code !=}, {@code <=} and {@code >=} are single tokens.
 *   <li>A malformed token is text that begins like a token but completes none: digits followed by
 *       a letter or underscore, a minus sign or {@code $} that begins no token, an {@code @} outside
 *       a location, and a single {@code |}, {@code &} or {@code =}. It is an invalid token at its
 *       first character, found as the longest run of that character followed by letters, digits
 *       and underscores. A word before an {@code @} that begins no location is a token of its own.
 *   <li>A found text longer than {@value #FOUND_LENGTH} characters is cut to its first
 *       {@value #FOUND_LENGTH} characters, followed by {@code ...}.
 *   <li>A number, a negative number and the number of a location keep at most their first
 *       {@value #MAX_DIGITS} digits as text; the digits beyond are read and only counted, so the
 *       text of a number never grows past that length. {@link #digitCount} gives the full count,
 *       every digit included, leading zeros too. A parser that takes a number checks the count
 *       before it converts the text.
 * </ul>
 *
 * <p>An invalid token ends the tokenizing, as an encoding error does: the tokenizer must not be
 * advanced after either, only drained with {@link #skipRest}.
 *
 * <h2>Resources</h2>
 *
 * <p>The tokenizer reads the input once through a buffer of {@value #BUFFER_SIZE} bytes and keeps
 * only the current token. The buffer has a fixed size and is not accounted. The current word or
 * number is reserved with the budget, {@value #CHARACTER_BYTES} bytes per character of its
 * capacity, before it is allocated, and given
 * back on {@link #close}; a word
 * or number that would exceed the memory limit or the largest array raises {@link LimitExceeded}.
 * It counts every byte it reads as a unit of work on a meter of the budget, one batch per filling
 * of the buffer, charged after the bytes of that filling have been read. A meter polls when its
 * count since the last poll reaches its interval of 1024 units, so after a completed batch charge
 * fewer than 1024 units are pending; each full filling of {@value #BUFFER_SIZE} bytes polls, while
 * the bytes of short fillings carry over to the next batch. Up to {@value #BUFFER_SIZE} + 1023
 * newly read bytes can therefore precede the next poll caused by a filling. This bounds the bytes
 * read between such polls, not the processing of bytes already in the buffer. A tokenizer
 * is confined to one thread. It does not close the input.
 */
final class Tokenizer implements AutoCloseable {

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

    /** What a message names a {@code /} with, which begins no comment. */
    static final String LONE_SLASH = "'/' (only // comments are supported)";

    private final InputStream input;
    private final Budget.Meter meter;
    private final Reservation storage;
    private final byte[] buffer;
    private int position;
    private int limit;
    private boolean endOfInput;
    private boolean started;

    /** The line of the next byte. */
    private long line = 1;
    /** The column of the next byte. */
    private long column = 1;

    private byte[] lexeme;
    private int lexemeLength;
    /** The number of digits of the current number or location, all counted; 0 for other tokens. */
    private long digitCount;

    private TokenKind kind;
    private long tokenLine;
    private long tokenColumn;
    /** How a message names the current invalid token. */
    private String invalid;
    /** The found text of an invalid token that follows the current word, or null. */
    private String pending;
    private long pendingLine;
    private long pendingColumn;

    /**
     * Creates a tokenizer positioned before the first token. Polls the budget once and reserves
     * the initial storage of the current token.
     *
     * @param input the bytes of the file; the caller closes it
     * @param budget the budget of the read
     * @throws NullPointerException if {@code input} or {@code budget} is null
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if the deadline has passed, or the storage of the token exceeds the memory
     *     limit
     */
    Tokenizer(InputStream input, Budget budget) {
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
     * Reads the next token.
     *
     * @return its kind; {@link TokenKind#END} at the end of the file, and again on every later call
     * @throws IOException if the input cannot be read
     * @throws EncodingError if the bytes before the end of the token are not well-formed UTF-8
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if the deadline has passed, or the token exceeds the memory limit
     * @throws IllegalStateException if the tokenizer is closed, or the current token is invalid
     */
    TokenKind advance() throws IOException, EncodingError {
        if (storage.isClosed()) {
            throw new IllegalStateException("the tokenizer is closed");
        }
        if (kind == TokenKind.INVALID) {
            throw new IllegalStateException("the tokenizer stopped at an invalid token");
        }
        if (!started) {
            started = true;
            skipByteOrderMark();
        }
        lexemeLength = 0;
        digitCount = 0;
        if (pending != null) {
            tokenLine = pendingLine;
            tokenColumn = pendingColumn;
            String found = pending;
            pending = null;
            return invalid(found);
        }
        int c = skipSpaceAndComments();
        tokenLine = line;
        tokenColumn = column;
        if (c < 0) {
            kind = TokenKind.END;
            return kind;
        }
        if (c >= 0x80) {
            return invalid(String.format("character U+%04X", readCodePoint()));
        }
        take();
        kind = switch (c) {
            case '{' -> TokenKind.LEFT_BRACE;
            case '}' -> TokenKind.RIGHT_BRACE;
            case '(' -> TokenKind.LEFT_PARENTHESIS;
            case ')' -> TokenKind.RIGHT_PARENTHESIS;
            case '[' -> TokenKind.LEFT_BRACKET;
            case ']' -> TokenKind.RIGHT_BRACKET;
            case ',' -> TokenKind.COMMA;
            case ';' -> TokenKind.SEMICOLON;
            case '#' -> TokenKind.HASH;
            case '?' -> TokenKind.QUESTION;
            case ':' -> takeIf('=') ? TokenKind.ASSIGN : TokenKind.COLON;
            case '!' -> takeIf('=') ? TokenKind.NOT_EQUAL : TokenKind.NOT;
            case '<' -> takeIf('=') ? TokenKind.LESS_OR_EQUAL : TokenKind.LESS;
            case '>' -> takeIf('=') ? TokenKind.GREATER_OR_EQUAL : TokenKind.GREATER;
            case '=' -> pair(c, TokenKind.EQUAL);
            case '|' -> pair(c, TokenKind.OR);
            case '&' -> pair(c, TokenKind.AND);
            case '@' -> malformed('@');
            case '-' -> minus();
            case '$' -> freezeVariable();
            case '/' -> invalid(LONE_SLASH);
            default -> wordOrNumber(c);
        };
        return kind;
    }

    /**
     * Returns the kind of the current token.
     *
     * @return the kind, or {@code null} before the first {@link #advance}
     */
    TokenKind kind() {
        return kind;
    }

    /**
     * Returns the line where the current token begins.
     *
     * @return the line, from 1
     */
    long line() {
        return tokenLine;
    }

    /**
     * Returns the column where the current token begins.
     *
     * @return the column, from 1
     */
    long column() {
        return tokenColumn;
    }

    /**
     * Returns the text of the current word, number or location: the word, the digits of a number,
     * the minus sign and the digits of a negative number, or the word, {@code @} and the digits of
     * a location. The string is a new copy, which the tokenizer does not account; a caller that
     * keeps it accounts for it.
     *
     * @return the text
     * @throws IllegalStateException if the current token has no text
     */
    String text() {
        if (kind != TokenKind.WORD && kind != TokenKind.NUMBER && kind != TokenKind.NEGATIVE_NUMBER
                && kind != TokenKind.LOCATION) {
            throw new IllegalStateException("the current token has no text: " + kind);
        }
        return new String(lexeme, 0, lexemeLength, StandardCharsets.US_ASCII);
    }

    /**
     * Returns the length of the text of the current token, without copying it.
     *
     * @return the number of characters, 0 for a token without text
     */
    int textLength() {
        return lexemeLength;
    }

    /**
     * Returns the number of digits of the current number, negative number (the minus sign not
     * counted) or location (the digits after its {@code @}), every digit counted. The text keeps
     * only the first {@value #MAX_DIGITS} of them, so a caller checks this count before it
     * converts the text.
     *
     * @return the number of digits; 0 for any other token
     */
    long digitCount() {
        return kind == TokenKind.NUMBER || kind == TokenKind.NEGATIVE_NUMBER || kind == TokenKind.LOCATION
                ? digitCount : 0;
    }

    /**
     * Tells whether the current token is the word {@code word}, without copying its text.
     *
     * @param word the word
     * @return whether the current token is a word equal to {@code word}
     * @throws NullPointerException if {@code word} is null
     */
    boolean isWord(String word) {
        if (word == null) {
            throw new NullPointerException("word");
        }
        return kind == TokenKind.WORD && lexemeEquals(word);
    }

    /**
     * Returns how a message names the current token, as the part after "found": the token in
     * quotes, the run of a malformed token in quotes, {@code character U+XXXX} for a character
     * that begins no token, or {@code end of file}. A text longer than {@value #FOUND_LENGTH}
     * characters is cut, as the class comment says.
     *
     * @return the text
     * @throws IllegalStateException before the first {@link #advance}
     */
    String found() {
        if (kind == null) {
            throw new IllegalStateException("no token yet");
        }
        return switch (kind) {
            case INVALID -> invalid;
            case END -> "end of file";
            case WORD, NUMBER, NEGATIVE_NUMBER, LOCATION -> quote(lexeme, 0, lexemeLength);
            default -> kind.description();
        };
    }

    /**
     * Reads the rest of the input to its end without looking at it, counting the bytes as work.
     *
     * @throws IOException if the input cannot be read
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if the deadline has passed
     */
    void skipRest() throws IOException {
        position = limit;
        while (fill()) {
            position = limit;
        }
    }

    /** Gives back the buffers. Does nothing if already closed; does not close the input. */
    @Override
    public void close() {
        storage.close();
    }

    // ------------------------------------------------------------------ tokens

    private TokenKind invalid(String found) {
        invalid = found;
        lexemeLength = 0;
        kind = TokenKind.INVALID;
        return kind;
    }

    /**
     * Returns the ASCII text from {@code from} to {@code to} in quotes, cut as {@link #found}
     * says.
     */
    private static String quote(byte[] text, int from, int to) {
        int kept = Math.min(to - from, FOUND_LENGTH);
        return "'" + new String(text, from, kept, StandardCharsets.US_ASCII) + (to - from > kept ? "...'" : "'");
    }

    /** The second character of a two-character operator, or a malformed token. */
    private TokenKind pair(int first, TokenKind pairKind) throws IOException {
        if (takeIf(first)) {
            return pairKind;
        }
        return malformed(first);
    }

    /**
     * Ends a malformed token whose text so far is the current text and {@code taken}: takes the
     * letters, digits and underscores that follow it, and makes it invalid with that run.
     */
    private TokenKind malformed(int taken) throws IOException {
        append(taken);
        readWord();
        return invalid(quote(lexeme, 0, lexemeLength));
    }

    private TokenKind minus() throws IOException {
        int c = peek();
        if (c == '>') {
            take();
            return TokenKind.ARROW;
        }
        append('-');
        if (isDigit(c)) {
            return readDigits(0) ? TokenKind.NEGATIVE_NUMBER : malformedNumber();
        }
        readWord();
        if (lexemeEquals("-inf")) {
            lexemeLength = 0;
            return TokenKind.MINUS_INFINITY;
        }
        return invalid(quote(lexeme, 0, lexemeLength));
    }

    private TokenKind freezeVariable() throws IOException {
        append('$');
        readWord();
        if (lexemeEquals("$x")) {
            lexemeLength = 0;
            return TokenKind.FREEZE_VARIABLE;
        }
        return invalid(quote(lexeme, 0, lexemeLength));
    }

    private TokenKind wordOrNumber(int c) throws IOException {
        if (isDigit(c)) {
            append(c);
            return readDigits(1) ? TokenKind.NUMBER : malformedNumber();
        }
        if (isLetter(c)) {
            append(c);
            readWord();
            if (peek() != '@') {
                return TokenKind.WORD;
            }
            int wordLength = lexemeLength;
            long atLine = line;
            long atColumn = column;
            append(take());
            if (isDigit(peek()) && readDigits(0)) {
                return TokenKind.LOCATION;
            }
            readWord();
            pending = quote(lexeme, wordLength, lexemeLength);
            pendingLine = atLine;
            pendingColumn = atColumn;
            lexemeLength = wordLength;
            return TokenKind.WORD;
        }
        return invalid(String.format("character U+%04X", c));
    }

    /**
     * Reads the digits of a number, to the first character that is not a digit; returns whether
     * that character ends the number, that is, is not a letter or an underscore. {@code taken}
     * digits of the number are already in the text. The text keeps at most {@link #MAX_DIGITS}
     * digits; all of them are counted in {@link #digitCount}.
     */
    private boolean readDigits(int taken) throws IOException {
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

    /** The current number, directly followed by a letter or underscore: invalid with them. */
    private TokenKind malformedNumber() throws IOException {
        readWord();
        return invalid(quote(lexeme, 0, lexemeLength));
    }

    private void readWord() throws IOException {
        int c = peek();
        while (isLetter(c) || isDigit(c)) {
            append(take());
            c = peek();
        }
    }

    private boolean lexemeEquals(String word) {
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

    /** Appends one ASCII character to the current token, growing its buffer if needed. */
    private void append(int c) {
        if (lexemeLength == lexeme.length) {
            if (lexemeLength == MAX_LEXEME) {
                throw new LimitExceeded(LimitExceeded.Kind.MEMORY,
                        "a word or number is longer than " + MAX_LEXEME + " characters");
            }
            int capacity = (int) Math.min(MAX_LEXEME, 2L * lexemeLength);
            storage.add(CHARACTER_BYTES * capacity);
            boolean grown = false;
            try {
                byte[] larger = new byte[capacity];
                System.arraycopy(lexeme, 0, larger, 0, lexemeLength);
                meter.add(lexemeLength);
                int old = lexeme.length;
                lexeme = larger;
                grown = true;
                storage.remove(CHARACTER_BYTES * old);
            } finally {
                if (!grown) {
                    storage.remove(CHARACTER_BYTES * capacity);
                }
            }
        }
        lexeme[lexemeLength++] = (byte) c;
    }

    // ------------------------------------------------------------------ space and comments

    /** Skips a byte-order mark at the beginning of the file, if there is one. */
    private void skipByteOrderMark() throws IOException {
        if (peek() == 0xEF && peekAt(1) == 0xBB && peekAt(2) == 0xBF) {
            takeByte();
            takeByte();
            takeByte();
        }
    }

    /**
     * Skips spaces, tabs, line ends and comments, and returns the next byte without taking it, or
     * -1 at the end of the input.
     */
    private int skipSpaceAndComments() throws IOException, EncodingError {
        while (true) {
            int c = peek();
            if (c == ' ' || c == '\t') {
                take();
            } else if (c == '\n' || c == '\r') {
                takeLineEnd();
            } else if (c == '/' && peekAt(1) == '/') {
                take();
                take();
                skipCommentText();
            } else {
                return c;
            }
        }
    }

    /** Skips the text of a comment up to its line end, which it leaves, or the end of the input. */
    private void skipCommentText() throws IOException, EncodingError {
        while (true) {
            int c = peek();
            if (c < 0 || c == '\n' || c == '\r') {
                return;
            }
            if (c < 0x80) {
                take();
            } else {
                readCodePoint();
            }
        }
    }

    /**
     * Takes one character of two to four bytes, which begins at the next byte, as one column, and
     * returns its code point.
     */
    private int readCodePoint() throws IOException, EncodingError {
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

    /** Returns the next byte without taking it, or -1 at the end of the input. */
    private int peek() throws IOException {
        if (position == limit && !fill()) {
            return -1;
        }
        return buffer[position] & 0xFF;
    }

    /**
     * Returns the byte {@code ahead} places after the next one, from 1 to 3, without taking
     * anything, or -1 if the input ends before it. Moves the bytes not yet taken to the front of
     * the buffer when it must read more.
     */
    private int peekAt(int ahead) throws IOException {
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

    /** Takes the next byte, which exists, on the current line: one column further. */
    private int take() throws IOException {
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

    /** Takes the next byte if it is {@code c}. */
    private boolean takeIf(int c) throws IOException {
        if (peek() == c) {
            take();
            return true;
        }
        return false;
    }

    /** Takes a line end that begins at the next byte: LF, CR LF, or CR. */
    private void takeLineEnd() throws IOException {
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

    private static boolean isDigit(int c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isLetter(int c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_';
    }
}
