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
import java.io.IOException;
import java.io.InputStream;

/**
 * Splits the bytes of a component file into tokens, one at a time, with the line and column where
 * each begins.
 *
 * <h2>The text</h2>
 *
 * <ul>
 *   <li>Encoding, lines, columns and the cut of found texts are those of {@link Lexer}.
 *   <li>A comment runs from {@code /*} to the first {@code *}{@code /}, over any number of lines,
 *       and may hold any character. It does not nest. A comment without an end is an
 *       {@link TgTokenKind#UNCLOSED_COMMENT} at its beginning. A {@code /} that begins no comment is
 *       an invalid token, found with a hint.
 *   <li>White space and comments separate tokens and never stand inside one.
 *   <li>A word is a letter or underscore, then letters, digits and underscores. The words
 *       {@code loc}, {@code state}, {@code prop}, {@code invar} and {@code trans} directly followed
 *       by a {@code :} that no {@code =} follows are one section token with it. A {@code #} directly
 *       followed by a word is one directive token with it.
 *   <li>A number is one or more digits; a decimal number is digits followed by a point and possibly
 *       digits, or by an exponent, or by both. Neither may be followed by a letter, a digit, an
 *       underscore or a point.
 *   <li>Three texts mark a file that Kronos generated, each a {@link TgTokenKind#PRODUCT} token: a
 *       comment that contains {@code vector state}, which the tokenizer reads no further than this
 *       text and which stands at its beginning; the word {@code L} directly followed by a {@code :}
 *       that no {@code =} follows; and {@code =C>}.
 *   <li>The longest operator wins. Any other text is an invalid token, found as
 *       {@code character U+XXXX}, or, if it begins with a digit, {@code #} or {@code :}, as that
 *       character and the longest run of letters, digits and underscores (and points, after a digit)
 *       that follows it.
 * </ul>
 *
 * <p>A token whose kind {@linkplain TgTokenKind#stops() stops} ends the tokenizing, as an encoding
 * error does: the tokenizer must not be advanced after either, only drained with {@link #skipRest}.
 *
 * <p>{@link Lexer} says how the tokenizer reserves the text of the current token, counts the bytes
 * it reads and polls the budget. The search for the mark in a comment keeps no copy of the comment.
 */
final class TgTokenizer extends Lexer {

    /** What a message names a {@code /} with, which begins no comment. */
    static final String LONE_SLASH = "'/' (only /* */ comments are supported)";

    /** The text in a comment that marks a generated file. */
    private static final String MARK = "vector state";

    private boolean started;
    private TgTokenKind kind;
    /** How a message names the current invalid token. */
    private String invalid;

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
    TgTokenizer(InputStream input, Budget budget) {
        super(input, budget);
    }

    /**
     * Reads the next token.
     *
     * @return its kind; {@link TgTokenKind#END} at the end of the file, and again on every later call
     * @throws IOException if the input cannot be read
     * @throws EncodingError if the bytes before the end of the token are not well-formed UTF-8
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if the deadline has passed, or the token exceeds the memory limit
     * @throws IllegalStateException if the tokenizer is closed, or the current token stops it
     */
    TgTokenKind advance() throws IOException, EncodingError {
        if (isClosed()) {
            throw new IllegalStateException("the tokenizer is closed");
        }
        if (kind != null && kind.stops()) {
            throw new IllegalStateException("the tokenizer stopped at " + kind);
        }
        if (!started) {
            started = true;
            skipByteOrderMark();
        }
        kind = read();
        return kind;
    }

    /**
     * Returns the kind of the current token.
     *
     * @return the kind, or {@code null} before the first {@link #advance}
     */
    TgTokenKind kind() {
        return kind;
    }

    /**
     * Returns the text of the current word, directive, number or decimal number. Of a number it has
     * at most the first {@value #MAX_DIGITS} digits, and of a decimal number as many of each of its
     * parts. The string is a new copy, which the tokenizer does not account.
     *
     * @return the text
     * @throws IllegalStateException if the current token has no text
     */
    String text() {
        if (!hasText()) {
            throw new IllegalStateException("the current token has no text: " + kind);
        }
        return copyOfText();
    }

    /**
     * Returns the number of digits of the current number, every digit counted.
     *
     * @return the number of digits; 0 for any other token
     */
    long digitCount() {
        return kind == TgTokenKind.NUMBER ? countedDigits() : 0;
    }

    /**
     * Tells whether the current token is the directive {@code directive}, without copying its text.
     *
     * @param directive the directive, with its {@code #}
     * @return whether the current token is that directive
     */
    boolean isDirective(String directive) {
        return kind == TgTokenKind.DIRECTIVE && lexemeEquals(directive);
    }

    /**
     * Tells whether the current token is the word {@code word}, without copying its text.
     *
     * @param word the word
     * @return whether the current token is a word equal to {@code word}
     */
    boolean isWord(String word) {
        return kind == TgTokenKind.WORD && lexemeEquals(word);
    }

    /**
     * Returns how a message names the current token, as the part after "found".
     *
     * @return the text
     * @throws IllegalStateException before the first {@link #advance}
     */
    String found() {
        if (kind == null) {
            throw new IllegalStateException("no token yet");
        }
        if (kind == TgTokenKind.INVALID) {
            return invalid;
        }
        return hasText() ? quoteText(0) : kind.description();
    }

    private boolean hasText() {
        return kind == TgTokenKind.WORD || kind == TgTokenKind.DIRECTIVE || kind == TgTokenKind.NUMBER
                || kind == TgTokenKind.DECIMAL;
    }

    @Override
    void append(int c) {
        long larger = growth();
        if (larger > 0) {
            storage().add(larger);
            grow(larger);
        }
        put(c);
    }

    // ------------------------------------------------------------------ tokens

    private TgTokenKind read() throws IOException, EncodingError {
        TgTokenKind stop = skipSpaceAndComments();
        if (stop != null) {
            return stop;
        }
        beginToken();
        int c = peek();
        if (c < 0) {
            return TgTokenKind.END;
        }
        if (c >= 0x80) {
            return invalid(character(readCodePoint()));
        }
        take();
        return switch (c) {
            case '{' -> TgTokenKind.LEFT_BRACE;
            case '}' -> TgTokenKind.RIGHT_BRACE;
            case '(' -> TgTokenKind.LEFT_PARENTHESIS;
            case ')' -> TgTokenKind.RIGHT_PARENTHESIS;
            case ';' -> TgTokenKind.SEMICOLON;
            case ',' -> TgTokenKind.COMMA;
            case '-' -> TgTokenKind.MINUS;
            case '+' -> TgTokenKind.PLUS;
            case '<' -> takeIf('=') ? TgTokenKind.LESS_OR_EQUAL : TgTokenKind.LESS;
            case '>' -> takeIf('=') ? TgTokenKind.GREATER_OR_EQUAL : TgTokenKind.GREATER;
            case '=' -> equal();
            case ':' -> takeIf('=') ? TgTokenKind.ASSIGN : malformed(c);
            case '#' -> directive();
            case '/' -> invalid(LONE_SLASH);
            default -> wordOrNumber(c);
        };
    }

    private TgTokenKind invalid(String found) {
        invalid = found;
        return TgTokenKind.INVALID;
    }

    /** Ends a malformed token that begins with {@code first}, which is taken: takes the run after it. */
    private TgTokenKind malformed(int first) throws IOException {
        append(first);
        readWord();
        return invalid(quoteText(0));
    }

    private TgTokenKind equal() throws IOException {
        if (takeIf('>')) {
            return TgTokenKind.ARROW;
        }
        return peek() == 'C' && peekAt(1) == '>' ? TgTokenKind.PRODUCT : TgTokenKind.EQUAL;
    }

    private TgTokenKind directive() throws IOException {
        if (!isLetter(peek())) {
            return malformed('#');
        }
        append('#');
        readWord();
        return TgTokenKind.DIRECTIVE;
    }

    private TgTokenKind wordOrNumber(int c) throws IOException {
        if (isDigit(c)) {
            append(c);
            return number();
        }
        if (!isLetter(c)) {
            return invalid(character(c));
        }
        append(c);
        readWord();
        if (peek() != ':' || peekAt(1) == '=') {
            return TgTokenKind.WORD;
        }
        TgTokenKind section = section();
        if (section != TgTokenKind.WORD) {
            take();
        }
        return section;
    }

    /** Returns the token that the current word forms with a {@code :} directly after it. */
    private TgTokenKind section() {
        if (lexemeEquals("loc")) {
            return TgTokenKind.LOC;
        }
        if (lexemeEquals("state")) {
            return TgTokenKind.STATE;
        }
        if (lexemeEquals("prop")) {
            return TgTokenKind.PROP;
        }
        if (lexemeEquals("invar")) {
            return TgTokenKind.INVAR;
        }
        if (lexemeEquals("trans")) {
            return TgTokenKind.TRANS;
        }
        return lexemeEquals("L") ? TgTokenKind.PRODUCT : TgTokenKind.WORD;
    }

    /** Reads a number, a decimal number or a malformed one, whose first digit is taken. */
    private TgTokenKind number() throws IOException {
        TgTokenKind number = TgTokenKind.NUMBER;
        readDigits(1);
        if (peek() == '.') {
            append(take());
            // The digits of a fraction do not count as digits of a number.
            readDigits(0);
            number = TgTokenKind.DECIMAL;
        }
        // The end of the run of letters, digits, underscores and points that a message names.
        int run = -1;
        if (peek() == 'e' || peek() == 'E') {
            int next = peekAt(1);
            boolean signed = next == '+' || next == '-';
            if (isDigit(signed ? peekAt(2) : next)) {
                append(take());
                if (signed) {
                    run = textLength();
                    append(take());
                }
                readDigits(0);
                number = TgTokenKind.DECIMAL;
            }
        }
        int c = peek();
        if (!isLetter(c) && !isDigit(c) && c != '.') {
            return number;
        }
        if (run >= 0) {
            cutText(run);
        } else {
            while (isLetter(c) || isDigit(c) || c == '.') {
                append(take());
                c = peek();
            }
        }
        return invalid(quoteText(0));
    }

    // ------------------------------------------------------------------ space and comments

    /**
     * Skips spaces, tabs, line ends and comments; returns the token that a comment is if it stops
     * the tokenizing, begun at the comment, and null otherwise.
     */
    private TgTokenKind skipSpaceAndComments() throws IOException, EncodingError {
        while (true) {
            int c = peek();
            if (c == ' ' || c == '\t') {
                take();
            } else if (c == '\n' || c == '\r') {
                takeLineEnd();
            } else if (c == '/' && peekAt(1) == '*') {
                beginToken();
                take();
                take();
                TgTokenKind stop = skipCommentText();
                if (stop != null) {
                    return stop;
                }
            } else {
                return null;
            }
        }
    }

    /**
     * Skips the text of a comment and its end. Stops after the mark of a generated file, without
     * looking at what follows it, and at the end of the input.
     */
    private TgTokenKind skipCommentText() throws IOException, EncodingError {
        int matched = 0;
        while (true) {
            int c = peek();
            if (c < 0) {
                return TgTokenKind.UNCLOSED_COMMENT;
            }
            if (c == '*' && peekAt(1) == '/') {
                take();
                take();
                return null;
            }
            if (c == '\n' || c == '\r') {
                takeLineEnd();
            } else if (c < 0x80) {
                take();
            } else {
                readCodePoint();
            }
            // The first character of the mark occurs in it only once, so a mismatch starts again here.
            if (c != MARK.charAt(matched)) {
                matched = 0;
            }
            if (c == MARK.charAt(matched) && ++matched == MARK.length()) {
                return TgTokenKind.PRODUCT;
            }
        }
    }
}
