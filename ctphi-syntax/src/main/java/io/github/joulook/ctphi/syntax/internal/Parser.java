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
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.Position;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.Set;
import java.util.function.Consumer;

/**
 * What the parsers of model and property files share: the tokenizer, the current token, the
 * messages of syntax errors, names and reserved words, numbers, and the diagnostics.
 *
 * <p>The diagnostics of reading (encoding, syntax, reserved words and unavailable declarations)
 * are final when found and go to the {@link #sink} at once. The static checks that run while the
 * file is parsed add theirs to {@link #checks}, which are given to the sink when the parsing
 * reaches the end of the file and dropped when a syntax error, a number that is too long or an
 * encoding error ends it.
 *
 * <p>Nothing here recurses: the parsers built on it recurse only over the fixed structure of the
 * grammar, never over the nesting of the input.
 */
abstract class Parser implements AutoCloseable {

    /** The words that are never names. */
    static final Set<String> RESERVED = Set.of("true", "false", "fresh");

    /**
     * A test hook, null in a read: run by the parsers with the name of an object just before they
     * construct it while a reservation they hold has no other owner, so that a test can make that
     * construction fail. The names are {@code "parser lists"} and {@code "unavailable declaration"}.
     */
    static volatile Consumer<String> constructionHook;

    /** The path of the file, as given on the command line. */
    final String file;
    /** The budget of the read. */
    final Budget budget;
    /** Counts the work after the tokens: building the trees and the static checks of the file. */
    final Budget.Meter meter;
    /** The tokens of the file. */
    final Tokenizer tokens;
    /** Takes the diagnostics as they become final. */
    final DiagnosticSink sink;
    /** The diagnostics of the static checks found while parsing, dropped when the parsing fails. */
    final DiagnosticList checks;

    /** How many reserved words were taken as names so far. */
    long reservedCount;

    private final String encodingCode;
    private final String syntaxCode;
    private final String numberCode;
    private final String reservedCode;

    /**
     * Creates a parser before the first token.
     *
     * @param input the bytes of the file; the caller closes it
     * @param file the path of the file, as given on the command line
     * @param budget the budget of the read
     * @param sink takes the diagnostics as they become final
     * @param encodingCode the code of encoding errors of this kind of file
     * @param syntaxCode the code of syntax errors of this kind of file
     * @param numberCode the code of numbers that are too long in this kind of file
     * @param reservedCode the code of reserved words of this kind of file
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if the deadline has passed or the buffers exceed the memory limit
     */
    Parser(InputStream input, String file, Budget budget, DiagnosticSink sink, String encodingCode,
            String syntaxCode, String numberCode, String reservedCode) {
        this.file = file;
        this.budget = budget;
        this.meter = budget.meter();
        this.sink = sink;
        this.encodingCode = encodingCode;
        this.syntaxCode = syntaxCode;
        this.numberCode = numberCode;
        this.reservedCode = reservedCode;
        Tokenizer tokenizer = new Tokenizer(input, budget);
        boolean made = false;
        try {
            this.checks = new DiagnosticList(budget);
            this.tokens = tokenizer;
            made = true;
        } finally {
            if (!made) {
                tokenizer.close();
            }
        }
    }

    /**
     * Runs the construction test hook, if a test set one.
     *
     * @param what the name of the object about to be constructed
     */
    static void beforeConstruction(String what) {
        Consumer<String> hook = constructionHook;
        if (hook != null) {
            hook.accept(what);
        }
    }

    /**
     * Reads the next token.
     *
     * @throws IOException if the file cannot be read
     * @throws EncodingError if the file is not well-formed UTF-8
     */
    final void next() throws IOException, EncodingError {
        tokens.advance();
    }

    /**
     * Returns the kind of the current token.
     *
     * @return the kind
     */
    final TokenKind kind() {
        return tokens.kind();
    }

    /**
     * Returns the position of the current token.
     *
     * @return the position
     */
    final Position here() {
        return new Position(tokens.line(), tokens.column());
    }

    /**
     * Tells whether the current token is the word {@code word}.
     *
     * @param word the word
     * @return whether it is
     */
    final boolean atWord(String word) {
        return tokens.isWord(word);
    }

    /**
     * Returns the syntax error at the current token: the grammar admits {@code expected} there.
     *
     * @param expected the admissible tokens, each as a list of expected tokens names it
     * @return the error
     */
    final SyntaxError unexpected(String... expected) {
        String[] sorted = expected.clone();
        Arrays.sort(sorted);
        return new SyntaxError(here(), Messages.syntax(Messages.alternatives(sorted), tokens.found()));
    }

    /**
     * Returns how a list of expected tokens names a keyword.
     *
     * @param keyword the keyword
     * @return the keyword in quotes
     */
    static String word(String keyword) {
        return "'" + keyword + "'";
    }

    /**
     * Takes a token of the given kind.
     *
     * @param expected the kind
     * @return its position
     * @throws SyntaxError if the current token is of another kind
     * @throws IOException if the file cannot be read
     * @throws EncodingError if the file is not well-formed UTF-8
     */
    final Position expect(TokenKind expected) throws SyntaxError, IOException, EncodingError {
        if (kind() != expected) {
            throw unexpected(expected.description());
        }
        Position position = here();
        next();
        return position;
    }

    /**
     * Takes the keyword {@code keyword}.
     *
     * @param keyword the keyword
     * @return its position
     * @throws SyntaxError if the current token is not that word
     * @throws IOException if the file cannot be read
     * @throws EncodingError if the file is not well-formed UTF-8
     */
    final Position expectWord(String keyword) throws SyntaxError, IOException, EncodingError {
        if (!atWord(keyword)) {
            throw unexpected(word(keyword));
        }
        Position position = here();
        next();
        return position;
    }

    /**
     * Takes the token that ends a list whose elements are separated by commas.
     *
     * @param end the kind of the token
     * @return its position
     * @throws SyntaxError if the current token is neither that token nor a comma
     * @throws IOException if the file cannot be read
     * @throws EncodingError if the file is not well-formed UTF-8
     */
    final Position endOfList(TokenKind end) throws SyntaxError, IOException, EncodingError {
        if (kind() != end) {
            throw unexpected(end.description(), TokenKind.COMMA.description());
        }
        return expect(end);
    }

    /**
     * Takes a token of the given kind if it is the current one.
     *
     * @param kind the kind
     * @return whether it was taken
     * @throws IOException if the file cannot be read
     * @throws EncodingError if the file is not well-formed UTF-8
     */
    final boolean accept(TokenKind kind) throws IOException, EncodingError {
        if (kind() != kind) {
            return false;
        }
        next();
        return true;
    }

    /**
     * Takes a name. A reserved word is taken as the name, with a diagnostic of reading.
     *
     * @param alternatives the other tokens the grammar admits here, for the message of an error
     * @return the name
     * @throws SyntaxError if the current token is not a word
     * @throws IOException if the file cannot be read
     * @throws EncodingError if the file is not well-formed UTF-8
     */
    final Name name(String... alternatives) throws SyntaxError, IOException, EncodingError {
        if (kind() != TokenKind.WORD) {
            String[] expected = Arrays.copyOf(alternatives, alternatives.length + 1);
            expected[alternatives.length] = TokenKind.WORD.description();
            throw unexpected(expected);
        }
        Name name = new Name(tokens.text(), here());
        if (isReserved(name)) {
            sink.report(name.position().error(reservedCode, file, Messages.reserved(name.text())));
            reservedCount++;
        }
        next();
        return name;
    }

    /**
     * Tells whether a name is a reserved word. Such an occurrence has its diagnostic of reading and
     * gets no other.
     *
     * @param name the name
     * @return whether it is reserved
     */
    static boolean isReserved(Name name) {
        return RESERVED.contains(name.text());
    }

    /**
     * Ends the file if the current number or location has more digits than a number may have.
     * The parser calls it where the grammar has accepted the token, before the digits are
     * converted or measured in any way.
     *
     * @throws SyntaxError the number error, at the token's first character, if the current token
     *     has more than {@value Tokenizer#MAX_DIGITS} digits
     */
    final void checkDigits() throws SyntaxError {
        long digits = tokens.digitCount();
        if (digits > Tokenizer.MAX_DIGITS) {
            throw SyntaxError.numberLength(here(), digits);
        }
    }

    /**
     * Returns the value of the current number token without taking it: the digits, with a sign
     * for a negative number, as an exact integer. The number's length is checked first.
     *
     * @return the value
     * @throws SyntaxError the number error if the number has more digits than a number may have
     */
    final Ext numberValue() throws SyntaxError {
        checkDigits();
        String text = tokens.text();
        if (text.length() <= 18) {
            return Ext.of(Long.parseLong(text));
        }
        return Ext.of(new BigInteger(text));
    }

    /**
     * Parses the whole file. When the parsing reaches the end of the file, the diagnostics of the
     * static checks found while parsing go to the sink. A syntax error, a number with more digits
     * than a number may have, or an encoding error ends the parsing: it goes to the sink with the
     * code of its kind, the diagnostics of the static checks are dropped, and the rest of the file
     * is still read to its end.
     *
     * @return whether the file was parsed without a syntax, number or encoding error
     * @throws IOException if the file cannot be read
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if a limit of the budget is reached
     */
    final boolean parse() throws IOException {
        try {
            next();
            parseFile();
            checks.flush(sink);
            return true;
        } catch (SyntaxError error) {
            checks.close();
            String code = error.isNumberLength() ? numberCode : syntaxCode;
            sink.report(error.position().error(code, file, error.getMessage()));
        } catch (EncodingError error) {
            checks.close();
            Position position = new Position(error.line(), error.column());
            sink.report(position.error(encodingCode, file, Messages.encoding(error.value())));
        }
        tokens.skipRest();
        return false;
    }

    /**
     * Parses the file from its first token, which is current, to its end.
     *
     * @throws SyntaxError if the text is outside the grammar, or a number has more digits than a
     *     number may have
     * @throws IOException if the file cannot be read
     * @throws EncodingError if the file is not well-formed UTF-8
     */
    abstract void parseFile() throws SyntaxError, IOException, EncodingError;

    /** Gives back the tokenizer's buffers and the diagnostics not given to the sink. */
    @Override
    public void close() {
        tokens.close();
        checks.close();
    }
}
