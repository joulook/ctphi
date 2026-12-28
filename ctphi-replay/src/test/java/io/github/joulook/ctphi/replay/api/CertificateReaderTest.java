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

package io.github.joulook.ctphi.replay.api;

import static io.github.joulook.ctphi.replay.api.CertificateText.EXAMPLE;
import static io.github.joulook.ctphi.replay.api.CertificateText.LINES;
import static io.github.joulook.ctphi.replay.api.CertificateText.MODEL_DIGEST;
import static io.github.joulook.ctphi.replay.api.CertificateText.PROPERTY_DIGEST;
import static io.github.joulook.ctphi.replay.api.CertificateText.bytes;
import static io.github.joulook.ctphi.replay.api.CertificateText.outcome;
import static io.github.joulook.ctphi.replay.api.CertificateText.read;
import static io.github.joulook.ctphi.replay.api.CertificateText.text;
import static io.github.joulook.ctphi.replay.api.CertificateText.with;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.management.ThreadMXBean;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the certificate reader. The expected codes, places and texts are derived by hand from the
 * grammar and the rules of the format.
 */
class CertificateReaderTest {

    private static final String SYNTAX = "E-CTC-SYNTAX ";
    private static final String NUMBER = "E-CTC-NUMBER ";
    private static final String STRUCTURE = "E-CTC-STRUCTURE ";
    private static final String GAP = " node numbers count from 1 without gaps";
    private static final String ORDER =
            " the positions must be in the order trigger, decided, loop, and the loop must not be empty";
    private static final String LARGE = " this number may be at most 2147483647";
    private static final String COUNT = " expected a positive number without leading zeros, found ";
    private static final String INDEX = " expected a number without leading zeros, found ";

    @TempDir
    Path directory;

    // ------------------------------------------------------------------ what is accepted

    @Test
    void readsTheFieldsOfTheExample() {
        List<Diagnostic> diagnostics = new ArrayList<>();
        try (CertificateFile file = read(EXAMPLE, diagnostics)) {
            assertEquals(List.of(), diagnostics);
            assertTrue(file.parsed());
            assertEquals("t.ctc", file.file());
            assertEquals(List.of(MODEL_DIGEST), file.modelDigests());
            assertThrows(UnsupportedOperationException.class, () -> file.modelDigests().add("x"));
            assertEquals(PROPERTY_DIGEST, file.propertyDigest());
            assertEquals("c1", file.check());
            assertEquals("c1.1", file.job());
            assertEquals(WitnessKind.TARGET_TOO_LATE, file.witness());
            assertEquals(sha256(EXAMPLE), file.sha256());
        }
    }

    @Test
    void readsEveryProduction() {
        String text = text(List.of("ctphi-certificate-1", "tool 1.2+b_X-7", "model " + PROPERTY_DIGEST,
                "model " + MODEL_DIGEST, "property " + MODEL_DIGEST, "check _C9", "job a-B_9.x", "witness no-pending-target",
                "start Q_1", "node 1 step _s 12 0", "node 2 step Q_1 3 100", "node 3 cat 2 1", "node 4 pow 3 77",
                "node 5 cat 3 3", "part 4", "part 1", "trigger 0", "decided 0", "loop 1", "end"));
        List<Diagnostic> diagnostics = new ArrayList<>();
        try (CertificateFile file = read(text, diagnostics)) {
            assertEquals(List.of(), diagnostics);
            assertEquals(List.of(PROPERTY_DIGEST, MODEL_DIGEST), file.modelDigests());
            assertEquals(MODEL_DIGEST, file.propertyDigest());
            assertEquals("_C9", file.check());
            assertEquals("a-B_9.x", file.job());
            assertEquals(WitnessKind.NO_PENDING_TARGET, file.witness());
        }
    }

    @Test
    void readsEveryWitnessKindByItsName() {
        List<String> names = List.of("simultaneous-occurrences", "source-before-target", "target-before-source",
                "target-too-early", "target-too-late", "target-missing", "source-too-early", "source-too-late",
                "source-missing", "condition-violated", "no-pending-target", "violation-at-trigger",
                "left-fails-before-target", "target-condition-fails", "target-outside-window", "target-never-occurs",
                "candidate-inside-window");
        List<String> read = new ArrayList<>();
        for (String name : names) {
            try (CertificateFile file = read(with(7, "witness " + name), new ArrayList<>())) {
                assertEquals(name, file.witness().publicName());
                read.add(file.witness().name().toLowerCase().replace('_', '-'));
            }
        }
        assertEquals(names, read);
        assertEquals(17, WitnessKind.values().length);
        assertEquals(SYNTAX + "7:9 expected a witness kind, found 'target-too'", outcome(with(7, "witness target-too")));
    }

    @Test
    void refusesTheContentOfAFileThatWasNotParsed() {
        try (CertificateFile file = read("", new ArrayList<>())) {
            assertFalse(file.parsed());
            assertThrows(IllegalStateException.class, file::modelDigests);
            assertThrows(IllegalStateException.class, file::propertyDigest);
            assertThrows(IllegalStateException.class, file::check);
            assertThrows(IllegalStateException.class, file::job);
            assertThrows(IllegalStateException.class, file::witness);
        }
    }

    // ------------------------------------------------------------------ lines missing, doubled, exchanged

    /** The place of an outcome: its code and position, or {@code accepted}. */
    private static String place(String outcome) {
        String[] words = outcome.split(" ", 3);
        return words.length < 2 ? outcome : words[0].substring("E-CTC-".length()) + " " + words[1];
    }

    @Test
    void refusesALineMissingDoubledOrExchangedWithTheNext() {
        // Per line of the example: the line missing; written twice; exchanged with the next.
        String[][] expected = {
            {"SYNTAX 1:1", "SYNTAX 2:1", "SYNTAX 1:1"},
            {"SYNTAX 2:1", "SYNTAX 3:1", "SYNTAX 2:1"},
            {"SYNTAX 3:1", "accepted", "SYNTAX 3:1"},
            {"SYNTAX 4:1", "SYNTAX 5:1", "SYNTAX 4:1"},
            {"SYNTAX 5:1", "SYNTAX 6:1", "SYNTAX 5:1"},
            {"SYNTAX 6:1", "SYNTAX 7:1", "SYNTAX 6:1"},
            {"SYNTAX 7:1", "SYNTAX 8:1", "SYNTAX 7:1"},
            {"SYNTAX 8:1", "SYNTAX 9:1", "SYNTAX 8:1"},
            {"STRUCTURE 9:6", "STRUCTURE 10:6", "STRUCTURE 9:6"},
            {"STRUCTURE 10:6", "STRUCTURE 11:6", "STRUCTURE 10:6"},
            {"STRUCTURE 12:6", "STRUCTURE 12:6", "SYNTAX 12:1"},
            {"STRUCTURE 16:6", "accepted", "accepted"},
            {"STRUCTURE 16:6", "accepted", "accepted"},
            {"STRUCTURE 16:6", "accepted", "SYNTAX 15:1"},
            {"SYNTAX 15:1", "SYNTAX 16:1", "SYNTAX 15:1"},
            {"SYNTAX 16:1", "SYNTAX 17:1", "SYNTAX 16:1"},
            {"SYNTAX 17:1", "SYNTAX 18:1", "SYNTAX 17:1"},
            {"SYNTAX 18:1", "SYNTAX 19:1", null}};
        for (int i = 0; i < LINES.size(); i++) {
            List<String> missing = new ArrayList<>(LINES);
            missing.remove(i);
            assertEquals(expected[i][0], place(outcome(text(missing))), "line " + (i + 1) + " missing");
            List<String> twice = new ArrayList<>(LINES);
            twice.add(i, LINES.get(i));
            assertEquals(expected[i][1], place(outcome(text(twice))), "line " + (i + 1) + " twice");
            if (i + 1 < LINES.size()) {
                List<String> exchanged = new ArrayList<>(LINES);
                exchanged.set(i, LINES.get(i + 1));
                exchanged.set(i + 1, LINES.get(i));
                assertEquals(expected[i][2], place(outcome(text(exchanged))), "line " + (i + 1) + " exchanged");
            }
        }
    }

    @Test
    void namesWhatIsExpectedAtTheStartOfEveryLine() {
        String[] expected = {"'ctphi-certificate-1'", "'tool'", "'model'", "'model' or 'property'", "'check'", "'job'",
            "'witness'", "'start'", "'node'", "'node' or 'part'", "'node' or 'part'", "'node' or 'part'",
            "'part' or 'trigger'", "'part' or 'trigger'", "'part' or 'trigger'", "'decided'", "'loop'", "'end'"};
        for (int line = 1; line <= LINES.size(); line++) {
            assertEquals(SYNTAX + line + ":1 expected " + expected[line - 1] + ", found 'nothing'",
                    outcome(with(line, "nothing at all")));
        }
        assertEquals(SYNTAX + "19:1 expected end of file, found 'end'", outcome(EXAMPLE + "end\n"));
        assertEquals(SYNTAX + "19:1 expected end of file, found end of line", outcome(EXAMPLE + "\n"));
    }

    // ------------------------------------------------------------------ bytes

    @Test
    void refusesOtherWhiteSpaceAndOtherBytes() {
        assertEquals(SYNTAX + "1:20 expected end of line, found byte 0x0D", outcome(with(1, "ctphi-certificate-1\r")));
        assertEquals(SYNTAX + "10:5 expected a space, found byte 0x09", outcome(with(10, "node\t2 step q1 1 1")));
        assertEquals(SYNTAX + "10:6 expected a positive number without leading zeros, found a space",
                outcome(with(10, "node  2 step q1 1 1")));
        assertEquals(SYNTAX + "10:19 expected end of line, found a space", outcome(with(10, "node 2 step q1 1 1 ")));
        assertEquals(SYNTAX + "10:1 expected 'node' or 'part', found a space",
                outcome(with(10, " node 2 step q1 1 1")));
        assertEquals(SYNTAX + "10:13 expected a name, found byte 0x00", outcome(with(10, "node 2 step \u00001 1 1")));
        assertEquals(SYNTAX + "10:13 expected a name, found byte 0x80", outcome(with(10, "node 2 step \u00801 1 1")));
        assertEquals(SYNTAX + "10:14 expected a space, found byte 0x7F", outcome(with(10, "node 2 step q\u007F 1 1")));
        assertEquals(SYNTAX + "1:1 expected 'ctphi-certificate-1', found byte 0xEF",
                outcome("\u00EF\u00BB\u00BF" + EXAMPLE));
        assertEquals(SYNTAX + "9:1 expected 'node', found end of line",
                outcome(with(8, "start q0\n")));
    }

    @Test
    void refusesEveryPrefix() {
        for (int n = 0; n < EXAMPLE.length(); n++) {
            String prefix = EXAMPLE.substring(0, n);
            List<String> lines = Arrays.asList(prefix.split("\n", -1));
            String last = lines.get(lines.size() - 1);
            int wordAt = last.lastIndexOf(' ') + 1;
            String word = last.substring(wordAt);
            String whole = LINES.get(lines.size() - 1).substring(wordAt).split(" ")[0];
            boolean literal = wordAt == 0 || last.startsWith("model") || last.startsWith("property")
                    || last.startsWith("witness") || last.startsWith("node") && last.split(" ", -1).length == 3;
            boolean unfinished = literal && !word.isEmpty() && !word.equals(whole);
            String expected = SYNTAX + lines.size() + ":" + (unfinished ? wordAt + 1 : last.length() + 1);
            String outcome = outcome(prefix);
            String cut = word.length() > 32 ? word.substring(0, 32) + "..." : word;
            assertTrue(outcome.startsWith(expected + " expected "), n + ": " + outcome + " is not at " + expected);
            assertTrue(outcome.endsWith(unfinished ? ", found '" + cut + "'" : ", found end of file"),
                    n + ": " + outcome);
        }
        assertEquals(SYNTAX + "18:4 expected end of line, found end of file",
                outcome(EXAMPLE.substring(0, EXAMPLE.length() - 1)));
    }

    // ------------------------------------------------------------------ words

    @Test
    void refusesWordsOfAnotherForm() {
        for (String word : List.of("007", "+1", "-1", "1.0", "0x1")) {
            assertEquals(SYNTAX + "10:18" + INDEX + "'" + word + "'", outcome(with(10, "node 2 step q1 1 " + word)));
        }
        String digest = " expected a digest of 64 lower-case hexadecimal digits, found ";
        assertEquals(SYNTAX + "3:7" + digest + "'0123456789ABCDEF0123456789ABCDEF...'",
                outcome(with(3, "model " + MODEL_DIGEST.toUpperCase())));
        assertEquals("SYNTAX 3:7", place(outcome(with(3, "model " + MODEL_DIGEST.substring(1)))));
        assertEquals("SYNTAX 3:7", place(outcome(with(3, "model " + MODEL_DIGEST + "0"))));
        assertEquals("SYNTAX 4:10", place(outcome(with(4, "property " + MODEL_DIGEST + "0"))));
        assertEquals(SYNTAX + "9:6" + COUNT + "'0'", outcome(with(9, "node 0 step q0 1 1")));
        assertEquals(SYNTAX + "9:16" + COUNT + "'0'", outcome(with(9, "node 1 step q0 0 1")));
        assertEquals(SYNTAX + "2:6 expected a version, found '1/2'", outcome(with(2, "tool 1/2")));
        assertEquals(SYNTAX + "5:7 expected a name, found '1c'", outcome(with(5, "check 1c")));
        assertEquals(SYNTAX + "5:7 expected a name, found 'c-1'", outcome(with(5, "check c-1")));
        assertEquals(SYNTAX + "6:5 expected a job name, found 'c+1'", outcome(with(6, "job c+1")));
        assertEquals(SYNTAX + "8:7 expected a name, found 'q.0'", outcome(with(8, "start q.0")));
        assertEquals(SYNTAX + "11:8 expected 'step', 'cat' or 'pow', found 'dog'", outcome(with(11, "node 3 dog 2 5")));
        assertEquals(SYNTAX + "11:14" + INDEX + "'05'", outcome(with(11, "node 3 pow 2 05")));
        assertEquals(SYNTAX + "15:9" + INDEX + "'00'", outcome(with(15, "trigger 00")));
        assertEquals(SYNTAX + "11:15 expected end of line, found a space", outcome(with(11, "node 3 pow 2 5 1")));
    }

    @Test
    void cutsTheWordThatItQuotesAfter32Characters() {
        String word = "x".repeat(31) + "yz";
        assertEquals(SYNTAX + "5:1 expected 'check', found '" + word.substring(0, 32) + "'",
                outcome(with(5, word.substring(0, 32))));
        assertEquals(SYNTAX + "5:1 expected 'check', found '" + word.substring(0, 32) + "...'",
                outcome(with(5, word)));
    }

    @Test
    void limitsTheDigitsOfADurationAndAnExponent() {
        String most = "9".repeat(1001);
        String message = " a number may have at most 1001 digits; this one has 1002";
        assertEquals(1001, CertificateReader.MAX_DIGITS);
        assertEquals("accepted", outcome(with(10, "node 2 step q1 1 " + most)));
        assertEquals("accepted", outcome(with(11, "node 3 pow 2 " + most)));
        assertEquals(NUMBER + "10:18" + message, outcome(with(10, "node 2 step q1 1 9" + most)));
        assertEquals(NUMBER + "11:14" + message, outcome(with(11, "node 3 pow 2 9" + most)));
        assertEquals("SYNTAX 10:18", place(outcome(with(10, "node 2 step q1 1 0" + most))));
        assertEquals("SYNTAX 11:14", place(outcome(with(11, "node 3 pow 2 0" + most))));
    }

    @Test
    void limitsCountsAndPositions() {
        String long1002 = "1" + "0".repeat(1001);
        assertEquals("accepted", outcome(with(9, "node 1 step q0 2147483647 1")));
        assertEquals(NUMBER + "9:16" + LARGE, outcome(with(9, "node 1 step q0 2147483648 1")));
        assertEquals(NUMBER + "11:6" + LARGE, outcome(with(11, "node 99999999999 pow 2 5")));
        assertEquals(STRUCTURE + "17:6" + ORDER, outcome(with(17, "loop 2147483647")));
        assertEquals(NUMBER + "17:6" + LARGE, outcome(with(17, "loop 2147483648")));
        assertEquals(NUMBER + "9:16" + LARGE, outcome(with(9, "node 1 step q0 " + long1002 + " 1")));
        assertEquals(NUMBER + "17:6" + LARGE, outcome(with(17, "loop " + long1002)));
    }

    @Test
    void refusesReferencesAndPositionsOutOfOrder() {
        assertEquals(STRUCTURE + "11:6" + GAP, outcome(with(11, "node 4 pow 2 5")));
        String undeclared = " is not declared before this line";
        assertEquals(STRUCTURE + "11:12 node 3" + undeclared, outcome(with(11, "node 3 cat 3 1")));
        assertEquals(STRUCTURE + "11:14 node 3" + undeclared, outcome(with(11, "node 3 cat 1 3")));
        assertEquals(STRUCTURE + "11:12 node 3" + undeclared, outcome(with(11, "node 3 pow 3 5")));
        assertEquals(STRUCTURE + "13:6 node 4" + undeclared, outcome(with(13, "part 4")));
        assertEquals(STRUCTURE + "11:14 a node is repeated at least once", outcome(with(11, "node 3 pow 2 0")));
        assertEquals(STRUCTURE + "16:9" + ORDER, outcome(with(15, "trigger 3")));
        assertEquals(STRUCTURE + "16:9" + ORDER,
                outcome(with(15, "trigger 3").replace("loop 2\n", "loop 1\n")));
        assertEquals(STRUCTURE + "17:6" + ORDER, outcome(with(16, "decided 3")));
        assertEquals(STRUCTURE + "17:6" + ORDER, outcome(with(17, "loop 3")));
        assertEquals("accepted", outcome(with(16, "decided 0").replace("loop 2\n", "loop 0\n")));
    }

    @Test
    void judgesTheOrderOfThePositionsAtTheLastOfThem() {
        String early = with(15, "trigger 3");
        assertEquals("SYNTAX 17:1", place(outcome(early.replace("loop 2\n", "lop 2\n"))));
        assertEquals("SYNTAX 17:6", place(outcome(early.replace("loop 2\n", "loop 02\n"))));
        assertEquals("NUMBER 17:6", place(outcome(early.replace("loop 2\n", "loop 2147483648\n"))));
        assertEquals("STRUCTURE 16:9", place(outcome(early.replace("loop 2\n", "loop 2 \n"))));
        assertEquals("STRUCTURE 17:6", place(outcome(with(17, "loop 3 "))));
    }

    @Test
    void tellsAnotherVersionFromAnotherFormat() {
        assertEquals("E-CTC-VERSION 1:1 certificate version 2 is not supported",
                outcome(with(1, "ctphi-certificate-2")));
        assertEquals("E-CTC-VERSION 1:1 certificate version 99999999999 is not supported",
                outcome(with(1, "ctphi-certificate-99999999999")));
        assertEquals("E-CTC-VERSION 1:1 certificate version " + "1".repeat(32) + " is not supported",
                outcome(with(1, "ctphi-certificate-" + "1".repeat(32))));
        assertEquals("E-CTC-VERSION 1:1 certificate version " + "1".repeat(32) + "... is not supported",
                outcome(with(1, "ctphi-certificate-" + "1".repeat(33))));
        for (String end : List.of("0", "01", "1x", "")) {
            assertEquals(SYNTAX + "1:1 expected 'ctphi-certificate-1', found 'ctphi-certificate-" + end + "'",
                    outcome(with(1, "ctphi-certificate-" + end)));
        }
    }

    // ------------------------------------------------------------------ the whole file

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes(text)));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void theDigestIsThatOfAllBytesAlsoAfterAnError() {
        String rest = "\u0000 anything \u00FF\n".repeat(20_000);
        for (String text : List.of("", "x", "x\n" + EXAMPLE, "x" + rest, EXAMPLE + rest)) {
            List<Diagnostic> diagnostics = new ArrayList<>();
            Budget budget = Budget.unlimited();
            try (CertificateFile file = read(text, budget, diagnostics)) {
                assertEquals(1, diagnostics.size());
                assertFalse(file.parsed());
                assertEquals(sha256(text), file.sha256());
                assertEquals(280, budget.accountedMemory(), "only the result is kept");
            }
        }
    }

    @Test
    void readsAFileByItsPath() throws IOException {
        Path path = directory.resolve("a.ctc");
        Files.write(path, bytes(EXAMPLE));
        Budget budget = Budget.unlimited();
        List<Diagnostic> diagnostics = new ArrayList<>();
        try (CertificateFile file = CertificateReader.readCtc(path, "given/a.ctc", budget, diagnostics::add)) {
            assertTrue(file.parsed());
            assertEquals("given/a.ctc", file.file());
        }
        Files.write(path, bytes("x"));
        CertificateReader.readCtc(path, "given/a.ctc", budget, diagnostics::add).close();
        assertEquals("given/a.ctc", diagnostics.get(0).file());
        assertThrows(NoSuchFileException.class,
                () -> CertificateReader.readCtc(directory.resolve("none"), "n", budget, diagnostics::add));
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void checksItsArguments() {
        Budget budget = Budget.unlimited();
        InputStream input = new ByteArrayInputStream(new byte[0]);
        assertEquals("path", assertThrows(NullPointerException.class,
                () -> CertificateReader.readCtc((Path) null, null, null, null)).getMessage());
        assertEquals("input", assertThrows(NullPointerException.class,
                () -> CertificateReader.readCtc((InputStream) null, null, null, null)).getMessage());
        assertEquals("file", assertThrows(NullPointerException.class,
                () -> CertificateReader.readCtc(input, null, null, null)).getMessage());
        assertEquals("budget", assertThrows(NullPointerException.class,
                () -> CertificateReader.readCtc(input, "f", null, null)).getMessage());
        assertEquals("sink", assertThrows(NullPointerException.class,
                () -> CertificateReader.readCtc(input, "f", budget, null)).getMessage());
        assertEquals("the file label has 4097 characters; at most 4096 are allowed",
                assertThrows(IllegalArgumentException.class,
                        () -> CertificateReader.readCtc(directory.resolve("none"), "f".repeat(4097), budget,
                                diagnostic -> { })).getMessage());
    }

    @Test
    void acceptsLongNamesAndJobs() {
        String name = "n".repeat(1_000_000);
        String text = with(5, "check " + name).replace("job c1.1", "job " + name).replace("start q0", "start " + name);
        try (CertificateFile file = read(text, new ArrayList<>())) {
            assertEquals(name, file.check());
            assertEquals(name, file.job());
        }
    }

    // ------------------------------------------------------------------ failures and accounting

    /** Gives one byte per read and fails at a read with a given number. */
    private static final class FailingInput extends InputStream {
        private final byte[] content = bytes(EXAMPLE);
        private final int failAt;
        private int reads;

        private FailingInput(int failAt) {
            this.failAt = failAt;
        }

        @Override
        public int read() {
            throw new AssertionError("the reader reads blocks");
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (++reads == failAt) {
                throw new IOException("read " + failAt);
            }
            if (reads > content.length) {
                return -1;
            }
            buffer[offset] = content[reads - 1];
            return 1;
        }

        @Override
        public void close() throws IOException {
            throw new IOException("close");
        }
    }

    @Test
    void aFailingInputLeavesNothingAccounted() throws IOException {
        Budget budget = Budget.unlimited();
        for (int n = 1; n <= EXAMPLE.length() + 1; n++) {
            FailingInput input = new FailingInput(n);
            assertEquals("read " + n, assertThrows(IOException.class,
                    () -> CertificateReader.readCtc(input, "f", budget, diagnostic -> { })).getMessage());
            assertEquals(0, budget.accountedMemory());
        }
        // The caller closes the stream that it gave: this one, whose closing fails, was not closed.
        try (CertificateFile file = CertificateReader.readCtc(new FailingInput(0), "f", budget, diagnostic -> { })) {
            assertTrue(file.parsed());
        }
        assertEquals("close", assertThrows(IOException.class,
                () -> CertificateReader.readAndClose(new FailingInput(0), "f", budget, diagnostic -> { })).getMessage());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aFailingSinkLeavesNothingAccounted() {
        Budget budget = Budget.unlimited();
        IllegalStateException refused = new IllegalStateException("refused");
        assertSame(refused, assertThrows(IllegalStateException.class, () -> CertificateReader.readCtc(
                new ByteArrayInputStream(bytes(with(17, "loop 3"))), "f", budget, diagnostic -> {
                    assertEquals(280 + 16 + 64, budget.accountedMemory(), "the content is given back before the report");
                    throw refused;
                })));
        assertEquals(0, budget.accountedMemory());
    }

    /** A certificate with many nodes, parts, numbers and state names. */
    private static String large(int count) {
        StringBuilder text = new StringBuilder(text(LINES.subList(0, 8)));
        for (int i = 1; i <= count; i++) {
            text.append("node ").append(i).append(" step s").append(i % 40).append(" 1 1\n");
        }
        for (int i = 1; i <= count; i++) {
            text.append("part ").append(i).append('\n');
        }
        return text + text(LINES.subList(14, 18));
    }

    @Test
    void accountsWhatItKeeps() {
        // Result 280. Digests: 168 each, and 8 for the entry of the list. Check and job: 48 each.
        // Map 416, node forms 32, three arrays of nodes and one of parts 80 each, numbers 144.
        // Two state names: 48 + 96 each. Three numbers of one digit: 64 each.
        long expected = 280 + 168 + 8 + 168 + 48 + 48 + 416 + 32 + 4 * 80 + 144 + 2 * 144 + 3 * 64;
        MemoryFaults plan = MemoryFaults.recording();
        CertificateFile example = read(EXAMPLE, plan.budget(), new ArrayList<>());
        assertEquals(expected, example.accountedBytes());
        assertEquals(expected, plan.budget().accountedMemory());
        assertFalse(example.isClosed());
        example.close();
        assertTrue(example.isClosed());
        assertEquals(0, plan.budget().accountedMemory());
        // 100 nodes: capacity 128. State names s0 to s39, each of 48 + 96; 100 numbers.
        expected = 280 + 168 + 8 + 168 + 48 + 48 + 416 + (16 + 128) + 4 * (16 + 4 * 128) + (16 + 8 * 128)
                + 41 * 144 + 100 * 64;
        try (CertificateFile file = read(large(100), new ArrayList<>())) {
            assertEquals(expected, file.accountedBytes());
        }
    }

    @Test
    void everyMemoryRequestCanFail() {
        String longName = with(5, "check " + "n".repeat(300));
        for (String text : List.of(EXAMPLE, large(40), longName, with(17, "loop 3"))) {
            Sweeps.everyRequest(budget -> read(text, budget, new ArrayList<>()).close());
        }
    }

    /**
     * Fails the one request for {@code bytes} bytes, and returns how many bytes the reader allocated on the
     * heap until then.
     */
    private static long allocatedUntilRefused(String text, long bytes) {
        MemoryFaults recording = MemoryFaults.recording();
        read(text, recording.budget(), new ArrayList<>()).close();
        List<MemoryFaults.Request> large = recording.requests().stream().filter(request -> request.bytes() == bytes)
                .toList();
        assertEquals(1, large.size());
        InputStream input = new ByteArrayInputStream(bytes(text));
        MemoryFaults failing = MemoryFaults.failingAt(large.get(0).number());
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long before = threads.getCurrentThreadAllocatedBytes();
        assertThrows(LimitExceeded.class,
                () -> CertificateReader.readCtc(input, "f", failing.budget(), diagnostic -> { }));
        long allocated = threads.getCurrentThreadAllocatedBytes() - before;
        assertEquals(0, failing.budget().accountedMemory());
        return allocated;
    }

    /**
     * What the shorter arrays took, one after the other, is less than the longer one has. If that was made
     * before the refusal, more than its length was allocated.
     *
     * <p>This covers the word and the tables of {@code int} values. The array of the node forms and that of
     * the numbers grow in code of their own, which reserves first too; no test sees the order there.
     */
    @Test
    void makesNoLongerArrayIfItsReservationIsRefused() {
        int length = 1 << 23;
        long word = allocatedUntilRefused(with(5, "check " + "n".repeat(length / 2 + 1)), 16 + length);
        assertTrue(word > length / 2 && word < length + length / 4, "a word: " + word);
        // The table of the parts, with 4 bytes for each.
        int parts = length / 4;
        String many = text(LINES.subList(0, 11)) + "part 2\n".repeat(parts / 2 + 1) + text(LINES.subList(14, 18));
        long table = allocatedUntilRefused(many, 16 + 4L * parts);
        assertTrue(table > length / 2 && table < length + length / 4, "a table: " + table);
    }

    @Test
    void requestsTheFullLengthOfEachLongerArray() {
        MemoryFaults plan = MemoryFaults.recording();
        read(large(40), plan.budget(), new ArrayList<>()).close();
        // From 16 to 32 to 64 elements: node forms, then three arrays of nodes and that of the parts.
        assertEquals(List.of(48L, 80L), plan.requests().stream()
                .filter(request -> request.site().equals("CertificateParser.addNode")).map(MemoryFaults.Request::bytes)
                .toList());
        assertEquals(List.of(144L, 144L, 144L, 272L, 272L, 272L, 144L, 272L), plan.requests().stream()
                .filter(request -> request.site().equals("CertificateParser.grown")).map(MemoryFaults.Request::bytes)
                .toList());
    }

    @Test
    void givesTheShorterWordBackAfterEachGrowth() {
        MemoryFaults plan = MemoryFaults.recording();
        read(with(5, "check " + "n".repeat(300)), plan.budget(), new ArrayList<>()).close();
        // From 64 to 128 to 256 to 512 characters. Between two requests the shorter word is given back.
        List<MemoryFaults.Request> growth = plan.requests().stream()
                .filter(request -> request.site().equals("CertificateWords.grow")).toList();
        assertEquals(List.of(144L, 272L, 528L), growth.stream().map(MemoryFaults.Request::bytes).toList());
        assertEquals(144 - 80, plan.accountedBefore(growth.get(1)) - plan.accountedBefore(growth.get(0)));
        assertEquals(272 - 144, plan.accountedBefore(growth.get(2)) - plan.accountedBefore(growth.get(1)));
    }

    private static long polls(String text) {
        return Sweeps.polls(budget -> read(text, budget, new ArrayList<>()).close());
    }

    @Test
    void countsItsWork() {
        // A number: a unit for each of its 1001 digits.
        StringBuilder text = new StringBuilder(text(LINES.subList(0, 8)));
        for (int i = 1; i <= 100; i++) {
            text.append("node ").append(i).append(" step q 1 ").append("1".repeat(1001)).append('\n');
        }
        assertTrue(polls(text + "part 1\n" + text(LINES.subList(14, 18)).replace('2', '0')) >= 97);
        // The digest of a model: a unit for each of its 64 characters, and again when it is kept.
        String models = ("model " + MODEL_DIGEST + "\n").repeat(2000);
        long polls = polls(text(LINES.subList(0, 2)) + models + text(LINES.subList(3, 18)));
        assertTrue(polls >= 200, "digests: " + polls);
        // The name of a state in the same way; at 600 characters, only both together reach a poll.
        String name = "s".repeat(600);
        text = new StringBuilder(text(LINES.subList(0, 8)));
        for (int i = 1; i <= 200; i++) {
            text.append("node ").append(i).append(" step ").append(name).append(" 1 1\n");
        }
        polls = polls(text + "part 1\n" + text(LINES.subList(14, 18)).replace('2', '0'));
        assertTrue(polls >= 200, "names: " + polls);
        // A word of 70,000 characters: two blocks of the file, the 7 copies from 1024 characters on, 68 for its
        // characters and one for the text kept, besides the first.
        polls = polls(with(5, "check " + "n".repeat(70_000)));
        assertTrue(polls >= 1 + 2 + 7 + 68, "a long word: " + polls);
        // 5000 nodes: twelve units or more for the words of a node and four for those of a part from the 1000th
        // on, and in the six tables one poll for each copy of 1024, 2048 and 4096 elements.
        polls = polls(large(5000));
        assertTrue(polls >= (16 * 4000 / 1024) + 6 * 3 + 12, "tables: " + polls);
    }

    @Test
    void aLimitOrAnInterruptEndsALongFile() {
        String name = "n".repeat(70_000);
        Sweeps.everyPoll(budget -> read(with(5, "check " + name), budget, new ArrayList<>()).close());
        Sweeps.everyPoll(budget -> read(with(10, "node 2 step q1 1 " + "1".repeat(70_000)), budget,
                new ArrayList<>()).close());
        Sweeps.everyPoll(budget -> read(large(3_000), budget, new ArrayList<>()).close());
        Sweeps.everyPoll(budget -> read("x\n" + large(20_000), budget, new ArrayList<>()).close());
    }
}
