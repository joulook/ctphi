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

import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.AutomatonBuilder;
import io.github.joulook.ctphi.core.api.BooleanFormula;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Comparison;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.GuardAtom;
import io.github.joulook.ctphi.core.api.InvalidDeclaration;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.core.api.Position;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import java.io.IOException;
import java.util.List;

/**
 * The reading of the body of one {@code network} declaration of a model file, with its static checks.
 *
 * <pre>{@code
 * network   ::= 'network' name '{' body '}'
 * body      ::= 'events' names? ';' 'clocks' names? ';' ('channels' names ';')? automaton+
 * automaton ::= 'automaton' name '{' location+ 'init' name ';' edge* '}'
 * location  ::= 'location' name ('inv' bound ('&&' bound)*)? ';'
 * bound     ::= name ('<=' | '<') number
 * edge      ::= 'edge' name '->' name ('guard' guard)? ('sync' name ('!' | '?'))?
 *               ('reset' names)? ('emit' '{' names? '}')? ';'
 * }</pre>
 *
 * <p>Each automaton is streamed into an {@link AutomatonBuilder}; its tables name the clocks,
 * channels and events that it uses, in the order of their first use in it. The names that no
 * automaton uses are given to the network as extra names. At the first fault the builder and the
 * automata built so far are closed, and the rest is read for its checks only: the declaration is
 * then an {@link InvalidDeclaration} without a vocabulary.
 *
 * <p><b>Names.</b> Events, clocks, channels, automata and locations are separate kinds, except that no
 * location may have the name of an event. The names of a kind differ within the network; this holds
 * for locations too, also in two automata. A name that is refused as a declaration still counts as
 * declared, so its uses get no diagnostic. A reserved word has its diagnostic of reading and gets no
 * other. As a declaration it counts too; where it leaves no single reading (a location in two
 * automata or with the name of an event, the name of two automata) or is used and not declared, it
 * makes the declaration invalid.
 *
 * <p><b>Resources.</b> The object accounts what it holds in four reservations: the name of the
 * network; the tables of the declaration with the list of automata; the texts of the tables of the
 * automaton being read, which the automaton takes over; and the guard being read, which the builder
 * takes over. Whether a name occurred before in an automaton or in a list is a mark with the number
 * of that automaton or list, so that no table is cleared and an automaton costs no work for names
 * that it does not use. {@link #close} gives back everything that was not handed over.
 */
final class NetworkReader implements AutoCloseable {

    private static final String[] AFTER_GUARD = {"sync", "reset", "emit"};
    /** What the grammar admits besides a name after a comma of a list, which cannot end there: nothing. */
    private static final String[] ONLY_A_NAME = {};

    private final Parser parser;
    private final Budget.Meter meter;
    private final Name name;

    /** Accounts the name of the network, handed to an invalid declaration. */
    private final Reservation own;
    /** Accounts the tables of the declaration, the lists being read and the list of automata. */
    private final Reservation storage;
    /** Accounts the texts of the tables of the automaton being read. */
    private final Reservation texts;
    /** Accounts the guard being read. */
    private final Reservation guards;

    private final UsableNames events;
    private final UsableNames clocks;
    private final UsableNames channels;
    private final DeclaredNames automata;
    private final Locations locations;
    /** The clocks of the {@code reset} list being read, by their numbers in the automaton. */
    private final IntList resetUses;
    /** The events of the {@code emit} list being read, by their numbers in the automaton. */
    private final IntList emissionUses;
    private final GrowingList<Automaton> built;

    /** Whether no fault was found so far. */
    private boolean valid = true;
    /** The builder of the automaton being read; null between automata and after the first fault. */
    private AutomatonBuilder builder;
    /** The number of the automaton being read, from 1, also counting refused ones. */
    private int automaton;
    /** The number of the automaton's name in {@link #automata}. */
    private int automatonName;
    /** The number of the last {@code reset} or {@code emit} list, from 1. */
    private int list;

    /**
     * Prepares the reading of a body.
     *
     * @param parser the parser of the file, whose current token is the first after the opening brace
     * @param name the name of the network
     * @throws LimitExceeded if the memory limit is reached
     */
    NetworkReader(Parser parser, Name name) {
        this.parser = parser;
        this.meter = parser.meter;
        this.name = name;
        Reservation newOwn = null;
        Reservation newStorage = null;
        Reservation newTexts = null;
        Reservation newGuards = null;
        boolean made = false;
        try {
            newOwn = parser.budget.reserve(Estimates.nameLeaf(name.text().length()));
            newStorage = parser.budget.reserve(0);
            newTexts = parser.budget.reserve(0);
            newGuards = parser.budget.reserve(0);
            this.own = newOwn;
            this.storage = newStorage;
            this.texts = newTexts;
            this.guards = newGuards;
            this.events = new UsableNames("event", true);
            this.clocks = new UsableNames("clock", true);
            this.channels = new UsableNames("channel", false);
            this.automata = new DeclaredNames(newStorage, meter);
            this.locations = new Locations();
            this.resetUses = new IntList(newStorage, meter);
            this.emissionUses = new IntList(newStorage, meter);
            this.built = new GrowingList<>(newStorage, meter);
            made = true;
        } finally {
            if (!made) {
                closeAll(newOwn, newStorage, newTexts, newGuards);
            }
        }
    }

    private static void closeAll(Reservation... reservations) {
        for (Reservation reservation : reservations) {
            if (reservation != null) {
                reservation.close();
            }
        }
    }

    /** Closes the builder and the automata not handed over, and gives back everything accounted here. */
    @Override
    public void close() {
        if (builder != null) {
            builder.close();
        }
        for (Automaton read : built.view()) {
            read.close();
        }
        closeAll(own, storage, texts, guards);
    }

    // ------------------------------------------------------------------ faults

    /** Holds the diagnostic of a fault and makes the declaration invalid. */
    private void fault(Position position, String code, String message) {
        Diagnostic diagnostic = position.error(code, parser.file, message);
        parser.checks.add(diagnostic);
        invalidate();
    }

    /**
     * Makes the declaration invalid, if it is not yet: closes the builder and the automata built, and
     * gives back what the automaton being read has accounted.
     */
    void invalidate() {
        if (!valid) {
            return;
        }
        valid = false;
        if (builder != null) {
            builder.close();
            builder = null;
        }
        // An automaton stays in the list until all are closed: closing one again does nothing.
        for (Automaton read : built.view()) {
            read.close();
            meter.tick();
        }
        built.release();
        releaseTables();
        texts.remove(texts.accountedBytes());
        guards.remove(guards.accountedBytes());
    }

    /** Empties the tables of the automaton that was read. */
    private void releaseTables() {
        meter.add((long) events.table.size() + clocks.table.size() + channels.table.size() + locations.table.size());
        events.table.release();
        clocks.table.release();
        channels.table.release();
        locations.table.release();
    }

    /** Reports a use of a name that is not declared; for a reserved word it only makes the declaration invalid. */
    private void undeclared(Name use, String message) {
        if (Parser.isReserved(use)) {
            invalidate();
        } else {
            fault(use.position(), Messages.CTM_UNDECLARED, message);
        }
    }

    /** Returns the number after {@code number}, which marks may hold. */
    private static int nextNumber(int number, String what) {
        if (number == GrowingList.MAX_CAPACITY) {
            throw new LimitExceeded(LimitExceeded.Kind.MEMORY,
                    "a network has more than " + GrowingList.MAX_CAPACITY + " " + what);
        }
        return number + 1;
    }

    // ------------------------------------------------------------------ the declaration

    /**
     * Reads the body and the closing brace after it.
     *
     * @return the declaration, which the caller closes: a {@link NetworkDeclaration}, or an
     *     {@link InvalidDeclaration} if a fault was found
     * @throws SyntaxError if the text is outside the grammar, or a number has too many digits
     * @throws IOException if the file cannot be read
     * @throws EncodingError if the file is not well-formed UTF-8
     */
    ModelDeclaration read() throws SyntaxError, IOException, EncodingError {
        parser.expectWord("events");
        declarations(events, true);
        parser.expectWord("clocks");
        declarations(clocks, true);
        if (parser.atWord("channels")) {
            parser.next();
            declarations(channels, false);
            if (!parser.atWord("automaton")) {
                throw parser.unexpected(Parser.word("automaton"));
            }
        } else if (!parser.atWord("automaton")) {
            throw parser.unexpected(Parser.word("channels"), Parser.word("automaton"));
        }
        while (parser.atWord("automaton")) {
            automaton();
        }
        if (parser.kind() != TokenKind.RIGHT_BRACE) {
            throw parser.unexpected(Parser.word("automaton"), TokenKind.RIGHT_BRACE.description());
        }
        parser.next();
        return valid ? network() : invalid();
    }

    /** Reads a list of declared names and the semicolon after it. */
    private void declarations(UsableNames names, boolean mayBeEmpty) throws SyntaxError, IOException, EncodingError {
        if (mayBeEmpty && parser.accept(TokenKind.SEMICOLON)) {
            return;
        }
        String[] alternatives = mayBeEmpty ? new String[] {TokenKind.SEMICOLON.description()} : ONLY_A_NAME;
        do {
            meter.tick();
            names.declare(parser.name(alternatives));
            alternatives = ONLY_A_NAME;
        } while (parser.accept(TokenKind.COMMA));
        parser.endOfList(TokenKind.SEMICOLON);
    }

    private NetworkDeclaration network() {
        GrowingList<String> extraClocks = clocks.unused();
        GrowingList<String> extraChannels = channels.unused();
        GrowingList<String> extraEvents = events.unused();
        NetworkDeclaration.ExtraNames extra = new NetworkDeclaration.ExtraNames(extraClocks.view(),
                extraChannels.view(), extraEvents.view());
        NetworkDeclaration declaration = NetworkDeclaration.of(name, parser.file, built.view(), extra, parser.budget);
        // The declaration has the automata now, so that closing this object must not close them.
        built.release();
        extraClocks.release();
        extraChannels.release();
        extraEvents.release();
        return declaration;
    }

    private InvalidDeclaration invalid() {
        own.add(Estimates.OBJECT + Estimates.RESERVATION + Estimates.ARRAY_HEADER);
        Reservation handed = own.split(own.accountedBytes());
        boolean made = false;
        try {
            Parser.beforeConstruction("invalid network");
            // No rule looks up a name of a network, so that its vocabulary is not kept.
            InvalidDeclaration declaration = new InvalidDeclaration(ModelDeclaration.Kind.NETWORK, parser.file, name,
                    new String[0], 0, handed);
            made = true;
            return declaration;
        } finally {
            if (!made) {
                handed.close();
            }
        }
    }

    // ------------------------------------------------------------------ automata

    private void automaton() throws SyntaxError, IOException, EncodingError {
        parser.next();
        meter.tick();
        automaton = nextNumber(automaton, "automata");
        declareAutomaton(parser.name());
        parser.expect(TokenKind.LEFT_BRACE);
        if (valid) {
            builder = new AutomatonBuilder(parser.budget);
        }
        if (!parser.atWord("location")) {
            throw parser.unexpected(Parser.word("location"));
        }
        while (parser.atWord("location")) {
            location();
            if (!parser.atWord("location") && !parser.atWord("init")) {
                throw parser.unexpected(Parser.word("init"), Parser.word("location"));
            }
        }
        parser.next();
        int initial = locations.use(parser.name());
        parser.expect(TokenKind.SEMICOLON);
        while (parser.atWord("edge")) {
            edge();
        }
        if (parser.kind() != TokenKind.RIGHT_BRACE) {
            throw parser.unexpected(Parser.word("edge"), TokenKind.RIGHT_BRACE.description());
        }
        parser.next();
        if (valid) {
            build(initial);
        }
    }

    private void declareAutomaton(Name declared) {
        String text = declared.text();
        int number = automata.find(text);
        if (number == DeclaredNames.NONE) {
            automatonName = automata.add(text, declared.position().line());
            return;
        }
        automatonName = number;
        if (Parser.isReserved(declared)) {
            invalidate();
        } else {
            fault(declared.position(), Messages.CTM_DUP, Messages.declaredTwice("automaton", text, "network",
                    name.text(), automata.line(number)));
        }
    }

    private String automatonText() {
        return automata.name(automatonName);
    }

    private void build(int initial) {
        AutomatonBuilder.Tables tables = new AutomatonBuilder.Tables(clocks.table.view(), channels.table.view(),
                events.table.view(), List.of(), locations.table.view());
        AutomatonBuilder complete = builder;
        builder = null;
        // Closes the builder, also when it throws.
        Automaton read = complete.build(automatonText(), tables, Automaton.LocationForm.NAMED, initial, texts);
        boolean kept = false;
        try {
            built.add(read);
            kept = true;
        } finally {
            if (!kept) {
                read.close();
            }
        }
        releaseTables();
    }

    private void location() throws SyntaxError, IOException, EncodingError {
        parser.next();
        meter.tick();
        boolean kept = locations.declare(parser.name());
        if (parser.accept(TokenKind.SEMICOLON)) {
            return;
        }
        if (!parser.atWord("inv")) {
            throw parser.unexpected(Parser.word("inv"), TokenKind.SEMICOLON.description());
        }
        do {
            parser.next();
            bound(kept);
        } while (parser.kind() == TokenKind.AND);
        if (parser.kind() != TokenKind.SEMICOLON) {
            throw parser.unexpected(TokenKind.AND.description(), TokenKind.SEMICOLON.description());
        }
        parser.next();
    }

    /**
     * Reads a bound of an invariant.
     *
     * @param kept whether the bound belongs to a location that the builder has; otherwise it is only checked
     */
    private void bound(boolean kept) throws SyntaxError, IOException, EncodingError {
        meter.tick();
        int clock = clocks.find(parser.name());
        boolean strict = parser.kind() == TokenKind.LESS;
        if (!strict && parser.kind() != TokenKind.LESS_OR_EQUAL) {
            throw parser.unexpected(TokenKind.LESS.description(), TokenKind.LESS_OR_EQUAL.description());
        }
        parser.next();
        Ext constant = parser.naturalValue();
        if (valid && kept) {
            builder.addBound(clocks.use(clock), strict, constant);
        }
    }

    // ------------------------------------------------------------------ edges

    private void edge() throws SyntaxError, IOException, EncodingError {
        parser.next();
        meter.tick();
        int source = locations.use(parser.name());
        parser.expect(TokenKind.ARROW);
        int target = locations.use(parser.name());
        if (valid) {
            builder.addEdge(source, target);
        }
        // What may follow the last part that was read.
        String[] follow = {Parser.word("guard"), Parser.word("sync"), Parser.word("reset"), Parser.word("emit"),
            TokenKind.SEMICOLON.description()};
        if (parser.atWord("guard")) {
            parser.next();
            guard();
        }
        if (parser.atWord("sync")) {
            parser.next();
            channel();
            follow = new String[] {Parser.word("reset"), Parser.word("emit"), TokenKind.SEMICOLON.description()};
        }
        if (parser.atWord("reset")) {
            uses(clocks, resetUses);
            if (valid) {
                builder.addResets(resetUses.array(), resetUses.size());
            }
            follow = new String[] {TokenKind.COMMA.description(), Parser.word("emit"),
                TokenKind.SEMICOLON.description()};
        }
        if (parser.atWord("emit")) {
            emissions();
            follow = new String[] {TokenKind.SEMICOLON.description()};
        }
        if (parser.kind() != TokenKind.SEMICOLON) {
            throw parser.unexpected(follow);
        }
        parser.next();
    }

    /** Reads a guard and gives it to the builder, unless it is one constant true. */
    private void guard() throws SyntaxError, IOException, EncodingError {
        BooleanFormula<GuardAtom> guard = parser.formula(new GuardAtoms(), guards, TokenKind.SEMICOLON, AFTER_GUARD);
        if (valid && !isTrue(guard)) {
            builder.setGuard(guard, guards);
        } else {
            guards.remove(guards.accountedBytes());
        }
    }

    private static boolean isTrue(BooleanFormula<GuardAtom> guard) {
        return guard.size() == 1 && guard.atom(0) instanceof GuardAtom.Constant constant && constant.value();
    }

    private void channel() throws SyntaxError, IOException, EncodingError {
        int channel = channels.find(parser.name());
        boolean send = parser.kind() == TokenKind.NOT;
        if (!send && parser.kind() != TokenKind.QUESTION) {
            throw parser.unexpected(TokenKind.NOT.description(), TokenKind.QUESTION.description());
        }
        parser.next();
        if (valid) {
            builder.setChannel(channels.use(channel), send ? Automaton.Direction.SEND : Automaton.Direction.RECEIVE);
        }
    }

    private void emissions() throws SyntaxError, IOException, EncodingError {
        parser.next();
        if (parser.kind() != TokenKind.LEFT_BRACE) {
            throw parser.unexpected(TokenKind.LEFT_BRACE.description());
        }
        uses(events, emissionUses, TokenKind.RIGHT_BRACE.description());
        parser.endOfList(TokenKind.RIGHT_BRACE);
        if (valid) {
            builder.addEmissions(emissionUses.array(), emissionUses.size());
        }
    }

    /**
     * Reads, after the current token, the names of a {@code reset} or {@code emit} list, up to the
     * token after the last one. The list is a set: a name written again adds nothing.
     *
     * @param names the names that may be used
     * @param uses takes the numbers of the names in the automaton, each once
     * @param end what ends a list that may be empty; none for a list that may not
     */
    private void uses(UsableNames names, IntList uses, String... end) throws SyntaxError, IOException, EncodingError {
        parser.next();
        list = nextNumber(list, "lists of clocks and events");
        uses.clear();
        if (end.length > 0 && parser.kind() == TokenKind.RIGHT_BRACE) {
            return;
        }
        String[] alternatives = end;
        do {
            meter.tick();
            int number = names.find(parser.name(alternatives));
            if (valid && !names.mark(number, list)) {
                uses.add(names.use(number));
            }
            alternatives = ONLY_A_NAME;
        } while (parser.accept(TokenKind.COMMA));
    }

    /** The atoms of a guard, accounted in {@link #guards}; null once the declaration has a fault. */
    private final class GuardAtoms implements Parser.Atoms<GuardAtom> {

        @Override
        public boolean begins() {
            return parser.kind() == TokenKind.WORD;
        }

        @Override
        public void operatorRead() {
            meter.tick();
        }

        @Override
        public GuardAtom read() throws SyntaxError, IOException, EncodingError {
            meter.tick();
            Position position = parser.here();
            boolean isTrue = parser.atWord("true");
            if (isTrue || parser.atWord("false")) {
                parser.next();
                if (!valid) {
                    return null;
                }
                guards.add(GuardAtom.OBJECT_BYTES);
                return new GuardAtom.Constant(isTrue, position);
            }
            int clock = clocks.find(parser.name());
            Comparison comparison = parser.comparison();
            Ext constant = parser.naturalValue();
            if (!valid) {
                return null;
            }
            guards.add(GuardAtom.OBJECT_BYTES + GuardAtom.constantBytes(constant));
            return new GuardAtom.ClockComparison(clocks.use(clock), comparison, constant, position);
        }

        @Override
        public String[] expected() {
            return new String[] {Parser.word("true"), Parser.word("false"), TokenKind.WORD.description()};
        }
    }

    // ------------------------------------------------------------------ names

    /** The events, clocks or channels of the network, with the table of those that the automaton being read uses. */
    private final class UsableNames {

        private final String what;
        private final DeclaredNames declared = new DeclaredNames(storage, meter);
        /** Per name, the number of the last automaton that used it, or 0. */
        private final IntList users = new IntList(storage, meter);
        /** Per name, its number in the table of that automaton. */
        private final IntList places = new IntList(storage, meter);
        /** Per name, the number of the last list that had it, or 0; null for names that no list has. */
        private final IntList marks;
        /** The names that the automaton being read uses, in the order of their first use. */
        private final GrowingList<String> table = new GrowingList<>(storage, meter);

        UsableNames(String what, boolean inLists) {
            this.what = what;
            this.marks = inLists ? new IntList(storage, meter) : null;
        }

        void declare(Name name) {
            String text = name.text();
            int number = declared.find(text);
            if (number == DeclaredNames.NONE) {
                declared.add(text, name.position().line());
                users.add(0);
                places.add(0);
                if (marks != null) {
                    marks.add(0);
                }
            } else if (!Parser.isReserved(name)) {
                fault(name.position(), Messages.CTM_DUP, Messages.declaredTwice(what, text, "network",
                        NetworkReader.this.name.text(), declared.line(number)));
            }
        }

        /** Returns the number of a name that is used, and reports the use if the name is not declared. */
        int find(Name use) {
            int number = declared.find(use.text());
            if (number == DeclaredNames.NONE) {
                undeclared(use, Messages.undeclared(what, use.text(), "network", name.text()));
            }
            return number;
        }

        /**
         * Returns the number of a declared name in the table of the automaton being read, which it
         * enters if it is not there yet. Called only while the declaration has no fault.
         */
        int use(int number) {
            if (users.get(number) != automaton) {
                meter.tick();
                String text = declared.name(number);
                texts.add(Estimates.string(text.length()));
                table.add(text);
                places.set(number, table.size() - 1);
                users.set(number, automaton);
            }
            return places.get(number);
        }

        /** Marks a declared name with the number of a list, and tells whether the list had it before. */
        boolean mark(int number, int list) {
            boolean marked = marks.get(number) == list;
            marks.set(number, list);
            return marked;
        }

        /** Returns the declared names that no automaton uses, in the order of their declaration. */
        GrowingList<String> unused() {
            GrowingList<String> unused = new GrowingList<>(storage, meter);
            for (int number = 0; number < declared.size(); number++) {
                meter.tick();
                if (users.get(number) == 0) {
                    unused.add(declared.name(number));
                }
            }
            return unused;
        }
    }

    /** The locations of the network, with the table of those of the automaton being read. */
    private final class Locations {

        /** The names, each with the line of its first declaration in the network. */
        private final DeclaredNames declared = new DeclaredNames(storage, meter);
        /** Per name, the name, by its number, of the automaton that declared it first. */
        private final IntList firstAutomata = new IntList(storage, meter);
        /** Per name, the number of the last automaton that declared it. */
        private final IntList lastAutomata = new IntList(storage, meter);
        /** Per name, its number in that automaton. */
        private final IntList places = new IntList(storage, meter);
        /** Per name, the line of its first declaration in that automaton. */
        private final LongList lastLines = new LongList(storage, meter);
        /** The locations of the automaton being read, in the order of their declaration. */
        private final GrowingList<String> table = new GrowingList<>(storage, meter);

        /**
         * Declares a location of the automaton being read.
         *
         * @return whether the builder has a new location for it
         */
        boolean declare(Name location) {
            String text = location.text();
            long line = location.position().line();
            boolean event = events.declared.find(text) != DeclaredNames.NONE;
            int number = declared.find(text);
            boolean inNetwork = number != DeclaredNames.NONE;
            boolean inAutomaton = inNetwork && lastAutomata.get(number) == automaton;
            long lineInAutomaton = inAutomaton ? lastLines.get(number) : line;
            if (!inNetwork) {
                number = declared.add(text, line);
                firstAutomata.add(automatonName);
                lastAutomata.add(automaton);
                places.add(table.size());
                lastLines.add(line);
            } else if (!inAutomaton) {
                lastAutomata.set(number, automaton);
                places.set(number, table.size());
                lastLines.set(number, line);
            }
            if (Parser.isReserved(location)) {
                if (event || inNetwork && !inAutomaton) {
                    invalidate();
                }
            } else if (event) {
                fault(location.position(), Messages.CTM_EVENT_LOC, Messages.eventAndLocation(text, name.text()));
            } else if (inAutomaton) {
                fault(location.position(), Messages.CTM_DUP, Messages.locationTwice(text, automatonText(),
                        name.text(), lineInAutomaton));
            } else if (inNetwork) {
                fault(location.position(), Messages.CTM_DUP, Messages.locationInTwoAutomata(text,
                        automata.name(firstAutomata.get(number)), declared.line(number), automatonText(),
                        name.text()));
            }
            if (!valid || inNetwork) {
                return false;
            }
            texts.add(Estimates.string(text.length()));
            table.add(text);
            builder.addLocation();
            return true;
        }

        /**
         * Returns the number of a location that {@code init} or an edge names, and reports the use
         * if the automaton being read does not declare it.
         */
        int use(Name use) {
            int number = declared.find(use.text());
            if (number == DeclaredNames.NONE || lastAutomata.get(number) != automaton) {
                undeclared(use, Messages.undeclaredLocation(use.text(), automatonText(), name.text()));
                return DeclaredNames.NONE;
            }
            return places.get(number);
        }
    }
}
