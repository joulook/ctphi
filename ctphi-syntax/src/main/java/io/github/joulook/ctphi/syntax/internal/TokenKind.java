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

/**
 * The kinds of token in model and property files. Every word is a {@link #WORD}: whether it is a
 * keyword or a name depends on its position, which the parser decides. Text that forms no token
 * is an {@link #INVALID} token, which no rule of the grammar admits.
 */
enum TokenKind {

    /** A word: a letter or underscore, then letters, digits and underscores. */
    WORD("a name"),
    /**
     * A natural number: one or more decimal digits. The token may have any number of digits; the
     * tokenizer keeps at most {@value Tokenizer#MAX_DIGITS} of them and counts the rest, and a
     * parser that takes a number with more digits ends the file with the number error.
     */
    NUMBER("a number"),
    /** A negative integer: a minus sign directly followed by decimal digits. */
    NEGATIVE_NUMBER("a negative integer"),
    /** Minus infinity, written {@code -inf}. */
    MINUS_INFINITY("'-inf'"),
    /** The freeze variable, written {@code $x}. */
    FREEZE_VARIABLE("'$x'"),
    /** An opening brace. */
    LEFT_BRACE("'{'"),
    /** A closing brace. */
    RIGHT_BRACE("'}'"),
    /** An opening parenthesis. */
    LEFT_PARENTHESIS("'('"),
    /** A closing parenthesis. */
    RIGHT_PARENTHESIS("')'"),
    /** An opening bracket. */
    LEFT_BRACKET("'['"),
    /** A closing bracket. */
    RIGHT_BRACKET("']'"),
    /** A comma. */
    COMMA("','"),
    /** A semicolon. */
    SEMICOLON("';'"),
    /** A colon. */
    COLON("':'"),
    /** An assignment, {@code :=}. */
    ASSIGN("':='"),
    /** An arrow, {@code ->}. */
    ARROW("'->'"),
    /** A location of a component: a word, {@code @} and a natural number, with nothing between. */
    LOCATION("a location"),
    /** A hash sign, before an event whose occurrences are counted. */
    HASH("'#'"),
    /** A question mark, the receive marker. */
    QUESTION("'?'"),
    /** Disjunction, {@code ||}. */
    OR("'||'"),
    /** Conjunction, {@code &&}. */
    AND("'&&'"),
    /** Negation, {@code !}. */
    NOT("'!'"),
    /** Equality, {@code ==}. */
    EQUAL("'=='"),
    /** Inequality, {@code !=}. */
    NOT_EQUAL("'!='"),
    /** Less than. */
    LESS("'<'"),
    /** Less than or equal, {@code <=}. */
    LESS_OR_EQUAL("'<='"),
    /** Greater than. */
    GREATER("'>'"),
    /** Greater than or equal, {@code >=}. */
    GREATER_OR_EQUAL("'>='"),
    /** Text that forms no token, such as a character outside the syntax or a malformed number. */
    INVALID("an invalid token"),
    /** The end of the file. */
    END("end of file");

    /** How a message names a token of this kind. */
    private final String description;

    TokenKind(String description) {
        this.description = description;
    }

    /**
     * Returns how a list of expected tokens names a token of this kind: the token in quotes, or a
     * phrase such as "a name".
     *
     * @return the description
     */
    String description() {
        return description;
    }
}
