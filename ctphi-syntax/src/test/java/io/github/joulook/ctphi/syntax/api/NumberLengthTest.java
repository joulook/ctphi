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

package io.github.joulook.ctphi.syntax.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.Member;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests the limit of 1000 digits on a number: where the parsers take a number, a longer one ends
 * the file with the number error before it is converted, in time linear in its length; elsewhere
 * the grammar judges it first.
 */
class NumberLengthTest {

    private static final String MILLION = "9".repeat(1_000_000);
    private static final String D1000 = "9".repeat(1000);
    private static final String D1001 = "9".repeat(1001);
    private static final String MESSAGE = " a number may have at most 1000 digits; this one has ";

    /** The diagnostics of the last read, as {@code line:column CODE message}. */
    private final List<String> found = new ArrayList<>();

    private static Budget oneSecond() {
        return Budget.of(Budget.NO_LIMIT, Budget.NO_LIMIT, 1_000_000_000L);
    }

    private void note(Diagnostic d) {
        found.add(d.line() + ":" + d.column() + " " + d.code() + " " + d.message());
    }

    private ModelFile model(InputStream input, Budget budget) throws IOException {
        found.clear();
        return ModelReader.readCtm(input, "m.ctm", budget, this::note);
    }

    private PropertyFile property(InputStream input, Budget budget) throws IOException {
        found.clear();
        return PropertyReader.readCtp(input, "p.ctp", budget, this::note);
    }

    /** Reads a model file, checks that it failed and was read whole, and returns its diagnostics. */
    private List<String> failedModel(byte[] bytes, Budget budget) throws IOException {
        try (ModelFile file = model(new ByteArrayInputStream(bytes), budget)) {
            assertFalse(file.parsed());
            assertEquals(List.of(), file.declarations());
            assertEquals(sha256(bytes), file.sha256(), "the whole file is read");
        }
        assertEquals(0, budget.accountedMemory());
        return List.copyOf(found);
    }

    private List<String> failedModel(String text, Budget budget) throws IOException {
        return failedModel(text.getBytes(StandardCharsets.UTF_8), budget);
    }

    /** Reads a property file, checks that it failed and was read whole, and returns its diagnostics. */
    private List<String> failedProperty(InputStream input, Budget budget) throws IOException {
        try (PropertyFile file = property(input, budget)) {
            assertFalse(file.parsed());
            assertEquals(List.of(), file.checks());
            assertNotNull(file.sha256());
            assertEquals(0, input.available(), "the whole file is read");
        }
        assertEquals(0, budget.accountedMemory());
        return List.copyOf(found);
    }

    private List<String> failedProperty(String text, Budget budget) throws IOException {
        return failedProperty(input(text), budget);
    }

    /** Reads a property file that parses and returns its diagnostics. */
    private List<String> parsedProperty(InputStream input) throws IOException {
        Budget budget = Budget.unlimited();
        try (PropertyFile file = property(input, budget)) {
            assertTrue(file.parsed(), found::toString);
        }
        assertEquals(0, budget.accountedMemory());
        return List.copyOf(found);
    }

    /** Returns the SHA-256 digest of {@code bytes} in lower-case hexadecimal. */
    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static InputStream input(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    /** An input that gives one byte per read. */
    private static InputStream shortReads(byte[] bytes) {
        return new ByteArrayInputStream(bytes) {
            @Override
            public synchronized int read(byte[] b, int off, int len) {
                return super.read(b, off, Math.min(len, 1));
            }
        };
    }

    /** A read that may throw an I/O error. */
    private interface Read {
        List<String> read() throws IOException;
    }

    /**
     * Runs a read under the time limit of one second and checks that it also took less than one
     * second of wall time: a conversion of a long number has no poll, so the limit alone would not
     * show it.
     */
    private static List<String> withinOneSecond(Read read) throws IOException {
        long start = System.nanoTime();
        List<String> diagnostics = read.read();
        long elapsed = System.nanoTime() - start;
        assertTrue(elapsed < 1_000_000_000L, "took " + elapsed + " ns");
        return diagnostics;
    }

    @Test
    void aMillionDigitsEndTheFileWithinOneSecond() throws IOException {
        assertEquals(List.of("1:44 E-CTM-NUMBER" + MESSAGE + "1000000"), withinOneSecond(() -> failedModel(
                "dtg M { events a; state q; edge q -> q [1, " + MILLION + "]; init q; }", oneSecond())));
        assertEquals(List.of("1:21 E-CTP-NUMBER" + MESSAGE + "2000000"), withinOneSecond(() -> failedProperty(
                "check C { sd(a,b,0, " + "7".repeat(2_000_000) + "); }", oneSecond())));
        assertEquals(List.of("1:20 E-CTP-NUMBER" + MESSAGE + "1000000"), withinOneSecond(() -> failedProperty(
                "check C { sd(a,b,0," + MILLION + "); }", oneSecond())));
        assertEquals(List.of("1:25 E-CTM-NUMBER" + MESSAGE + "1000000"), withinOneSecond(() -> failedModel(
                "dtg M { events a; props Left@" + MILLION + "; state q; init q; }", oneSecond())));
        assertEquals(List.of("1:24 E-CTP-NUMBER" + MESSAGE + "1000000"), withinOneSecond(() -> failedProperty(
                "check C { clauseI(a,b; Left@" + MILLION + "); }", oneSecond())));
    }

    @Test
    void theLimitIsOneThousandDigitsEveryDigitCounted() throws IOException {
        Member.Sd sd;
        try (PropertyFile file = property(input("check C { sd(a,b,0," + D1000 + "); }"), Budget.unlimited())) {
            assertEquals(List.of(), found);
            var formula = file.checks().get(0).check().formula();
            sd = (Member.Sd) formula.atom(formula.root());
        }
        assertEquals(Ext.of(BigInteger.TEN.pow(1000).subtract(BigInteger.ONE)), sd.upper().value());
        assertEquals(List.of("1:20 E-CTP-NUMBER" + MESSAGE + "1001"),
                failedProperty("check C { sd(a,b,0," + D1001 + "); }", Budget.unlimited()));
        assertEquals(List.of("1:20 E-CTP-NUMBER" + MESSAGE + "1001"),
                failedProperty("check C { sd(a,b,0,0" + "0".repeat(1000) + "); }", Budget.unlimited()));
        assertEquals(List.of("1:18 E-CTP-NUMBER" + MESSAGE + "1001"),
                failedProperty("check C { sd(a,b,-" + D1001 + ",1); }", Budget.unlimited()));
    }

    @Test
    void theModelParserChecksBoundsAndLocations() throws IOException {
        assertEquals(List.of("1:44 E-CTM-NUMBER" + MESSAGE + "1001"), failedModel(
                "dtg M { events a; state q; edge q -> q [1, " + D1001 + "]; init q; }", Budget.unlimited()));
        assertEquals(List.of("1:25 E-CTM-NUMBER" + MESSAGE + "1001"), failedModel(
                "dtg M { events a; props Left@" + D1001 + "; state q; init q; }", Budget.unlimited()));
        assertEquals(List.of("1:28 E-CTM-NUMBER" + MESSAGE + "1001"), failedModel(
                "dtg M { events a; state q {Left@" + D1001 + "}; init q; }", Budget.unlimited()));
    }

    @Test
    void thePropertyParserChecksLocationAtoms() throws IOException {
        assertEquals(List.of("1:24 E-CTP-NUMBER" + MESSAGE + "1001"),
                failedProperty("check C { clauseI(a,b; Left@" + D1001 + "); }", Budget.unlimited()));
        assertTrue(parsedProperty(input("check C { clauseI(a,b; Left@" + D1000 + "); }")).stream()
                .noneMatch(d -> d.contains("E-CTP-NUMBER") || d.contains("E-CTP-SYNTAX")), found::toString);
    }

    /**
     * Reads a property file that fails and returns the reservations that the property parser
     * itself made, each as its site and amount.
     */
    private List<String> parserCharges(String text) throws IOException {
        MemoryFaults recording = MemoryFaults.recording();
        failedProperty(text, recording.budget());
        return recording.requests().stream().filter(request -> request.site().startsWith("CtpParser."))
                .map(request -> request.site() + " " + request.bytes()).toList();
    }

    @Test
    void aNumberTooLongIsRefusedBeforeItsValueIsCharged() throws IOException {
        // The parser charges for a number too long exactly what it charges before a syntax error
        // at the same place: nothing for the value.
        List<String> syntax = parserCharges("check C { sd(a,b,0,x); }");
        assertFalse(syntax.isEmpty());
        assertEquals(syntax, parserCharges("check C { sd(a,b,0," + D1001 + "); }"));
        List<String> atom = parserCharges("check C { clauseI(a,b; ,); }");
        assertFalse(atom.isEmpty());
        assertEquals(atom, parserCharges("check C { clauseI(a,b; Left@" + D1001 + "); }"));
    }

    @Test
    void aReaderKeepsAtMostTheFirstDigitsOfAMillionDigitNumber() throws IOException {
        MemoryFaults recording = MemoryFaults.recording();
        assertEquals(List.of("1:20 E-CTP-NUMBER" + MESSAGE + "1000000"),
                failedProperty("check C { sd(a,b,0," + MILLION + "); }", recording.budget()));
        List<MemoryFaults.Request> tokens = recording.requests().stream()
                .filter(request -> request.site().startsWith("Tokenizer."))
                .toList();
        assertFalse(tokens.isEmpty());
        for (MemoryFaults.Request request : tokens) {
            assertTrue(request.bytes() <= 2 * 1024, "a charge of the token buffer: " + request);
        }
        // The read failed and was cleaned up: failedProperty has checked that nothing stays.
        assertEquals(0, recording.budget().accountedMemory());
    }

    @Test
    void theGrammarJudgesANumberWhereNoneIsAdmitted() throws IOException {
        List<String> name = failedProperty("check C { sd(" + D1001 + ",b,0,1); }", Budget.unlimited());
        assertEquals(List.of("1:14 E-CTP-SYNTAX expected a name, found '" + "9".repeat(32) + "...'"), name);
        List<String> malformed = failedProperty("check C { sd(a,b,0," + D1001 + "x); }", Budget.unlimited());
        assertEquals(List.of("1:20 E-CTP-SYNTAX expected 'inf', a negative integer or a number, found '"
                + "9".repeat(32) + "...'"), malformed);
    }

    @Test
    void anUnavailableDeclarationTakesNoNumber() throws IOException {
        Budget budget = Budget.unlimited();
        try (ModelFile file = model(input("rdtg N { events a; clocks x; automaton A { location l inv x <= "
                + D1001 + "; init l; } }"), budget)) {
            assertTrue(file.parsed());
        }
        assertEquals(1, found.size(), found::toString);
        assertTrue(found.get(0).startsWith("1:1 E-FEATURE-UNAVAILABLE "), found.get(0));
        assertEquals(0, budget.accountedMemory());
        assertEquals(List.of("1:67 E-CTM-NUMBER" + MESSAGE + "1001"), failedModel("network N { events a; clocks x; "
                + "automaton A { location l inv x <= " + D1001 + "; init l; } }", budget), "a network is read");
    }

    @Test
    void aNumberAcrossARefillIsCountedWhole() throws IOException {
        // The first digit is at byte offset 65536 - 500: 500 digits before the refill.
        String first = "//" + "x".repeat(65536 - 500 - 19 - 1 - 2) + "\n";
        for (boolean shortReads : new boolean[] {false, true}) {
            byte[] fits = (first + "check C { sd(a,b,0," + D1000 + "); }").getBytes(StandardCharsets.UTF_8);
            assertEquals(65536 - 500, (first + "check C { sd(a,b,0,").length());
            Member.Sd sd;
            Budget budget = Budget.unlimited();
            try (PropertyFile file = property(shortReads ? shortReads(fits) : new ByteArrayInputStream(fits),
                    budget)) {
                assertEquals(List.of(), found);
                var formula = file.checks().get(0).check().formula();
                sd = (Member.Sd) formula.atom(formula.root());
            }
            assertEquals(0, budget.accountedMemory());
            assertEquals(Ext.of(BigInteger.TEN.pow(1000).subtract(BigInteger.ONE)), sd.upper().value(),
                    "the value across the refill is exact");
            byte[] over = (first + "check C { sd(a,b,0," + D1001 + "); }").getBytes(StandardCharsets.UTF_8);
            assertEquals(List.of("2:20 E-CTP-NUMBER" + MESSAGE + "1001"), failedProperty(
                    shortReads ? shortReads(over) : new ByteArrayInputStream(over), Budget.unlimited()));
        }
    }

    @Test
    void theNumberErrorDropsPendingChecksAndReadsTheRest() throws IOException {
        assertEquals(List.of("1:63 E-CTM-NUMBER" + MESSAGE + "1001"), failedModel(
                "dtg M { events a; state q; edge q -> q [3,2]; edge q -> q [1, " + D1001 + "]; init q; }",
                Budget.unlimited()));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.writeBytes(("dtg M { events a; state q; edge q -> q [1, " + D1001 + "]; init q; }\n// ")
                .getBytes(StandardCharsets.UTF_8));
        bytes.write(0xFF);
        assertEquals(List.of("1:44 E-CTM-NUMBER" + MESSAGE + "1001"),
                failedModel(bytes.toByteArray(), Budget.unlimited()));
        assertEquals(List.of("1:55 E-CTP-NUMBER" + MESSAGE + "1001"), failedProperty(
                "check C on M { sd(a,a,0,1); } check D on M { sd(a,b,0," + D1001 + "); }", Budget.unlimited()));
    }
}
