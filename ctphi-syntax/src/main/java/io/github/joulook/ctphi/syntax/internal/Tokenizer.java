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
 * <p>The tokenizer reads the input once and keeps only the current token. {@link Lexer} says how it
 * reserves the text of that token, counts the bytes it reads as work, and polls the budget. A
 * tokenizer is confined to one thread. It does not close the input.
 */
final class Tokenizer extends Lexer {

    /** What a message names a {@code /} with, which begins no comment. */
    static final String LONE_SLASH = "'/' (only // comments are supported)";

    private boolean started;
    private TokenKind kind;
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
        super(input, budget);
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
        if (isClosed()) {
            throw new IllegalStateException("the tokenizer is closed");
        }
        if (kind == TokenKind.INVALID) {
            throw new IllegalStateException("the tokenizer stopped at an invalid token");
        }
        if (!started) {
            started = true;
            skipByteOrderMark();
        }
        if (pending != null) {
            beginToken(pendingLine, pendingColumn);
            String found = pending;
            pending = null;
            return invalid(found);
        }
        int c = skipSpaceAndComments();
        beginToken();
        if (c < 0) {
            kind = TokenKind.END;
            return kind;
        }
        if (c >= 0x80) {
            return invalid(character(readCodePoint()));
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
        return copyOfText();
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
                ? countedDigits() : 0;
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
            case WORD, NUMBER, NEGATIVE_NUMBER, LOCATION -> quoteText(0);
            default -> kind.description();
        };
    }

    // ------------------------------------------------------------------ tokens

    private TokenKind invalid(String found) {
        invalid = found;
        cutText(0);
        kind = TokenKind.INVALID;
        return kind;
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
        return invalid(quoteText(0));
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
            cutText(0);
            return TokenKind.MINUS_INFINITY;
        }
        return invalid(quoteText(0));
    }

    private TokenKind freezeVariable() throws IOException {
        append('$');
        readWord();
        if (lexemeEquals("$x")) {
            cutText(0);
            return TokenKind.FREEZE_VARIABLE;
        }
        return invalid(quoteText(0));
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
            int wordLength = textLength();
            long atLine = nextLine();
            long atColumn = nextColumn();
            append(take());
            if (isDigit(peek()) && readDigits(0)) {
                return TokenKind.LOCATION;
            }
            readWord();
            pending = quoteText(wordLength);
            pendingLine = atLine;
            pendingColumn = atColumn;
            cutText(wordLength);
            return TokenKind.WORD;
        }
        return invalid(character(c));
    }

    /** The current number, directly followed by a letter or underscore: invalid with them. */
    private TokenKind malformedNumber() throws IOException {
        readWord();
        return invalid(quoteText(0));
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

    // ------------------------------------------------------------------ space and comments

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
}
