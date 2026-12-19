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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests the tokens, their positions, the errors and the resources of the tokenizer. */
class TokenizerTest {

    /**
     * Tokenizes {@code bytes} and lists each token as {@code line:column kind [text]}, up to the end
     * of the file or an invalid token, which is listed as {@code line:column INVALID found}.
     */
    private static List<String> tokens(byte[] bytes) throws IOException, EncodingError {
        List<String> tokens = new ArrayList<>();
        try (Tokenizer tokenizer = new Tokenizer(new ByteArrayInputStream(bytes), Budget.unlimited())) {
            while (tokenizer.advance() != TokenKind.END) {
                TokenKind kind = tokenizer.kind();
                if (kind == TokenKind.INVALID) {
                    tokens.add(tokenizer.line() + ":" + tokenizer.column() + " INVALID " + tokenizer.found());
                    assertThrows(IllegalStateException.class, tokenizer::advance, "an invalid token ends the file");
                    return tokens;
                }
                boolean hasText = kind == TokenKind.WORD || kind == TokenKind.NUMBER
                        || kind == TokenKind.NEGATIVE_NUMBER || kind == TokenKind.LOCATION;
                tokens.add(tokenizer.line() + ":" + tokenizer.column() + " " + kind
                        + (hasText ? " " + tokenizer.text() : ""));
            }
            tokens.add(tokenizer.line() + ":" + tokenizer.column() + " END");
            assertEquals(TokenKind.END, tokenizer.advance(), "the end repeats");
        }
        return tokens;
    }

    private static List<String> tokens(String text) throws IOException, EncodingError {
        return tokens(text.getBytes(StandardCharsets.UTF_8));
    }

    /** Tokenizes {@code text} and returns its last token as {@link #tokens} lists it. */
    private static String last(String text) throws IOException, EncodingError {
        List<String> tokens = tokens(text);
        return tokens.get(tokens.size() - 1);
    }

    /** Tokenizes {@code bytes} to its encoding error and returns it as {@code line:column byte}. */
    private static String encodingError(byte[] bytes) {
        EncodingError error = assertThrows(EncodingError.class, () -> tokens(bytes));
        return error.line() + ":" + error.column() + " " + String.format("0x%02X", error.value());
    }

    @Test
    void aDtgDeclarationIsSplitIntoTokensWithTheirPositions() throws Exception {
        assertEquals(List.of(
                "1:1 WORD dtg", "1:5 WORD D", "1:7 LEFT_BRACE",
                "2:3 WORD events", "2:10 WORD a", "2:11 COMMA", "2:13 WORD b", "2:14 SEMICOLON",
                "3:3 WORD edge", "3:8 WORD q0", "3:11 ARROW", "3:14 WORD q1", "3:17 LEFT_BRACKET", "3:18 NUMBER 0",
                "3:19 COMMA", "3:21 WORD inf", "3:24 RIGHT_PARENTHESIS", "3:25 SEMICOLON",
                "4:1 RIGHT_BRACE", "5:1 END"),
                tokens("dtg D {\n  events a, b;\n  edge q0 -> q1 [0, inf);\n}\n"));
    }

    @Test
    void everyOperatorIsOneToken() throws Exception {
        assertEquals(List.of("1:1 OR", "1:4 AND", "1:7 NOT", "1:9 NOT_EQUAL", "1:12 EQUAL", "1:15 LESS",
                "1:17 LESS_OR_EQUAL", "1:20 GREATER", "1:22 GREATER_OR_EQUAL", "1:25 COLON", "1:27 ASSIGN",
                "1:30 ARROW", "1:33 HASH", "1:35 FREEZE_VARIABLE", "1:38 MINUS_INFINITY",
                "1:43 LEFT_PARENTHESIS", "1:44 RIGHT_PARENTHESIS", "1:45 LEFT_BRACKET", "1:46 RIGHT_BRACKET",
                "1:47 LEFT_BRACE", "1:48 RIGHT_BRACE", "1:49 COMMA", "1:50 SEMICOLON", "1:51 QUESTION", "1:52 END"),
                tokens("|| && ! != == < <= > >= : := -> # $x -inf ()[]{},;?"));
    }

    @Test
    void operatorsWithoutSpacesTakeTheLongestToken() throws Exception {
        assertEquals(List.of("1:1 HASH", "1:2 WORD a", "1:3 LESS_OR_EQUAL", "1:5 HASH", "1:6 WORD b",
                "1:7 AND", "1:9 NOT", "1:10 NOT", "1:11 WORD p", "1:12 OR", "1:14 HASH", "1:15 WORD f",
                "1:16 GREATER_OR_EQUAL", "1:18 FREEZE_VARIABLE", "1:20 END"),
                tokens("#a<=#b&&!!p||#f>=$x"));
        assertEquals(List.of("1:1 WORD q0", "1:3 ARROW", "1:5 WORD q1", "1:8 WORD y", "1:9 ASSIGN",
                "1:11 WORD fresh", "1:16 END"), tokens("q0->q1 y:=fresh"));
    }

    @Test
    void numbersUpToTheLimitKeepTheirDigits() throws Exception {
        String huge = "9".repeat(Tokenizer.MAX_DIGITS);
        assertEquals(List.of("1:1 NUMBER " + huge, "1:1002 NEGATIVE_NUMBER -" + huge, "1:2004 NUMBER 007",
                "1:2008 NEGATIVE_NUMBER -0", "1:2010 END"), tokens(huge + " -" + huge + " 007 -0"));
        assertEquals(List.of("1:1 LOCATION comp@12", "1:9 LOCATION c_1@007", "1:16 END"), tokens("comp@12 c_1@007"));
        assertEquals(List.of("1:1 WORD comp", "1:5 INVALID '@'"), tokens("comp@ 12"));
        assertEquals(List.of("1:1 WORD Left", "1:6 INVALID '@'"), tokens("Left @ 0"));
        assertEquals(List.of("1:1 WORD c", "1:2 INVALID '@x'"), tokens("c@x"));
        assertEquals("1:1 INVALID '@3'", last("@3"));
        assertEquals(List.of("1:1 WORD c", "1:2 INVALID '@3x'"), tokens("c@3x"));
    }

    @Test
    void keywordsAndReservedWordsAreWords() throws Exception {
        assertEquals(List.of("1:1 WORD true", "1:6 WORD false", "1:12 WORD fresh", "1:18 WORD edge",
                "1:23 WORD inf", "1:27 WORD _x9", "1:31 WORD G", "1:32 END"),
                tokens("true false fresh edge inf _x9 G"));
    }

    @Test
    void everyLineEndCountsOnce() throws Exception {
        List<String> expected = List.of("1:1 WORD a", "2:1 WORD b", "3:2 WORD c", "5:1 WORD d", "5:2 END");
        assertEquals(expected, tokens("a\nb\n c\n\nd"));
        assertEquals(expected, tokens("a\r\nb\r\n c\r\n\r\nd"));
        assertEquals(expected, tokens("a\rb\r c\r\rd"));
        assertEquals(expected, tokens("a\r\nb\r c\n\r\nd"));
        assertEquals(List.of("1:1 WORD a", "1:3 WORD b", "2:1 END"), tokens("a\tb\r\n"));
    }

    @Test
    void aLeadingByteOrderMarkIsSkipped() throws Exception {
        assertEquals(List.of("1:1 WORD dtg", "1:4 END"), tokens("\uFEFFdtg"));
        assertEquals(List.of("1:1 END"), tokens("\uFEFF"));
        assertEquals(List.of("1:1 WORD a", "2:1 WORD b", "2:2 END"), tokens("a // \uFEFF mark\nb"));
        assertEquals("1:5 INVALID character U+FEFF", last("dtg \uFEFF"));
        assertEquals("2:1 INVALID character U+FEFF", last("a\n\uFEFF"));
        assertEquals("1:1 INVALID character U+FEFF", last("\uFEFF\uFEFF"));
        assertEquals("1:1 0xEF", encodingError(new byte[] {(byte) 0xEF, (byte) 0xBB, 'a'}));
        assertEquals("1:1 0xEF", encodingError(new byte[] {(byte) 0xEF, (byte) 0xBB}));
        assertEquals("1:1 INVALID character U+FBBF",
                last(new String(new byte[] {(byte) 0xEF, (byte) 0xAE, (byte) 0xBF}, StandardCharsets.UTF_8)));
    }

    @Test
    void commentsRunToTheLineEndAndMayEndTheFile() throws Exception {
        assertEquals(List.of("1:1 WORD a", "2:1 WORD b", "3:1 WORD c", "3:16 END"),
                tokens("a // caf\u00E9 \u2192 \uD83D\uDE00 \u0007 /* // \r\nb//\rc// no line end"));
        assertEquals(List.of("1:3 END"), tokens("//"));
    }

    @Test
    void aSingleSlashIsInvalidAtItsPosition() throws Exception {
        assertEquals("2:3 INVALID '/' (only // comments are supported)", last("a\n  /* comment */"));
        assertEquals("1:1 INVALID " + Tokenizer.LONE_SLASH, last("/"));
        assertEquals("1:3 INVALID " + Tokenizer.LONE_SLASH, last("a /b"));
    }

    @Test
    void bytesMustBeUtf8InCommentsAndOutside() throws Exception {
        assertEquals("1:6 0x80", encodingError(new byte[] {'a', ' ', '/', '/', 'x', (byte) 0x80}));
        assertEquals("1:3 0xC3", encodingError(new byte[] {'/', '/', (byte) 0xC3, '\n'}));
        assertEquals("1:4 0xC0", encodingError(new byte[] {'/', '/', 'x', (byte) 0xC0, (byte) 0xAF}));
        assertEquals("1:3 0xE0", encodingError(new byte[] {'/', '/', (byte) 0xE0, (byte) 0x80, (byte) 0xAF}));
        assertEquals("1:3 0xED", encodingError(new byte[] {'/', '/', (byte) 0xED, (byte) 0xA0, (byte) 0x80}));
        assertEquals("1:3 0xF4",
                encodingError(new byte[] {'/', '/', (byte) 0xF4, (byte) 0x90, (byte) 0x80, (byte) 0x80}));
        assertEquals("1:3 0xF5",
                encodingError(new byte[] {'/', '/', (byte) 0xF5, (byte) 0x80, (byte) 0x80, (byte) 0x80}));
        assertEquals("1:4 0xE2", encodingError(new byte[] {'/', '/', 'x', (byte) 0xE2, (byte) 0x86}));
        assertEquals("1:3 0xFF", encodingError(new byte[] {'a', ' ', (byte) 0xFF, 'b'}));
        assertEquals("2:2 0xC2", encodingError(new byte[] {'\n', 'a', (byte) 0xC2, 'b'}));
        byte[] valid = {'/', '/', (byte) 0xF0, (byte) 0x9F, (byte) 0x98, (byte) 0x80, (byte) 0xC2, (byte) 0x80,
            (byte) 0xF4, (byte) 0x8F, (byte) 0xBF, (byte) 0xBF, (byte) 0xED, (byte) 0x9F, (byte) 0xBF, '\n', 'b'};
        assertEquals(List.of("2:1 WORD b", "2:2 END"), tokens(valid));
        // Four characters precede the bad byte, which is column 5, not 6.
        byte[] lex2 = {'/', '/', ' ', (byte) 0xC3, (byte) 0xA9, (byte) 0xFF, '\n', 'c'};
        assertEquals("1:5 0xFF", encodingError(lex2));
    }

    @Test
    void charactersOutsideCommentsAreAsciiWithoutControlCharacters() throws Exception {
        assertEquals(List.of("1:1 WORD a", "1:3 INVALID character U+00E9"), tokens("a \u00E9t"));
        assertEquals("1:8 INVALID character U+00E9", last("check C\u00E9 {"));
        assertEquals("1:3 INVALID character U+0000", last("a \u0000"));
        assertEquals("1:2 INVALID character U+000C", last("a\fb"));
        assertEquals("1:2 INVALID character U+007F", last("a\u007f"));
        assertEquals("1:3 INVALID character U+1F600", last("a \uD83D\uDE00"));
        String forbidden = "\"%'*+.^`~\\";
        for (int i = 0; i < forbidden.length(); i++) {
            assertEquals(String.format("1:3 INVALID character U+%04X", (int) forbidden.charAt(i)),
                    last("a " + forbidden.charAt(i) + "b"));
        }
    }

    @Test
    void misplacedSignsAreInvalidAtTheirPosition() throws Exception {
        assertEquals("1:4 INVALID '='", last("#a = #b"));
        assertEquals("1:4 INVALID '=b'", last("#a =b"));
        assertEquals("1:3 INVALID '|'", last("p | q"));
        assertEquals("1:3 INVALID '&_1'", last("p &_1"));
        assertEquals("1:4 INVALID '-'", last("[0,- 3]"));
        assertEquals("1:2 INVALID '-infinity'", last("(-infinity,0]"));
        assertEquals("1:2 INVALID '-infx'", last("(-infx,0]"));
        assertEquals("1:2 INVALID '-inf1'", last("(-inf1,0]"));
        assertEquals("1:1 INVALID '-'", last("-"));
        assertEquals("1:1 INVALID '-_'", last("-_"));
        assertEquals("1:1 INVALID '-'", last("-//"));
        assertEquals("1:1 INVALID '-3x'", last("-3x"));
        assertEquals("1:7 INVALID '$y'", last("#f <= $y"));
        assertEquals("1:1 INVALID '$x1'", last("$x1"));
        assertEquals("1:1 INVALID '$'", last("$ x"));
        assertEquals("1:1 INVALID '$1'", last("$1"));
        assertEquals("1:3 INVALID '12ab'", last("[ 12ab"));
        assertEquals("1:1 INVALID '-3_'", last("-3_"));
        assertEquals("1:24 INVALID '3x'", last("check C { repeat(e,1,2,3x); }"));
        assertEquals(List.of("1:1 NEGATIVE_NUMBER -3", "1:3 RIGHT_PARENTHESIS", "1:4 END"), tokens("-3)"));
    }

    @Test
    void foundNamesTheTokenForMessages() throws Exception {
        try (Tokenizer tokenizer = new Tokenizer(input("init q0 007 -2 c@1 ; -inf"), Budget.unlimited())) {
            assertThrows(IllegalStateException.class, tokenizer::found);
            List<String> found = new ArrayList<>();
            do {
                tokenizer.advance();
                found.add(tokenizer.found());
            } while (tokenizer.kind() != TokenKind.END);
            assertEquals(List.of("'init'", "'q0'", "'007'", "'-2'", "'c@1'", "';'", "'-inf'", "end of file"), found);
        }
        String name = "n".repeat(Tokenizer.FOUND_LENGTH);
        try (Tokenizer tokenizer = new Tokenizer(input(name + " " + name + "m 1" + name), Budget.unlimited())) {
            tokenizer.advance();
            assertEquals("'" + name + "'", tokenizer.found());
            tokenizer.advance();
            assertEquals("'" + name + "...'", tokenizer.found());
            tokenizer.advance();
            assertEquals("'1" + name.substring(1) + "...'", tokenizer.found());
        }
    }

    @Test
    void theRestOfAFileIsReadAfterAnError() throws Exception {
        Budget budget = Budget.unlimited();
        byte[] bytes = ("a \u00FF" + " x".repeat(3 * Tokenizer.BUFFER_SIZE)).getBytes(StandardCharsets.UTF_8);
        ByteArrayInputStream in = new ByteArrayInputStream(bytes);
        try (Tokenizer tokenizer = new Tokenizer(in, budget)) {
            tokenizer.advance();
            assertEquals(TokenKind.INVALID, tokenizer.advance());
            tokenizer.skipRest();
            assertEquals(0, in.available());
            tokenizer.skipRest();
        }
        Budget interrupted = Budget.unlimited();
        try (Tokenizer tokenizer = new Tokenizer(new ByteArrayInputStream(bytes), interrupted)) {
            tokenizer.advance();
            interrupted.interrupt();
            assertThrows(Interrupted.class, tokenizer::skipRest);
        }
    }

    @Test
    void theTextIsOnlyForWordsAndNumbers() throws Exception {
        try (Tokenizer tokenizer = new Tokenizer(input("dtg ;"), Budget.unlimited())) {
            tokenizer.advance();
            assertTrue(tokenizer.isWord("dtg"));
            assertFalse(tokenizer.isWord("dt"));
            assertFalse(tokenizer.isWord("dtgs"));
            assertFalse(tokenizer.isWord("dtx"));
            assertEquals(3, tokenizer.textLength());
            tokenizer.advance();
            assertFalse(tokenizer.isWord(";"));
            assertEquals(0, tokenizer.textLength());
            assertThrows(IllegalStateException.class, tokenizer::text);
            assertThrows(NullPointerException.class, () -> tokenizer.isWord(null));
        }
    }

    @Test
    void argumentsAreCheckedByName() {
        assertEquals("input",
                assertThrows(NullPointerException.class, () -> new Tokenizer(null, Budget.unlimited())).getMessage());
        assertEquals("budget", assertThrows(NullPointerException.class, () -> new Tokenizer(input(""), null))
                .getMessage());
    }

    @Test
    void aClosedTokenizerGivesBackItsMemoryAndRefusesToAdvance() throws Exception {
        Budget budget = Budget.unlimited();
        Tokenizer tokenizer = new Tokenizer(input("x".repeat(1000)), budget);
        assertEquals(128L, budget.accountedMemory(), "two bytes per character; the fixed read buffer is not accounted");
        tokenizer.advance();
        assertEquals(2048L, budget.accountedMemory());
        tokenizer.close();
        tokenizer.close();
        assertEquals(0, budget.accountedMemory());
        assertThrows(IllegalStateException.class, tokenizer::advance);
    }

    @Test
    void aStopDuringTheGrowthOfAWordGivesBackTheWholeNewBuffer() throws Exception {
        // Growing from 1024 to 2048 characters counts 1024 units, which always polls; at that poll
        // the old and the new buffer are both reserved.
        List<Long> seen = new ArrayList<>();
        try (Tokenizer tokenizer = new Tokenizer(input("x".repeat(1025)), recording(seen, Long.MAX_VALUE))) {
            assertEquals(TokenKind.WORD, tokenizer.advance());
        }
        long both = Tokenizer.CHARACTER_BYTES * (1024 + 2048);
        int growth = seen.indexOf(both) + 1;
        assertTrue(growth > 0, "the growth polls with both buffers reserved");
        seen.clear();
        Budget budget = recording(seen, growth);
        try (Tokenizer tokenizer = new Tokenizer(input("x".repeat(1025)), budget)) {
            LimitExceeded limit = assertThrows(LimitExceeded.class, tokenizer::advance);
            assertEquals(LimitExceeded.Kind.TIME, limit.kind());
            assertEquals(both, seen.get(seen.size() - 1), "the stop came during the growth");
            assertEquals(Tokenizer.CHARACTER_BYTES * 1024, budget.accountedMemory(),
                    "only the old buffer stays reserved until close");
        }
        assertEquals(0, budget.accountedMemory());
    }

    /**
     * A budget whose clock records the accounted memory at each poll and whose deadline has
     * passed from the given poll on.
     */
    private static Budget recording(List<Long> seen, long acting) {
        Budget[] budget = new Budget[1];
        budget[0] = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> {
            if (budget[0] == null) {
                return 0;
            }
            seen.add(budget[0].accountedMemory());
            return seen.size() >= acting ? 1 : 0;
        });
        return budget[0];
    }

    @Test
    void aLongWordStopsAtTheMemoryLimit() throws Exception {
        Budget budget = Budget.of(Budget.NO_LIMIT, 2 * (64L + 128 + 256), Budget.NO_LIMIT);
        try (Tokenizer tokenizer = new Tokenizer(input("a".repeat(256) + " " + "b".repeat(257)), budget)) {
            assertEquals(TokenKind.WORD, tokenizer.advance());
            assertEquals(256, tokenizer.textLength());
            LimitExceeded limit = assertThrows(LimitExceeded.class, tokenizer::advance);
            assertEquals(LimitExceeded.Kind.MEMORY, limit.kind());
            assertEquals(512L, budget.accountedMemory());
        }
        assertEquals(0, budget.accountedMemory());
        assertThrows(LimitExceeded.class,
                () -> new Tokenizer(input(""), Budget.of(Budget.NO_LIMIT, 127, Budget.NO_LIMIT)));
    }

    @Test
    void anInterruptIsSeenWhileReading() throws Exception {
        Budget budget = Budget.unlimited();
        assertThrows(Interrupted.class, () -> {
            Budget interrupted = Budget.unlimited();
            interrupted.interrupt();
            new Tokenizer(input(""), interrupted).close();
        });
        byte[] text = "a ".repeat(4 * Tokenizer.BUFFER_SIZE).getBytes(StandardCharsets.US_ASCII);
        try (Tokenizer tokenizer = new Tokenizer(new ByteArrayInputStream(text), budget)) {
            tokenizer.advance();
            budget.interrupt();
            assertThrows(Interrupted.class, () -> {
                while (tokenizer.advance() != TokenKind.END) {
                    continue;
                }
            });
        }
    }

    @Test
    void aSlowInputIsReadByteByByte() throws Exception {
        byte[] text = "dtg D { events a; }\r\n// caf\u00E9\r\nx".getBytes(StandardCharsets.UTF_8);
        InputStream trickle = new InputStream() {
            private int next;

            @Override
            public int read() {
                return next < text.length ? text[next++] & 0xFF : -1;
            }

            @Override
            public int read(byte[] bytes, int offset, int length) {
                if (next == text.length) {
                    return -1;
                }
                bytes[offset] = text[next++];
                return 1;
            }
        };
        List<String> expected = tokens(text);
        List<String> actual = new ArrayList<>();
        try (Tokenizer tokenizer = new Tokenizer(trickle, Budget.unlimited())) {
            while (tokenizer.advance() != TokenKind.END) {
                actual.add(tokenizer.line() + ":" + tokenizer.column() + " " + tokenizer.kind()
                        + (tokenizer.kind() == TokenKind.WORD ? " " + tokenizer.text() : ""));
            }
            actual.add(tokenizer.line() + ":" + tokenizer.column() + " END");
        }
        assertEquals(expected, actual);
        assertEquals("3:1 WORD x", actual.get(actual.size() - 2));
    }

    @Test
    void aMillionTokensAreReadInOnePass() throws Exception {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 200_000; i++) {
            text.append("edge s").append(i).append(" -> s").append(i + 1).append(" [1,2];\n");
        }
        byte[] bytes = text.toString().getBytes(StandardCharsets.US_ASCII);
        Budget budget = Budget.unlimited();
        long count = 0;
        try (Tokenizer tokenizer = new Tokenizer(new ByteArrayInputStream(bytes), budget)) {
            while (tokenizer.advance() != TokenKind.END) {
                count++;
            }
            assertEquals(200_001, tokenizer.line());
        }
        assertEquals(200_000L * 10, count);
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aLongNumberKeepsItsFirstDigitsAndCountsTheRest() throws IOException, EncodingError {
        String million = "9".repeat(1_000_000);
        Budget budget = Budget.unlimited();
        try (Tokenizer tokenizer = new Tokenizer(input("x " + million + " -0" + million + " L@" + million + " 7"),
                budget)) {
            assertEquals(TokenKind.WORD, tokenizer.advance());
            assertEquals(0, tokenizer.digitCount());
            assertEquals(TokenKind.NUMBER, tokenizer.advance());
            assertEquals(1_000_000, tokenizer.digitCount());
            assertEquals(Tokenizer.MAX_DIGITS, tokenizer.textLength());
            assertEquals("'" + "9".repeat(Tokenizer.FOUND_LENGTH) + "...'", tokenizer.found());
            // The kept text is accounted by the capacity of its buffer: 1024 characters for 1000.
            assertTrue(budget.accountedMemory() <= Tokenizer.CHARACTER_BYTES * 1024,
                    "accounted " + budget.accountedMemory());
            assertEquals(TokenKind.NEGATIVE_NUMBER, tokenizer.advance());
            assertEquals(1_000_001, tokenizer.digitCount());
            assertEquals(1 + Tokenizer.MAX_DIGITS, tokenizer.textLength());
            assertEquals(TokenKind.LOCATION, tokenizer.advance());
            assertEquals(1_000_000, tokenizer.digitCount());
            assertEquals(2 + Tokenizer.MAX_DIGITS, tokenizer.textLength());
            assertTrue(budget.accountedMemory() <= Tokenizer.CHARACTER_BYTES * 1024,
                    "accounted " + budget.accountedMemory());
            assertEquals(TokenKind.NUMBER, tokenizer.advance());
            assertEquals(1, tokenizer.digitCount());
            assertEquals("7", tokenizer.text());
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void digitsBeyondTheLimitFollowedByALetterAreMalformed() throws IOException, EncodingError {
        String digits = "1".repeat(Tokenizer.MAX_DIGITS + 1);
        assertEquals(List.of("1:1 INVALID '" + "1".repeat(Tokenizer.FOUND_LENGTH) + "...'"), tokens(digits + "x"));
    }

    private static InputStream input(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }
}
