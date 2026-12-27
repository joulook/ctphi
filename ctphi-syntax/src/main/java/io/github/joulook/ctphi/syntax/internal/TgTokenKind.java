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

/** The kinds of token of a component file, with the way a message names each. */
enum TgTokenKind {

    /** A word: a letter or underscore, then letters, digits and underscores. */
    WORD("a name"),
    /** The section {@code loc:}. */
    LOC("'loc:'"),
    /** The section {@code state:}, another spelling of {@code loc:}. */
    STATE("'state:'"),
    /** The section {@code prop:}. */
    PROP("'prop:'"),
    /** The section {@code invar:}. */
    INVAR("'invar:'"),
    /** The section {@code trans:}. */
    TRANS("'trans:'"),
    /** A directive: {@code #} and a word, with nothing between. */
    DIRECTIVE("a directive"),
    /** A natural number of any length; the tokenizer keeps the first digits and counts all. */
    NUMBER("a number"),
    /** A number with a fraction or an exponent, which is recognised only to be refused. */
    DECIMAL("a decimal number"),
    /** An arrow, {@code =>}. */
    ARROW("'=>'"),
    /** An assignment, {@code :=}. */
    ASSIGN("':='"),
    /** Less than. */
    LESS("'<'"),
    /** Less than or equal, {@code <=}. */
    LESS_OR_EQUAL("'<='"),
    /** Equality, written {@code =}. */
    EQUAL("'='"),
    /** Greater than or equal, {@code >=}. */
    GREATER_OR_EQUAL("'>='"),
    /** Greater than. */
    GREATER("'>'"),
    /** A minus sign, which occurs only in refused forms. */
    MINUS("'-'"),
    /** A plus sign, which occurs only in refused forms. */
    PLUS("'+'"),
    /** An opening brace. */
    LEFT_BRACE("'{'"),
    /** A closing brace. */
    RIGHT_BRACE("'}'"),
    /** An opening parenthesis. */
    LEFT_PARENTHESIS("'('"),
    /** A closing parenthesis. */
    RIGHT_PARENTHESIS("')'"),
    /** A semicolon. */
    SEMICOLON("';'"),
    /** A comma. */
    COMMA("','"),
    /** A mark of a file that Kronos generated. */
    PRODUCT("a mark of a generated file"),
    /** A comment without its end; it begins at its {@code /*}. */
    UNCLOSED_COMMENT("end of file"),
    /** Text that forms no token. */
    INVALID("an invalid token"),
    /** The end of the file. */
    END("end of file");

    private final String description;

    TgTokenKind(String description) {
        this.description = description;
    }

    /**
     * Returns how a message names a token of this kind: the token in quotes, or a phrase such as
     * "a name".
     *
     * @return the description
     */
    String description() {
        return description;
    }

    /**
     * Tells whether the token begins a section of a location.
     *
     * @return whether it is {@code loc:}, {@code state:}, {@code prop:}, {@code invar:} or
     *     {@code trans:}
     */
    boolean isSection() {
        return this == LOC || this == STATE || this == PROP || this == INVAR || this == TRANS;
    }

    /**
     * Tells whether nothing after this token may be looked at.
     *
     * @return whether the token ends the tokenizing before the end of the file
     */
    boolean stops() {
        return this == PRODUCT || this == UNCLOSED_COMMENT || this == INVALID;
    }
}
