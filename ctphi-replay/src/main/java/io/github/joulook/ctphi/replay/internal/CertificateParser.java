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

package io.github.joulook.ctphi.replay.internal;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.replay.api.WitnessKind;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The parser of certificate files. It goes through the file once, from left to right, and wants one
 * thing at each place; the first place where it is not there gives the only error of the file. A word
 * is judged when it was read whole: first its form, then its size, then what the earlier lines
 * require of it.
 *
 * <p>Everything kept is reserved before it is made. Confined to one thread.
 */
public final class CertificateParser {

    /** The most digits of a duration or an exponent. */
    public static final int MAX_DIGITS = 1001;

    private static final String NUMBER = "E-CTC-NUMBER";
    private static final String STRUCTURE = "E-CTC-STRUCTURE";

    private static final String FAMILY = "ctphi-certificate-";
    private static final String FIRST_LINE = FAMILY + "1";
    private static final int DIGEST_LENGTH = 64;
    private static final String DIGEST = "a digest of 64 lower-case hexadecimal digits";
    private static final String COUNT = "a positive number without leading zeros";
    private static final String INDEX = "a number without leading zeros";

    /** The characters that a word may consist of. */
    @FunctionalInterface
    private interface Characters {
        boolean allows(char c);
    }

    private final CertificateWords words;
    private final Budget.Meter meter;
    private final Reservation storage;

    private final List<String> modelDigests = new ArrayList<>();
    private Map<String, Integer> stateNames;

    private int nodeCount;
    private byte[] forms;
    private int[] first;
    private int[] second;
    private int[] third;
    private int numberCount;
    private BigInteger[] numbers;
    private int partCount;
    private int[] parts;

    private CertificateParser(CertificateWords words, Reservation storage) {
        this.words = words;
        this.meter = words.meter();
        this.storage = storage;
    }

    /**
     * What the reading of a file gives.
     *
     * @param certificate the content, or null if the file has an error
     * @param sha256 the digest of all bytes of the file
     */
    public record Result(Certificate certificate, String sha256) {
    }

    /**
     * Reads a certificate file to its end. An error goes to the sink; the rest of the file is then
     * read for its digest only.
     *
     * @param input the bytes of the file; the caller closes it
     * @param file the name of the file in the diagnostic
     * @param budget the budget of the read
     * @param sink takes the diagnostic
     * @param storage the reservation of the caller, which gets the bytes of the content
     * @return the content, if the file has no error, and the digest
     * @throws IOException if the input cannot be read
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if a limit of the budget is reached, or the sink cannot keep the
     *     diagnostic
     */
    public static Result read(InputStream input, String file, Budget budget, DiagnosticSink sink,
            Reservation storage) throws IOException {
        CertificateWords words = new CertificateWords(input, budget);
        try {
            Certificate certificate = null;
            CertificateError error = null;
            Reservation kept = budget.reserve(0);
            try {
                certificate = new CertificateParser(words, kept).parse();
                kept.moveTo(storage, kept.accountedBytes());
            } catch (CertificateError e) {
                error = e;
            } finally {
                kept.close();
            }
            if (error != null) {
                sink.report(error.position().error(error.code(), file, error.getMessage()));
                words.skipRest();
            }
            return new Result(certificate, words.sha256());
        } finally {
            words.close();
        }
    }

    // ------------------------------------------------------------------ the lines

    private Certificate parse() throws IOException, CertificateError {
        firstLine();
        keyword("tool", "'tool'");
        word("a version", c -> isNameCharacter(c) || c == '.' || c == '+' || c == '-');
        words.lineEnd();

        keyword("model", "'model'");
        do {
            storage.add(Sizes.SLOT);
            modelDigests.add(digest());
            words.next("'model' or 'property'");
        } while (words.is("model"));
        require("property", "'model' or 'property'");
        String propertyDigest = digest();

        keyword("check", "'check'");
        name("a name");
        String check = text();
        words.lineEnd();
        keyword("job", "'job'");
        word("a job name", c -> isNameCharacter(c) || c == '.' || c == '-');
        String job = text();
        words.lineEnd();
        keyword("witness", "'witness'");
        WitnessKind witness = witness();
        words.lineEnd();

        makeTables();
        keyword("start", "'start'");
        int start = stateName();
        words.lineEnd();

        keyword("node", "'node'");
        do {
            node();
            words.lineEnd();
            words.next("'node' or 'part'");
        } while (words.is("node"));
        require("part", "'node' or 'part'");
        do {
            part();
            words.lineEnd();
            words.next("'part' or 'trigger'");
        } while (words.is("part"));
        require("trigger", "'part' or 'trigger'");
        Certificate.Path path = positions();
        keyword("end", "'end'");
        words.lineEnd();
        words.fileEnd();
        return new Certificate(modelDigests, propertyDigest, check, job, witness, stateNames, start, path);
    }

    private void firstLine() throws IOException, CertificateError {
        String what = "'" + FIRST_LINE + "'";
        words.next(what);
        if (!words.is(FIRST_LINE)) {
            if (words.startsWith(FAMILY) && isNumber(FAMILY.length()) && words.charAt(FAMILY.length()) != '0') {
                int end = Math.min(words.length(), FAMILY.length() + Texts.LENGTH + 1);
                throw words.atWord("E-CTC-VERSION", "certificate version "
                        + Texts.cut(words.text(FAMILY.length(), end)) + " is not supported");
            }
            throw words.notAWordFor(what);
        }
        words.lineEnd();
    }

    private String digest() throws IOException, CertificateError {
        words.space();
        words.next(DIGEST);
        if (words.length() != DIGEST_LENGTH || !consistsOf(c -> isDigit(c) || c >= 'a' && c <= 'f')) {
            throw words.notAWordFor(DIGEST);
        }
        String digest = text();
        words.lineEnd();
        return digest;
    }

    private WitnessKind witness() throws IOException, CertificateError {
        words.space();
        words.next("a witness kind");
        for (WitnessKind kind : WitnessKind.values()) {
            if (words.is(kind.publicName())) {
                return kind;
            }
        }
        throw words.notAWordFor("a witness kind");
    }

    /** Reads the rest of a line {@code node}, up to its last word. */
    private void node() throws IOException, CertificateError {
        words.space();
        if (count() != nodeCount + 1) {
            throw words.atWord(STRUCTURE, "node numbers count from 1 without gaps");
        }
        words.space();
        String what = "'step', 'cat' or 'pow'";
        words.next(what);
        if (words.is("step")) {
            int state = stateName();
            words.space();
            int edge = count();
            words.space();
            addNode(Certificate.STEP, state, edge, number());
        } else if (words.is("cat")) {
            words.space();
            int before = earlierNode();
            words.space();
            addNode(Certificate.CAT, before, earlierNode(), 0);
        } else if (words.is("pow")) {
            words.space();
            int repeated = earlierNode();
            words.space();
            int exponent = number();
            if (numbers[exponent].signum() == 0) {
                throw words.atWord(STRUCTURE, "a node is repeated at least once");
            }
            addNode(Certificate.POW, repeated, exponent, 0);
        } else {
            throw words.notAWordFor(what);
        }
    }

    /** Reads the rest of a line {@code part}, up to its last word. */
    private void part() throws IOException, CertificateError {
        words.space();
        int node = earlierNode();
        if (partCount == parts.length) {
            parts = grown(parts);
        }
        parts[partCount++] = node;
    }

    /** Reads from the word after {@code trigger} to the end of the line {@code loop}. */
    private Certificate.Path positions() throws IOException, CertificateError {
        words.space();
        int trigger = index();
        words.lineEnd();
        keyword("decided", "'decided'");
        words.space();
        int decided = index();
        String order = "the positions must be in the order trigger, decided, loop, and the loop must not be empty";
        // Judged only when all three are known.
        CertificateError early = trigger > decided ? words.atWord(STRUCTURE, order) : null;
        words.lineEnd();
        keyword("loop", "'loop'");
        words.space();
        int loop = index();
        if (early != null) {
            throw early;
        }
        if (decided > loop || loop >= partCount) {
            throw words.atWord(STRUCTURE, order);
        }
        words.lineEnd();
        return new Certificate.Path(nodeCount, forms, first, second, third, numbers, partCount, parts, trigger,
                decided, loop);
    }

    // ------------------------------------------------------------------ the words

    /** Reads the first word of a line, which must be {@code keyword}. */
    private void keyword(String keyword, String what) throws IOException, CertificateError {
        words.next(what);
        require(keyword, what);
    }

    /** Checks that the current word is {@code keyword}. */
    private void require(String keyword, String what) throws CertificateError {
        if (!words.is(keyword)) {
            throw words.notAWordFor(what);
        }
    }

    /** Reads a space and a word of the given characters. */
    private void word(String what, Characters characters) throws IOException, CertificateError {
        words.space();
        words.next(what);
        if (!consistsOf(characters)) {
            throw words.notAWordFor(what);
        }
    }

    /** Reads a space and a name. */
    private void name(String what) throws IOException, CertificateError {
        word(what, CertificateParser::isNameCharacter);
        if (isDigit(words.charAt(0))) {
            throw words.notAWordFor(what);
        }
    }

    /** Reads a space and the name of a state, and returns the index of the name. */
    private int stateName() throws IOException, CertificateError {
        name("a name");
        long bytes = Sizes.string(words.length()) + Sizes.MAP_ENTRY;
        storage.add(bytes);
        meter.add(words.length());
        String name = words.text(0, words.length());
        Integer known = stateNames.putIfAbsent(name, stateNames.size());
        if (known == null) {
            return stateNames.size() - 1;
        }
        storage.remove(bytes);
        return known;
    }

    /** Reads a duration or an exponent, keeps it and returns its index. */
    private int number() throws IOException, CertificateError {
        words.next(INDEX);
        if (!isNumber(0)) {
            throw words.notAWordFor(INDEX);
        }
        if (words.length() > MAX_DIGITS) {
            throw words.atWord(NUMBER, "a number may have at most " + MAX_DIGITS + " digits; this one has "
                    + words.length());
        }
        if (numberCount == numbers.length) {
            int capacity = Sizes.grown(numberCount);
            storage.add(Sizes.ARRAY + Sizes.SLOT * capacity);
            meter.add(numberCount);
            numbers = Arrays.copyOf(numbers, capacity);
            storage.remove(Sizes.ARRAY + Sizes.SLOT * numberCount);
        }
        storage.add(Sizes.number(4L * words.length()));
        numbers[numberCount] = new BigInteger(words.text(0, words.length()));
        return numberCount++;
    }

    /** Reads the number of a node that stands in an earlier line. */
    private int earlierNode() throws IOException, CertificateError {
        int node = count();
        if (node > nodeCount) {
            throw words.atWord(STRUCTURE, "node " + node + " is not declared before this line");
        }
        return node;
    }

    private int count() throws IOException, CertificateError {
        words.next(COUNT);
        if (!isNumber(0) || words.charAt(0) == '0') {
            throw words.notAWordFor(COUNT);
        }
        return intValue();
    }

    private int index() throws IOException, CertificateError {
        words.next(INDEX);
        if (!isNumber(0)) {
            throw words.notAWordFor(INDEX);
        }
        return intValue();
    }

    /** Returns the value of the current word, a number, if it is not too large. */
    private int intValue() throws CertificateError {
        long value = 0;
        for (int i = 0; i < words.length() && value <= Integer.MAX_VALUE; i++) {
            value = 10 * value + (words.charAt(i) - '0');
        }
        if (value > Integer.MAX_VALUE) {
            throw words.atWord(NUMBER, "this number may be at most " + Integer.MAX_VALUE);
        }
        return (int) value;
    }

    /** Returns the current word as a string that is kept. */
    private String text() {
        storage.add(Sizes.string(words.length()));
        meter.add(words.length());
        return words.text(0, words.length());
    }

    /** Tells whether the current word from {@code from} on is a number without leading zeros. */
    private boolean isNumber(int from) {
        int length = words.length() - from;
        if (length == 0 || length > 1 && words.charAt(from) == '0') {
            return false;
        }
        for (int i = from; i < words.length(); i++) {
            meter.tick();
            if (!isDigit(words.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private boolean consistsOf(Characters characters) {
        for (int i = 0; i < words.length(); i++) {
            meter.tick();
            if (!characters.allows(words.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isNameCharacter(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_' || isDigit(c);
    }

    // ------------------------------------------------------------------ the tables

    private void makeTables() {
        int capacity = Sizes.FIRST_CAPACITY;
        storage.add(Sizes.MAP + (Sizes.ARRAY + capacity) + 4 * (Sizes.ARRAY + 4L * capacity)
                + (Sizes.ARRAY + Sizes.SLOT * capacity));
        stateNames = new HashMap<>();
        forms = new byte[capacity];
        first = new int[capacity];
        second = new int[capacity];
        third = new int[capacity];
        parts = new int[capacity];
        numbers = new BigInteger[capacity];
    }

    private void addNode(byte form, int a, int b, int c) {
        if (nodeCount == forms.length) {
            int capacity = Sizes.grown(nodeCount);
            storage.add(Sizes.ARRAY + capacity);
            meter.add(nodeCount);
            forms = Arrays.copyOf(forms, capacity);
            storage.remove(Sizes.ARRAY + nodeCount);
            first = grown(first);
            second = grown(second);
            third = grown(third);
        }
        forms[nodeCount] = form;
        first[nodeCount] = a;
        second[nodeCount] = b;
        third[nodeCount] = c;
        nodeCount++;
    }

    /** Returns a longer copy of a full array. */
    private int[] grown(int[] array) {
        int capacity = Sizes.grown(array.length);
        storage.add(Sizes.ARRAY + 4L * capacity);
        meter.add(array.length);
        int[] copy = Arrays.copyOf(array, capacity);
        storage.remove(Sizes.ARRAY + 4L * array.length);
        return copy;
    }
}
