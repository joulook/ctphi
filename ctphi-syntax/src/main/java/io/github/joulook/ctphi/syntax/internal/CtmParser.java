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
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgBuilder;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.InvalidDeclaration;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.Position;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.core.api.UnavailableDeclaration;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * The parser of a model file, with the static checks that need that file only.
 *
 * <p>A {@code dtg} is streamed into a {@link DtgBuilder} as it is read: no syntax tree is kept
 * for its states and edges. While it is read, the two maps from its names to their numbers are
 * accounted at {@link Estimates#MAP_ENTRY} bytes per entry and {@link Estimates#TABLE_ALLOWANCE}
 * once per map, and the line of each declared name and the slots of the name arrays at 8 bytes;
 * all are released at the end of the declaration. The map of the declaration names of the file
 * is accounted in the same way until the file is read. The state
 * names stay, accounted by {@link DtgDeclaration#stateNameBytes}, in the declaration. A
 * {@code network} is read by a {@link NetworkReader}, which has its own checks and accounting. An
 * {@code rdtg} declaration is refused at its keyword as not implemented in this build; its name is
 * kept and its body skipped to the matching brace.
 *
 * <p>Static checks, run while the file is parsed: a name declared twice in a dtg (the first one
 * counts), an event that is also a proposition (only that diagnostic), a name used but not
 * declared, an edge interval whose lower bound is above its upper bound, and the name of a
 * declaration of any kind given twice in the file (against its first declaration; the later one is
 * still read and checked). An occurrence of a reserved word gets its diagnostic of reading and no
 * other; as a declaration it still counts.
 *
 * <p>Every item is checked before it goes to the builder. At the first fault of a dtg, whether it
 * has a diagnostic of its own or uses a reserved word that is not declared, the builder is closed
 * and the rest of the declaration is read for its checks and its names only: the declaration is
 * then an {@link InvalidDeclaration}, whose vocabulary is accounted by
 * {@link InvalidDeclaration#vocabularyBytes} per name from the fault on. Nothing faulty is left
 * out of a graph that is kept.
 */
final class CtmParser extends Parser {

    /**
     * Returns the accounted bytes of the object of a declaration: the object, its reservation and
     * its name as a name leaf.
     *
     * @param name the name of the declaration
     * @return the bytes
     */
    static long declarationBytes(Name name) {
        return Estimates.declaration(name.text().length());
    }

    /** The declarations kept, in file order. */
    private final GrowingList<ModelDeclaration> declarations;
    /** The names of the declarations kept, with the line of each. */
    private final Map<String, Long> declarationLines;
    /** Accounts {@link #declarationLines} and the slots of {@link #declarations}. */
    private final Reservation declarationStorage;

    /**
     * Creates the parser.
     *
     * @param input the bytes of the file; the caller closes it
     * @param file the path of the file, as given on the command line
     * @param budget the budget of the read
     * @param sink takes the diagnostics as they become final
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if the deadline has passed or the buffers exceed the memory limit
     */
    CtmParser(InputStream input, String file, Budget budget, DiagnosticSink sink) {
        super(input, file, budget, sink, Messages.CTM_ENCODING, Messages.CTM_SYNTAX, Messages.CTM_NUMBER,
                Messages.CTM_RESERVED);
        Reservation storage = null;
        boolean made = false;
        try {
            storage = budget.reserve(0);
            chargeDeclarationNames(storage, Estimates.TABLE_ALLOWANCE);
            beforeConstruction("parser lists");
            this.declarationLines = new HashMap<>();
            this.declarations = new GrowingList<>(storage, meter);
            this.declarationStorage = storage;
            made = true;
        } finally {
            if (!made) {
                if (storage != null) {
                    storage.close();
                }
                super.close();
            }
        }
    }

    /** Charges the map of the declaration names of the file: its allowance, then each entry. */
    private static void chargeDeclarationNames(Reservation storage, long bytes) {
        storage.add(bytes);
    }

    /** Charges the two name maps of a dtg being read: their allowances, then each entry. */
    private static void chargeNameMaps(Reservation maps, long bytes) {
        maps.add(bytes);
    }

    /**
     * Returns the declarations read, in file order, and gives them up with the accounting of their
     * retained list, reserved in {@code target} before the list is made: the caller closes them.
     *
     * @param target the reservation that takes the accounting of the list
     * @return the declarations
     */
    List<ModelDeclaration> takeDeclarations(Reservation target) {
        // The retained list is reserved and made before the parser lets go, so that a failure
        // leaves the parser the owner.
        long retained = Estimates.list(declarations.size());
        target.add(retained);
        boolean made = false;
        try {
            meter.add(declarations.size());
            List<ModelDeclaration> result = List.copyOf(declarations.view());
            made = true;
            declarations.release();
            return result;
        } finally {
            if (!made) {
                target.remove(retained);
            }
        }
    }

    @Override
    void parseFile() throws SyntaxError, IOException, EncodingError {
        while (kind() != TokenKind.END) {
            if (atWord("dtg")) {
                dtg();
            } else if (atWord("network")) {
                network();
            } else if (atWord("rdtg")) {
                unavailable(ModelDeclaration.Kind.RDTG);
            } else {
                throw unexpected(word("dtg"), word("network"), word("rdtg"), TokenKind.END.description());
            }
        }
    }

    /** Reads a declaration of a kind this build refuses, keeping its name. */
    private void unavailable(ModelDeclaration.Kind kind) throws SyntaxError, IOException, EncodingError {
        sink.report(here().error(Messages.FEATURE_UNAVAILABLE, file,
                Messages.unavailableDeclaration(kind.keyword())));
        next();
        Name name = name();
        declare(name);
        expect(TokenKind.LEFT_BRACE);
        long depth = 1;
        while (depth > 0) {
            switch (kind()) {
                case LEFT_BRACE -> depth++;
                case RIGHT_BRACE -> depth--;
                case END, INVALID -> throw unexpected(TokenKind.RIGHT_BRACE.description());
                default -> {
                }
            }
            next();
        }
        Reservation storage = budget.reserve(declarationBytes(name));
        UnavailableDeclaration declaration = null;
        try {
            beforeConstruction("unavailable declaration");
            declaration = new UnavailableDeclaration(kind, file, name, storage);
        } finally {
            if (declaration == null) {
                storage.close();
            }
        }
        keep(declaration);
    }

    /** Closes the declarations not taken, and everything the parser holds. */
    @Override
    public void close() {
        for (ModelDeclaration declaration : declarations.view()) {
            declaration.close();
        }
        declarations.release();
        declarationStorage.close();
        super.close();
    }

    /**
     * Records the name of a declaration; if the file declared it before, reports that and returns
     * true.
     */
    private boolean declare(Name name) {
        Long first = declarationLines.get(name.text());
        if (first != null) {
            if (!isReserved(name)) {
                checks.add(name.position().error(Messages.CTM_NAME_DUP, file,
                        Messages.declarationTwiceInFile(name.text(), file, first)));
            }
            return true;
        }
        chargeDeclarationNames(declarationStorage, Estimates.MAP_ENTRY);
        declarationLines.put(name.text(), name.position().line());
        return false;
    }

    /** Keeps a declaration; closes it if it cannot be kept. */
    private void keep(ModelDeclaration declaration) {
        boolean kept = false;
        try {
            declarations.add(declaration);
            kept = true;
        } finally {
            if (!kept) {
                declaration.close();
            }
        }
    }

    // ------------------------------------------------------------------ network

    private void network() throws SyntaxError, IOException, EncodingError {
        next();
        Name name = name();
        boolean repeated = declare(name);
        expect(TokenKind.LEFT_BRACE);
        try (NetworkReader reader = new NetworkReader(this, name)) {
            if (repeated) {
                reader.invalidate();
            }
            keep(reader.read());
        }
    }

    // ------------------------------------------------------------------ dtg

    private void dtg() throws SyntaxError, IOException, EncodingError {
        next();
        Name name = name();
        boolean repeated = declare(name);
        expect(TokenKind.LEFT_BRACE);
        try (DtgReading graph = new DtgReading(name)) {
            if (repeated) {
                graph.invalidate();
            }
            expectWord("events");
            if (!accept(TokenKind.SEMICOLON)) {
                graph.event(event(TokenKind.SEMICOLON.description()));
                // After a comma the list cannot end: only a name may follow.
                while (accept(TokenKind.COMMA)) {
                    graph.event(event());
                }
                endOfList(TokenKind.SEMICOLON);
            }
            if (atWord("props")) {
                next();
                do {
                    graph.proposition(pname(TokenKind.LOCATION.description()));
                } while (accept(TokenKind.COMMA));
                endOfList(TokenKind.SEMICOLON);
                if (!atWord("state")) {
                    throw unexpected(word("state"));
                }
            } else if (!atWord("state")) {
                throw unexpected(word("props"), word("state"));
            }
            while (atWord("state")) {
                state(graph);
                if (!atWord("state") && !atWord("edge") && !atWord("init")) {
                    throw unexpected(word("edge"), word("init"), word("state"));
                }
            }
            while (atWord("edge")) {
                edge(graph);
                if (!atWord("edge") && !atWord("init")) {
                    throw unexpected(word("edge"), word("init"));
                }
            }
            next();
            Name initial = name();
            expect(TokenKind.SEMICOLON);
            expect(TokenKind.RIGHT_BRACE);
            keep(graph.build(initial));
        }
    }

    private void state(DtgReading graph) throws SyntaxError, IOException, EncodingError {
        next();
        if (kind() != TokenKind.WORD) {
            throw unexpected(TokenKind.WORD.description());
        }
        graph.reserveStateName(tokens.textLength());
        Name state = name();
        // The label being read is accounted with the maps of the dtg until the state is added:
        // every element, since a label may repeat a name any number of times, and its slots.
        GrowingList<Spelled> label = graph.label();
        long elements = 0;
        try {
            if (accept(TokenKind.LEFT_BRACE)) {
                if (kind() != TokenKind.RIGHT_BRACE) {
                    elements += graph.chargeLabelElement(tokens.textLength());
                    label.add(pname(TokenKind.LOCATION.description(), TokenKind.RIGHT_BRACE.description()));
                    // After a comma the list cannot end: only a location or a name may follow.
                    while (accept(TokenKind.COMMA)) {
                        elements += graph.chargeLabelElement(tokens.textLength());
                        label.add(pname(TokenKind.LOCATION.description()));
                    }
                    endOfList(TokenKind.RIGHT_BRACE);
                } else {
                    next();
                }
            } else if (kind() != TokenKind.SEMICOLON) {
                throw unexpected(TokenKind.SEMICOLON.description(), TokenKind.LEFT_BRACE.description());
            }
            expect(TokenKind.SEMICOLON);
            graph.state(state, label.view());
        } finally {
            label.release();
            graph.releaseLabel(elements);
        }
    }

    private void edge(DtgReading graph) throws SyntaxError, IOException, EncodingError {
        next();
        Name from = name();
        expect(TokenKind.ARROW);
        Name to = name();
        Position bracket = expect(TokenKind.LEFT_BRACKET);
        Ext lower = naturalValue();
        expect(TokenKind.COMMA);
        Ext upper;
        if (atWord("inf")) {
            next();
            upper = Ext.POS_INF;
            expect(TokenKind.RIGHT_PARENTHESIS);
        } else if (kind() == TokenKind.NUMBER) {
            upper = numberValue();
            next();
            expect(TokenKind.RIGHT_BRACKET);
        } else {
            throw unexpected(word("inf"), TokenKind.NUMBER.description());
        }
        expect(TokenKind.SEMICOLON);
        graph.edge(from, to, bracket, lower, upper);
    }

    /** Takes the name of an event; {@code alternatives} are the other tokens the grammar admits here. */
    private Spelled event(String... alternatives) throws SyntaxError, IOException, EncodingError {
        Name event = name(alternatives);
        return new Spelled(event.text(), event.position(), isReserved(event));
    }

    /**
     * Takes a proposition name: a name, or a location token, whose number is then written in
     * decimal without leading zeros. {@code alternatives} are the tokens besides a name that the
     * grammar admits here, the location among them.
     */
    private Spelled pname(String... alternatives) throws SyntaxError, IOException, EncodingError {
        if (kind() == TokenKind.LOCATION) {
            checkDigits();
            String text = tokens.text();
            int at = text.indexOf('@');
            String digits = text.substring(at + 1);
            String number = digits.length() <= 18 ? Long.toString(Long.parseLong(digits))
                    : new BigInteger(digits).toString();
            Spelled location = new Spelled(text.substring(0, at) + "@" + number, here(), false);
            next();
            return location;
        }
        Name name = name(alternatives);
        return new Spelled(name.text(), name.position(), isReserved(name));
    }

    /**
     * A name of an event or a proposition as the dtg knows it, at its position.
     *
     * @param text the name, or the location in decimal
     * @param position where it is written
     * @param reserved whether it is a reserved word, which has its diagnostic already
     */
    private record Spelled(String text, Position position, boolean reserved) {
    }

    /**
     * The reading of one dtg: its builder, the maps from names to numbers and the state names,
     * with their accounting. Closing it gives back everything not handed to the declaration.
     */
    private final class DtgReading implements AutoCloseable {

        private final Name name;
        /** The builder, or null after the first fault. */
        private DtgBuilder builder;
        /** Accounts the maps, the lines and the slots of the arrays while the dtg is read. */
        private final Reservation maps;
        /** Accounts the state names, handed to a valid declaration. */
        private final Reservation names;
        /** Accounts the vocabulary from the first fault on, handed to an invalid declaration. */
        private final Reservation words;
        private final Map<String, Integer> vocabulary = new HashMap<>();
        private String[] vocabularyNames = new String[8];
        private long[] vocabularyLines = new long[8];
        private int vocabularySize;
        private int eventCount;
        private final Map<String, Integer> states = new HashMap<>();
        private String[] stateNames = new String[8];
        private long[] stateLines = new long[8];
        private int stateCount;
        private int[] label = new int[8];
        private boolean propositionsStarted;

        DtgReading(Name name) {
            this.name = name;
            DtgBuilder newBuilder = new DtgBuilder(budget);
            Reservation newMaps = null;
            Reservation newNames = null;
            Reservation newWords = null;
            try {
                newMaps = budget.reserve(8L * 8 + 8L * 8 + 8L * 8 + 8L * 8 + 4L * 8);
                chargeNameMaps(newMaps, 2 * Estimates.TABLE_ALLOWANCE);
                // The declaration, the fixed part of its graph and the header of its state names.
                newNames = budget.reserve(declarationBytes(name) + Estimates.DTG_FIXED + Estimates.ARRAY_HEADER);
                newWords = budget.reserve(0);
                this.builder = newBuilder;
                this.maps = newMaps;
                this.names = newNames;
                this.words = newWords;
                newBuilder = null;
                newMaps = null;
                newNames = null;
                newWords = null;
            } finally {
                if (newBuilder != null) {
                    newBuilder.close();
                }
                if (newMaps != null) {
                    newMaps.close();
                }
                if (newNames != null) {
                    newNames.close();
                }
                if (newWords != null) {
                    newWords.close();
                }
            }
        }

        /** Reports a fault of the declaration and makes it invalid. */
        private void fault(Diagnostic diagnostic) {
            checks.add(diagnostic);
            invalidate();
        }

        /**
         * Makes the declaration invalid, if it is not yet: closes the builder and accounts the
         * vocabulary read so far.
         */
        void invalidate() {
            if (builder == null) {
                return;
            }
            builder.close();
            builder = null;
            words.add(Estimates.ARRAY_HEADER);
            for (int i = 0; i < vocabularySize; i++) {
                meter.tick();
                words.add(InvalidDeclaration.vocabularyBytes(vocabularyNames[i].length()));
            }
        }

        void event(Spelled event) {
            declareProposition(event, "event");
        }

        void proposition(Spelled proposition) {
            propositionsStarted = true;
            declareProposition(proposition, "proposition");
        }

        private void declareProposition(Spelled declared, String what) {
            String text = declared.text();
            Integer first = vocabulary.get(text);
            if (first != null) {
                if (declared.reserved()) {
                    return;
                }
                if (propositionsStarted && first < eventCount) {
                    fault(declared.position().error(Messages.CTM_EVENT_PROP, file,
                            Messages.eventAndProposition(text, name.text())));
                } else {
                    fault(declared.position().error(Messages.CTM_DUP, file,
                            Messages.declaredTwice(what, text, "dtg", name.text(), vocabularyLines[first])));
                }
                return;
            }
            chargeNameMaps(maps, Estimates.MAP_ENTRY);
            if (vocabularySize == vocabularyNames.length) {
                grow(2 * Estimates.SLOT, vocabularySize, larger -> {
                    String[] grownNames = Arrays.copyOf(vocabularyNames, larger);
                    long[] grownLines = Arrays.copyOf(vocabularyLines, larger);
                    meter.add(2L * vocabularySize);
                    vocabularyNames = grownNames;
                    vocabularyLines = grownLines;
                });
            }
            if (builder != null) {
                builder.proposition(text);
            } else {
                words.add(InvalidDeclaration.vocabularyBytes(text.length()));
            }
            int number = vocabularySize++;
            vocabularyNames[number] = text;
            vocabularyLines[number] = declared.position().line();
            vocabulary.put(text, number);
            if (!propositionsStarted) {
                eventCount = number + 1;
            }
        }

        void reserveStateName(int length) {
            names.add(DtgDeclaration.stateNameBytes(length));
        }

        /** Returns an empty label being read, whose slots the maps' reservation accounts. */
        GrowingList<Spelled> label() {
            return new GrowingList<>(maps, meter);
        }

        /**
         * Accounts one element of a label being read, before it is made: its record, its position
         * and its text; returns the bytes.
         */
        long chargeLabelElement(int length) {
            long bytes = Estimates.LEAF_RECORD + Estimates.POSITION + Estimates.string(length);
            maps.add(bytes);
            return bytes;
        }

        /** Gives back the elements of a label once the state is added or the reading failed. */
        void releaseLabel(long bytes) {
            maps.remove(bytes);
        }

        /**
         * Grows arrays by the growth protocol: reserves {@code slotBytes} for each slot of the new
         * capacity, lets {@code copy} make and keep the larger arrays, and gives back the old
         * capacity; if the copy fails, gives back the new one.
         */
        private void grow(long slotBytes, int length, IntConsumer copy) {
            if (length >= GrowingList.MAX_CAPACITY) {
                throw new LimitExceeded(LimitExceeded.Kind.MEMORY,
                        "a dtg has more than " + GrowingList.MAX_CAPACITY + " names or label elements");
            }
            int larger = (int) Math.min(GrowingList.MAX_CAPACITY, 2L * length);
            maps.add(slotBytes * larger);
            boolean grown = false;
            try {
                copy.accept(larger);
                grown = true;
            } finally {
                if (!grown) {
                    maps.remove(slotBytes * larger);
                }
            }
            maps.remove(slotBytes * length);
        }

        void state(Name state, List<Spelled> labelNames) {
            String text = state.text();
            Integer first = states.get(text);
            if (first != null) {
                names.remove(DtgDeclaration.stateNameBytes(text.length()));
                if (!isReserved(state)) {
                    fault(state.position().error(Messages.CTM_DUP, file,
                            Messages.declaredTwice("state", text, "dtg", name.text(), stateLines[first])));
                }
                // The earliest state keeps its label; the repeated one is not added, but each of
                // its label elements is still a use that must be declared.
                for (Spelled element : labelNames) {
                    meter.tick();
                    if (!vocabulary.containsKey(element.text())) {
                        undeclared(element.reserved(), element.position(), "label", element.text());
                    }
                }
                return;
            }
            int size = 0;
            for (Spelled element : labelNames) {
                meter.tick();
                Integer number = vocabulary.get(element.text());
                if (number == null) {
                    undeclared(element.reserved(), element.position(), "label", element.text());
                } else {
                    if (size == label.length) {
                        int length = size;
                        grow(Integer.BYTES, length, larger -> {
                            int[] grown = Arrays.copyOf(label, larger);
                            meter.add(length);
                            label = grown;
                        });
                    }
                    label[size++] = number;
                }
            }
            if (builder != null) {
                // The copy given to the builder lives beside the working label until the call
                // returns: reserved before it is made, counted, and given back afterwards.
                long copyBytes = Estimates.ARRAY_HEADER + (long) Integer.BYTES * size;
                maps.add(copyBytes);
                try {
                    meter.add(size);
                    int[] copy = Arrays.copyOf(label, size);
                    builder.addState(copy);
                } finally {
                    maps.remove(copyBytes);
                }
            }
            int number = stateCount++;
            chargeNameMaps(maps, Estimates.MAP_ENTRY);
            if (number == stateNames.length) {
                grow(2 * Estimates.SLOT, number, larger -> {
                    String[] grownNames = Arrays.copyOf(stateNames, larger);
                    long[] grownLines = Arrays.copyOf(stateLines, larger);
                    meter.add(2L * number);
                    stateNames = grownNames;
                    stateLines = grownLines;
                });
            }
            stateNames[number] = text;
            stateLines[number] = state.position().line();
            states.put(text, number);
        }

        void edge(Name from, Name to, Position bracket, Ext lower, Ext upper) {
            Integer source = stateNumber(from);
            Integer target = stateNumber(to);
            if (!upper.isPosInf() && lower.compareTo(upper) > 0) {
                fault(bracket.error(Messages.CTM_INTERVAL, file,
                        Messages.edgeInterval(lower.toString(), upper.toString())));
            }
            if (builder != null) {
                builder.addEdge(source, target, lower, upper);
            }
        }

        /**
         * Reports a use of a name that is not declared, or, for a reserved word, only makes the
         * declaration invalid.
         */
        private void undeclared(boolean reserved, Position position, String what, String text) {
            if (reserved) {
                invalidate();
            } else {
                fault(position.error(Messages.CTM_UNDECLARED, file, Messages.undeclared(what, text, "dtg",
                        name.text())));
            }
        }

        private Integer stateNumber(Name state) {
            Integer number = states.get(state.text());
            if (number == null) {
                undeclared(isReserved(state), state.position(), "state", state.text());
            }
            return number;
        }

        ModelDeclaration build(Name initial) {
            Integer number = stateNumber(initial);
            // The maps and the working arrays stay accounted until close, after the final copies.
            if (builder == null) {
                String[] exact = Arrays.copyOf(vocabularyNames, vocabularySize);
                names.moveTo(words, declarationBytes(name));
                Reservation handed = words.split(words.accountedBytes());
                boolean built = false;
                try {
                    InvalidDeclaration declaration = new InvalidDeclaration(ModelDeclaration.Kind.DTG, file, name,
                            exact, eventCount, handed);
                    built = true;
                    return declaration;
                } finally {
                    if (!built) {
                        handed.close();
                    }
                }
            }
            builder.setInitialState(number);
            // The reference to each name is part of its accounted bytes, so the exact array is.
            String[] exact = stateCount == stateNames.length ? stateNames : Arrays.copyOf(stateNames, stateCount);
            Dtg dtg = builder.build();
            Reservation handed = null;
            boolean built = false;
            try {
                handed = names.split(names.accountedBytes());
                DtgDeclaration declaration = new DtgDeclaration(file, name, dtg, exact, eventCount, handed);
                built = true;
                return declaration;
            } finally {
                if (!built) {
                    dtg.close();
                    if (handed != null) {
                        handed.close();
                    }
                }
            }
        }

        @Override
        public void close() {
            if (builder != null) {
                builder.close();
            }
            maps.close();
            names.close();
            words.close();
        }
    }

}
