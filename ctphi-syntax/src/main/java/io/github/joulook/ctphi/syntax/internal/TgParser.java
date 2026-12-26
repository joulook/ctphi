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
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.GuardAtom;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.Position;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * Reads one component file: the text of one timed automaton in the supported subset of the Kronos
 * {@code .tg} language, with the static checks that need this file only.
 *
 * <h2>The language</h2>
 *
 * <pre>{@code
 * file      ::= header* location*
 * header    ::= ('#locs' | '#states' | '#trans') number | '#clocks' number? name* | '#sync' name*
 * location  ::= ('loc:' | 'state:') number ('prop:' (name | 'init')*)? ('invar:' guard)? ('trans:' edge*)?
 * edge      ::= guard '=>' name* ';' reset ';' 'goto' number
 * reset     ::= (nothing) | 'RESET' '{' (name (','? name)*)? '}' | name ':=' '0' (',' name ':=' '0')*
 * guard     ::= conjunction ('or' conjunction)*
 * conjunction ::= atom ('and' atom)*
 * atom      ::= 'TRUE' | 'true' | 'FALSE' | 'false' | '(' guard ')' | name comparison number
 * }</pre>
 *
 * <p>Some forms outside the language are recognised to be refused with a code of their own: other
 * directives, constraints on the difference of two clocks, signed and decimal constants, and
 * assignments of other values.
 *
 * <h2>Diagnostics</h2>
 *
 * <p>The diagnostics of reading (a component name that is no identifier, reserved words and
 * unsupported directives) go to the sink at once. Those of the static checks are held and go to it
 * at the end of the file: first those found while the file was read, in the order of their
 * positions and at one position of their codes, then those about the file as a whole. An encoding
 * error, a syntax error, a number that is too long or a mark of a generated file ends the file: the
 * held diagnostics are dropped, and the rest is read to its end without being looked at. An
 * occurrence of a reserved word gets its diagnostic of reading and no other.
 *
 * <h2>The automaton</h2>
 *
 * <p>Every item is checked before it goes to the builder. At the first error the builder is closed,
 * and the rest of the file is read for its checks and its names only, so a file with an error
 * gives no automaton, and nothing faulty is left out of one that is kept.
 *
 * <p>Nothing here recurses on the input. A parser is confined to one thread.
 */
final class TgParser implements AutoCloseable {

    /** The words that name nothing and that end a list of names in a location. */
    private static final Set<String> STRUCTURAL = Set.of("RESET", "goto", "and", "or");
    /** The words that are never names. */
    private static final Set<String> RESERVED =
            Set.of("RESET", "goto", "and", "or", "TRUE", "true", "FALSE", "false", "init", "fresh");
    /** The supported directives; the first two are two spellings of one. */
    private static final List<String> DIRECTIVES = List.of("#locs", "#states", "#trans", "#clocks", "#sync");
    /** The accounted bytes of a target not yet defined, without its text. */
    private static final long PENDING_BYTES = Estimates.OBJECT + Estimates.POSITION;

    /** The count that a header gives. */
    private record Count(String directive, String value, Position position) {
    }

    /** An edge whose target was not defined when it was read. */
    private record PendingTarget(int edge, String location, Position position) {
    }

    private final String file;
    private final String component;
    private final Budget budget;
    private final Budget.Meter meter;
    private final DiagnosticSink sink;
    private final TgTokenizer tokens;
    /** The held diagnostics of the static checks. */
    private final DiagnosticList checks;

    /** Accounts the texts of the name tables, which pass to the automaton. */
    private final Reservation texts;
    /** Accounts the tables, marks and lists that end with the file. */
    private final Reservation tables;
    /** Accounts the names kept for the checks across files. */
    private final Reservation names;
    /** Accounts the guard being read. */
    private final Reservation guards;
    private final NameTable clocks;
    private final NameTable channels;
    private final NameTable events;
    private final NameTable propositions;
    private final NameTable locations;
    /** The line of the first definition of each location, in two halves of 32 bits. */
    private final IntList firstLinesHigh;
    private final IntList firstLinesLow;
    private final IntList labelUses;
    private final IntList propositionUses;
    private final IntList resetUses;
    private final GrowingList<PendingTarget> pendingTargets;
    private final GrowingList<Name> clockNames;
    private final GrowingList<Name> syncNames;
    private final GrowingList<Name> labelNames;
    private final GrowingList<Name> propositionNames;

    /** The automaton being built; null from the first error on. */
    private AutomatonBuilder builder;
    private boolean failed;

    /** What the grammar admits after the last complete construct, for the message of an error. */
    private String[] follow;
    /** The supported directives given so far, a bit for each. */
    private int given;
    private Count locationCount;
    private Count edgeCount;
    private Count clockCount;
    private long clocksWritten;
    private long locationsWritten;
    private long edgesWritten;

    private Position firstLocation;
    /** The number of different locations marked {@code init}. */
    private long initialCount;
    private final String[] initialTexts = new String[Messages.LIST_LIMIT];
    private Position secondInitial;
    private int initialLocation;

    /** The last constant read: its value without leading zeros, or, if refused, its text, cut. */
    private String constantText;
    private boolean constantNatural;
    private Position constantPosition;
    /** Whether the last name taken by {@link #name} is a reserved word, which has its diagnostic. */
    private boolean nameReserved;

    /**
     * Creates the parser.
     *
     * @param input the bytes of the file; the caller closes it
     * @param file the path of the file, as given on the command line
     * @param component the name of the component, an identifier or not
     * @param budget the budget of the read
     * @param sink takes the diagnostics as they become final
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if the deadline has passed or the buffers exceed the memory limit
     */
    TgParser(InputStream input, String file, String component, Budget budget, DiagnosticSink sink) {
        this.file = file;
        this.component = component;
        this.budget = budget;
        this.sink = sink;
        this.meter = budget.meter();
        boolean made = false;
        try {
            this.tokens = new TgTokenizer(input, budget);
            this.checks = new DiagnosticList(budget);
            this.texts = budget.reserve(0);
            this.tables = budget.reserve(0);
            this.names = budget.reserve(0);
            this.guards = budget.reserve(0);
            this.clocks = new NameTable(tables, texts, meter);
            this.channels = new NameTable(tables, texts, meter);
            this.events = new NameTable(tables, texts, meter);
            this.propositions = new NameTable(tables, texts, meter);
            this.locations = new NameTable(tables, texts, meter);
            this.firstLinesHigh = new IntList(tables, meter);
            this.firstLinesLow = new IntList(tables, meter);
            this.labelUses = new IntList(tables, meter);
            this.propositionUses = new IntList(tables, meter);
            this.resetUses = new IntList(tables, meter);
            this.pendingTargets = new GrowingList<>(tables, meter);
            this.clockNames = new GrowingList<>(names, meter);
            this.syncNames = new GrowingList<>(names, meter);
            this.labelNames = new GrowingList<>(names, meter);
            this.propositionNames = new GrowingList<>(names, meter);
            made = true;
        } finally {
            if (!made) {
                close();
            }
        }
    }

    /**
     * Parses the whole file and gives its diagnostics to the sink, as the class comment says.
     *
     * @return whether the file was read to its end without an error that ends it
     * @throws IOException if the file cannot be read
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if a limit of the budget is reached
     */
    boolean parse() throws IOException {
        if (Name.isName(component)) {
            builder = new AutomatonBuilder(budget);
        } else {
            fail();
            sink.report(new Diagnostic(Diagnostic.Severity.ERROR, TgMessages.NAME, file, 0, 0,
                    TgMessages.notAnIdentifier(component)));
        }
        try {
            next();
            follow = expected(null, "end of file", "a directive", "'loc:'", "'state:'");
            while (kind() == TgTokenKind.DIRECTIVE) {
                directive();
            }
            while (kind() == TgTokenKind.LOC || kind() == TgTokenKind.STATE) {
                location();
            }
            if (kind() != TgTokenKind.END) {
                throw unexpected(follow);
            }
            checkFile();
            checks.flush(sink);
            return true;
        } catch (ComponentFileError error) {
            checks.close();
            fail();
            sink.report(error.position().error(error.code(), file, error.getMessage()));
        } catch (EncodingError error) {
            checks.close();
            fail();
            Position position = new Position(error.line(), error.column());
            sink.report(position.error(TgMessages.ENCODING, file, Messages.encoding(error.value())));
        }
        tokens.skipRest();
        return false;
    }

    /**
     * Tells whether an error was found, by its own severity.
     *
     * @return whether the file gives no automaton
     */
    boolean failed() {
        return failed;
    }

    /** The kinds of name that the checks across files use. */
    enum Kept {
        /** The names of {@code #clocks}. */
        CLOCKS,
        /** The names of {@code #sync}. */
        SYNC,
        /** The labels of the edges. */
        LABELS,
        /** The propositions of the locations. */
        PROPOSITIONS
    }

    /**
     * Returns the first occurrence of each name of one kind, in file order, and gives them up with
     * their accounting. Called at most once per kind, after a file was read to its end.
     *
     * @param kept the kind
     * @param target the reservation that takes the accounting of the names and of the list
     * @return the names
     * @throws LimitExceeded if the memory limit is reached
     */
    List<Name> takeNames(Kept kept, Reservation target) {
        GrowingList<Name> list = switch (kept) {
            case CLOCKS -> clockNames;
            case SYNC -> syncNames;
            case LABELS -> labelNames;
            case PROPOSITIONS -> propositionNames;
        };
        target.add(Estimates.list(list.size()));
        meter.add(2L * list.size());
        List<Name> result = List.copyOf(list.view());
        long leaves = 0;
        for (Name name : result) {
            leaves += Estimates.nameLeaf(name.text().length());
        }
        list.release();
        names.moveTo(target, leaves);
        return result;
    }

    /**
     * Returns the automaton of a file that was read without an error.
     *
     * @return the automaton, which the caller closes
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if a limit of the budget is reached
     */
    Automaton build() {
        AutomatonBuilder.Tables all = new AutomatonBuilder.Tables(clocks.listed(), channels.listed(),
                events.listed(), propositions.listed(), locations.listed());
        return builder.build(component, all, Automaton.LocationForm.NUMBERED, initialLocation, texts);
    }

    /** Closes the builder and gives back everything the parser holds. */
    @Override
    public void close() {
        for (AutoCloseable held : new AutoCloseable[] {tokens, checks, texts, tables, names, guards, builder}) {
            if (held != null) {
                closeHeld(held);
            }
        }
    }

    private static void closeHeld(AutoCloseable held) {
        try {
            held.close();
        } catch (Exception e) {
            throw new IllegalStateException("closing a part of the parser cannot fail", e);
        }
    }

    // ------------------------------------------------------------------ headers

    private void directive() throws ComponentFileError, IOException, EncodingError {
        Position position = here();
        int number = 0;
        while (number < DIRECTIVES.size() && !tokens.isDirective(DIRECTIVES.get(number))) {
            number++;
        }
        if (number == DIRECTIVES.size()) {
            unsupportedDirective(position);
            return;
        }
        String directive = DIRECTIVES.get(number);
        boolean ignored = true;
        if ((given & 1 << number) != 0) {
            hold(position, TgMessages.DIRECTIVE, TgMessages.directiveTwice(directive));
        } else if (number < 2 && (given & 1 << 1 - number) != 0) {
            hold(position, TgMessages.DIRECTIVE, TgMessages.twoSpellings());
        } else {
            ignored = false;
        }
        given |= 1 << number;
        next();
        switch (directive) {
            case "#clocks" -> {
                Count count = kind() == TgTokenKind.NUMBER ? count(directive) : null;
                if (!ignored) {
                    clockCount = count;
                }
                headerNames(ignored, "clock", directive, clocks, clockNames);
                follow = expected(count == null && clocksWritten == 0 ? "a number" : null, "a name",
                        "a directive", "'loc:'", "'state:'", "end of file");
            }
            case "#sync" -> {
                headerNames(ignored, "label", directive, channels, syncNames);
                follow = expected(null, "a name", "a directive", "'loc:'", "'state:'", "end of file");
            }
            default -> {
                Count count = count(directive);
                if (!ignored && directive.equals("#trans")) {
                    edgeCount = count;
                } else if (!ignored) {
                    locationCount = count;
                }
                follow = expected(null, "a directive", "'loc:'", "'state:'", "end of file");
            }
        }
    }

    /**
     * Refuses a directive that is not supported and skips what belongs to it, up to the next
     * directive or section. Skipped tokens mean nothing, but they must be tokens.
     */
    private void unsupportedDirective(Position position) throws ComponentFileError, IOException, EncodingError {
        fail();
        sink.report(position.error(TgMessages.DIRECTIVE, file, TgMessages.unsupportedDirective(tokens.found())));
        next();
        while (kind() != TgTokenKind.DIRECTIVE && !kind().isSection() && kind() != TgTokenKind.END) {
            if (kind().stops()) {
                throw unexpected("a directive", "a section");
            }
            meter.tick();
            next();
        }
    }

    private Count count(String directive) throws ComponentFileError, IOException, EncodingError {
        Position position = here();
        return new Count(directive, number(), position);
    }

    /** Reads the names of {@code #clocks} or {@code #sync}; if {@code ignored}, they declare nothing. */
    private void headerNames(boolean ignored, String what, String directive, NameTable table,
            GrowingList<Name> kept) throws IOException, ComponentFileError, EncodingError {
        while (kind() == TgTokenKind.WORD) {
            meter.tick();
            Position position = here();
            String text = tokens.text();
            if (!ignored && table == clocks) {
                clocksWritten++;
            }
            if (!isReserved(text, position) && !ignored) {
                if (table.find(text) != NameTable.NONE) {
                    hold(position, TgMessages.DUP, TgMessages.listedTwice(what, text, directive));
                } else {
                    table.add(text);
                    keep(kept, text, position);
                }
            }
            next();
        }
    }

    // ------------------------------------------------------------------ locations

    private void location() throws ComponentFileError, IOException, EncodingError {
        Position section = here();
        next();
        Position position = here();
        String text = number();
        meter.tick();
        locationsWritten++;
        if (firstLocation == null) {
            firstLocation = section;
        }
        int location = locations.find(text);
        if (location == NameTable.NONE) {
            location = locations.add(text);
            firstLinesHigh.add((int) (position.line() >>> Integer.SIZE));
            firstLinesLow.add((int) position.line());
            if (builder != null) {
                builder.addLocation();
            }
        } else {
            long firstLine = (long) firstLinesHigh.get(location) << Integer.SIZE
                    | Integer.toUnsignedLong(firstLinesLow.get(location));
            hold(position, TgMessages.LOC, TgMessages.locationTwice(text, firstLine));
        }
        follow = expected("'prop:'", "'invar:'", "'trans:'", "'loc:'", "'state:'", "end of file");
        if (kind() == TgTokenKind.PROP) {
            next();
            propositions(location, text);
            follow = expected("a name", "'invar:'", "'trans:'", "'loc:'", "'state:'", "end of file");
        }
        if (kind() == TgTokenKind.INVAR) {
            next();
            invariant();
            follow = expected("'and'", "'trans:'", "'loc:'", "'state:'", "end of file");
        }
        if (kind() == TgTokenKind.TRANS) {
            next();
            while (kind() == TgTokenKind.WORD || kind() == TgTokenKind.LEFT_PARENTHESIS) {
                edge(location);
            }
            follow = expected("a guard", "'loc:'", "'state:'", "end of file");
        }
    }

    private void propositions(int location, String locationText)
            throws ComponentFileError, IOException, EncodingError {
        boolean marked = false;
        propositionUses.clear();
        while (kind() == TgTokenKind.WORD) {
            meter.tick();
            Position position = here();
            String text = tokens.text();
            if (text.equals("init")) {
                if (marked) {
                    warn(position, TgMessages.LIST_DUP, TgMessages.propositionTwice(text));
                } else {
                    marked = true;
                    markInitial(location, locationText, position);
                }
            } else if (!isReserved(text, position)) {
                int proposition = propositions.find(text);
                if (proposition == NameTable.NONE) {
                    proposition = propositions.add(text);
                    keep(propositionNames, text, position);
                }
                if (propositions.mark(proposition, (int) locationsWritten)) {
                    warn(position, TgMessages.LIST_DUP, TgMessages.propositionTwice(text));
                } else {
                    propositionUses.add(proposition);
                }
            }
            next();
        }
        if (builder != null) {
            builder.addLabels(propositionUses.array(), propositionUses.size());
        }
    }

    /** Marks a location as initial; a location defined twice counts once. */
    private void markInitial(int location, String text, Position position) {
        if (locations.mark(location, 1)) {
            return;
        }
        if (initialCount < initialTexts.length) {
            initialTexts[(int) initialCount] = text;
        }
        initialCount++;
        if (initialCount == 1) {
            initialLocation = location;
        } else if (initialCount == 2) {
            secondInitial = position;
        }
    }

    /**
     * Reads an invariant, whose parentheses only group: a conjunction of upper bounds needs no
     * tree, so nothing is kept but the number of open parentheses.
     */
    private void invariant() throws ComponentFileError, IOException, EncodingError {
        long depth = 0;
        while (true) {
            while (kind() == TgTokenKind.LEFT_PARENTHESIS) {
                meter.tick();
                depth++;
                next();
            }
            meter.tick();
            atom(true);
            while (kind() == TgTokenKind.RIGHT_PARENTHESIS && depth > 0) {
                meter.tick();
                depth--;
                next();
            }
            if (tokens.isWord("or")) {
                hold(here(), TgMessages.INVARIANT, TgMessages.invariant("or"));
            } else if (!tokens.isWord("and")) {
                if (depth > 0) {
                    throw unexpected("'and'", "')'");
                }
                return;
            }
            next();
        }
    }

    // ------------------------------------------------------------------ edges

    private void edge(int location) throws ComponentFileError, IOException, EncodingError {
        meter.tick();
        edgesWritten++;
        BooleanFormula<GuardAtom> guard = guard();
        if (kind() != TgTokenKind.ARROW) {
            throw unexpected("'and'", "'or'", "'=>'");
        }
        next();
        int channel = labels();
        take(TgTokenKind.SEMICOLON, "a name");
        resets();
        take(TgTokenKind.SEMICOLON);
        if (!tokens.isWord("goto")) {
            throw unexpected("'goto'");
        }
        next();
        Position position = here();
        String text = number();
        int target = locations.find(text);
        int edge = 0;
        if (builder != null) {
            edge = builder.addEdge(location, target == NameTable.NONE ? AutomatonBuilder.NO_TARGET : target);
            if (guard != null) {
                builder.setGuard(guard, guards);
            }
            if (channel != NameTable.NONE) {
                builder.setChannel(channel, Automaton.Direction.EITHER);
            }
            builder.addResets(resetUses.array(), resetUses.size());
            builder.addEmissions(labelUses.array(), labelUses.size());
        } else {
            dropGuard();
        }
        if (target == NameTable.NONE) {
            tables.add(PENDING_BYTES + Estimates.string(text.length()));
            pendingTargets.add(new PendingTarget(edge, text, position));
        }
    }

    private void dropGuard() {
        guards.remove(guards.accountedBytes());
    }

    /**
     * Reads a guard with explicit stacks, and accounts it and its atoms in {@link #guards}.
     *
     * @return the guard; null if it is one constant true, or if the file has an error
     */
    private BooleanFormula<GuardAtom> guard() throws ComponentFileError, IOException, EncodingError {
        Reservation scratch = budget.reserve(0);
        try {
            BooleanFormula.Builder<GuardAtom> formula = null;
            FormulaStacks stacks = null;
            if (builder != null) {
                formula = new BooleanFormula.Builder<>(scratch, meter);
                stacks = new FormulaStacks(scratch, meter);
            }
            boolean onlyTrue = true;
            long depth = 0;
            while (true) {
                while (kind() == TgTokenKind.LEFT_PARENTHESIS) {
                    meter.tick();
                    if (formula != null) {
                        stacks.pushPending(FormulaStacks.GROUP, here());
                    }
                    depth++;
                    next();
                }
                meter.tick();
                GuardAtom atom = atom(false);
                if (builder == null) {
                    // The file has an error: the rest of the guard is only checked.
                    formula = null;
                }
                if (formula != null) {
                    stacks.pushOperand(formula.atom(atom));
                    onlyTrue &= formula.size() == 1 && atom instanceof GuardAtom.Constant constant && constant.value();
                }
                while (kind() == TgTokenKind.RIGHT_PARENTHESIS && depth > 0) {
                    meter.tick();
                    if (formula != null) {
                        stacks.closeGroup(formula);
                    }
                    depth--;
                    next();
                }
                boolean and = tokens.isWord("and");
                if (!and && !tokens.isWord("or")) {
                    if (depth > 0) {
                        throw unexpected("'and'", "'or'", "')'");
                    }
                    if (formula == null) {
                        return null;
                    }
                    if (onlyTrue) {
                        dropGuard();
                        return null;
                    }
                    stacks.finish(formula);
                    return formula.build(guards);
                }
                if (formula != null) {
                    stacks.pushBinary(and ? FormulaStacks.AND : FormulaStacks.OR, formula);
                }
                next();
            }
        } finally {
            scratch.close();
        }
    }

    /**
     * Reads the labels of an edge.
     *
     * @return the number of the channel of the edge, or {@link NameTable#NONE}
     */
    private int labels() throws ComponentFileError, IOException, EncodingError {
        labelUses.clear();
        int channel = NameTable.NONE;
        long synchronisations = 0;
        String[] firstLabels = new String[Messages.LIST_LIMIT];
        Position second = null;
        // The message about several channels names them all, so it is made at the end of the list;
        // the warnings found after its position wait here.
        DiagnosticList later = null;
        try {
            while (atName()) {
                meter.tick();
                Position position = here();
                String text = tokens.text();
                if (!isReserved(text, position)) {
                    int event = events.find(text);
                    if (event == NameTable.NONE) {
                        event = events.add(text);
                        keep(labelNames, text, position);
                    }
                    if (events.mark(event, (int) edgesWritten)) {
                        if (second != null && later == null) {
                            later = new DiagnosticList(budget);
                        }
                        (later == null ? checks : later).add(TgMessages.warning(position, TgMessages.LIST_DUP, file,
                                TgMessages.labelTwice(text)));
                    } else {
                        labelUses.add(event);
                        int declared = channels.find(text);
                        if (declared != NameTable.NONE) {
                            if (synchronisations < firstLabels.length) {
                                firstLabels[(int) synchronisations] = Messages.name(text);
                            }
                            synchronisations++;
                            if (synchronisations == 1) {
                                channel = declared;
                            } else if (synchronisations == 2) {
                                second = position;
                            }
                        }
                    }
                }
                next();
            }
            if (second != null) {
                int named = (int) Math.min(synchronisations, firstLabels.length);
                hold(second, TgMessages.SYNC_MULTI, TgMessages.severalSynchronisations(
                        Arrays.copyOf(firstLabels, named), synchronisations - named));
                if (later != null) {
                    later.flush(checks::add);
                }
            }
        } finally {
            if (later != null) {
                later.close();
            }
        }
        return channel;
    }

    private void resets() throws ComponentFileError, IOException, EncodingError {
        resetUses.clear();
        if (tokens.isWord("RESET")) {
            next();
            take(TgTokenKind.LEFT_BRACE);
            boolean comma = false;
            while (atName() || comma) {
                meter.tick();
                Position position = here();
                String text = name();
                if (!nameReserved) {
                    reset(text, position);
                }
                comma = kind() == TgTokenKind.COMMA;
                if (comma) {
                    next();
                }
            }
            take(TgTokenKind.RIGHT_BRACE, "a name", "','");
        } else if (atName()) {
            assignment();
            while (kind() == TgTokenKind.COMMA) {
                next();
                assignment();
            }
        } else if (kind() != TgTokenKind.SEMICOLON) {
            throw unexpected("a name", "'RESET'", "';'");
        }
    }

    private void assignment() throws ComponentFileError, IOException, EncodingError {
        meter.tick();
        Position position = here();
        String clock = name();
        boolean reserved = nameReserved;
        take(TgTokenKind.ASSIGN);
        if (atName()) {
            Position otherPosition = here();
            String other = name();
            boolean otherReserved = nameReserved;
            if (!reserved) {
                hold(position, TgMessages.ASSIGN, TgMessages.assignment(clock, Messages.name(other)));
                useClock(clock, position);
            }
            if (!otherReserved) {
                useClock(other, otherPosition);
            }
            return;
        }
        constant();
        if (reserved) {
            return;
        }
        if (constantNatural && constantText.equals("0")) {
            reset(clock, position);
        } else {
            hold(position, TgMessages.ASSIGN, TgMessages.assignment(clock, constantText));
            useClock(clock, position);
        }
    }

    private void reset(String clock, Position position) {
        int number = useClock(clock, position);
        if (clocks.mark(number, (int) edgesWritten)) {
            warn(position, TgMessages.RESET_DUP, TgMessages.resetTwice(clock));
        } else {
            resetUses.add(number);
        }
    }

    // ------------------------------------------------------------------ atoms

    /**
     * Reads an atom of a guard or an invariant that is not in parentheses. An atom of an invariant
     * goes to the builder as an upper bound.
     *
     * @param invariant whether the atom belongs to an invariant
     * @return the atom of a guard, accounted in {@link #guards}; null if the file has an error, and
     *     for an atom of an invariant
     */
    private GuardAtom atom(boolean invariant) throws ComponentFileError, IOException, EncodingError {
        if (!atName()) {
            throw unexpected("a name", "'('", "'TRUE'", "'FALSE'");
        }
        Position position = here();
        boolean isTrue = tokens.isWord("TRUE") || tokens.isWord("true");
        if (isTrue || tokens.isWord("FALSE") || tokens.isWord("false")) {
            String word = tokens.text();
            next();
            if (invariant) {
                if (!isTrue) {
                    hold(position, TgMessages.INVARIANT, TgMessages.invariant(word));
                }
                return null;
            }
            if (builder == null) {
                return null;
            }
            guards.add(GuardAtom.OBJECT_BYTES);
            return new GuardAtom.Constant(isTrue, position);
        }
        String clock = name();
        boolean reserved = nameReserved;
        int number = reserved ? NameTable.NONE : useClock(clock, position);
        if (kind() == TgTokenKind.MINUS) {
            difference(clock, position, reserved);
            return null;
        }
        Comparison comparison = comparison();
        constant();
        if (!invariant) {
            if (!constantNatural) {
                hold(constantPosition, TgMessages.CONST, TgMessages.constant(constantText));
            }
            if (builder == null) {
                return null;
            }
            Ext value = value(constantText);
            guards.add(GuardAtom.OBJECT_BYTES + GuardAtom.constantBytes(value));
            return new GuardAtom.ClockComparison(number, comparison, value, position);
        }
        boolean upper = comparison == Comparison.LESS || comparison == Comparison.LESS_OR_EQUAL
                || comparison == Comparison.EQUAL && (!constantNatural || constantText.equals("0"));
        if (!upper && !reserved) {
            hold(position, TgMessages.INVARIANT, TgMessages.invariant(
                    Messages.name(clock) + " " + symbol(comparison) + " " + constantText));
        }
        if (!constantNatural) {
            hold(constantPosition, TgMessages.CONST, TgMessages.constant(constantText));
        }
        if (builder != null) {
            builder.addBound(number, comparison == Comparison.LESS, value(constantText));
        }
        return null;
    }

    /** Reads the rest of a constraint on the difference of two clocks, from its minus sign, and refuses it. */
    private void difference(String clock, Position position, boolean reserved)
            throws ComponentFileError, IOException, EncodingError {
        next();
        Position otherPosition = here();
        String other = name();
        boolean otherReserved = nameReserved;
        Comparison comparison = comparison();
        constant();
        if (!reserved) {
            hold(position, TgMessages.DIAGONAL, TgMessages.diagonal(Messages.name(clock) + " - " + Messages.name(other)
                    + " " + symbol(comparison) + " " + constantText));
        }
        if (!otherReserved) {
            useClock(other, otherPosition);
        }
    }

    private Comparison comparison() throws ComponentFileError, IOException, EncodingError {
        Comparison comparison = switch (kind()) {
            case LESS -> Comparison.LESS;
            case LESS_OR_EQUAL -> Comparison.LESS_OR_EQUAL;
            case EQUAL -> Comparison.EQUAL;
            case GREATER_OR_EQUAL -> Comparison.GREATER_OR_EQUAL;
            case GREATER -> Comparison.GREATER;
            default -> throw unexpected("'<'", "'<='", "'='", "'>='", "'>'");
        };
        next();
        return comparison;
    }

    /** Returns how a component file writes a comparison. */
    private static String symbol(Comparison comparison) {
        return comparison == Comparison.EQUAL ? "=" : comparison.symbol();
    }

    /**
     * Reads a constant: a natural number, or a signed or decimal number, which every use refuses.
     * Sets {@link #constantText}, {@link #constantNatural} and {@link #constantPosition}.
     */
    private void constant() throws ComponentFileError, IOException, EncodingError {
        constantPosition = here();
        if (kind() == TgTokenKind.NUMBER) {
            constantNatural = true;
            constantText = number();
            return;
        }
        constantNatural = false;
        String sign = "";
        if (kind() == TgTokenKind.MINUS || kind() == TgTokenKind.PLUS) {
            sign = kind() == TgTokenKind.MINUS ? "-" : "+";
            next();
        }
        if (kind() == TgTokenKind.NUMBER) {
            checkDigits();
        } else if (kind() != TgTokenKind.DECIMAL) {
            throw unexpected("a number");
        }
        constantText = Messages.name(sign + tokens.text());
        next();
    }

    private static Ext value(String digits) {
        return digits.length() <= 18 ? Ext.of(Long.parseLong(digits)) : Ext.of(new BigInteger(digits));
    }

    /** Returns the number of a clock that is used, and reports the use if it is not declared. */
    private int useClock(String clock, Position position) {
        int number = clocks.find(clock);
        if (number == NameTable.NONE) {
            number = clocks.addUnlisted(clock);
        }
        if (number >= clocks.listedCount()) {
            hold(position, TgMessages.CLOCK_UNDECLARED, TgMessages.clockUndeclared(clock));
        }
        return number;
    }

    // ------------------------------------------------------------------ the end of the file

    /** The checks that need the whole file, at its end. */
    private void checkFile() {
        if (locationsWritten == 0) {
            hold(here(), TgMessages.EMPTY, TgMessages.empty());
        } else if (initialCount > 1) {
            int named = (int) Math.min(initialCount, initialTexts.length);
            hold(secondInitial, TgMessages.INIT, TgMessages.severalInitial(component,
                    Arrays.copyOf(initialTexts, named), initialCount - named));
        } else if (initialCount == 0) {
            initialLocation = locations.find("0");
            if (initialLocation == NameTable.NONE) {
                hold(firstLocation, TgMessages.INIT, TgMessages.noInitial(component));
            }
        }
        for (PendingTarget pending : pendingTargets.view()) {
            meter.tick();
            int target = locations.find(pending.location());
            if (target == NameTable.NONE) {
                hold(pending.position(), TgMessages.LOC, TgMessages.locationMissing(pending.location(), component));
            } else if (builder != null) {
                builder.setTarget(pending.edge(), target);
            }
        }
        checkCount(locationCount, locationsWritten);
        checkCount(edgeCount, edgesWritten);
        checkCount(clockCount, clocksWritten);
        for (Name label : syncNames.view()) {
            meter.tick();
            if (events.find(label.text()) == NameTable.NONE) {
                warn(label.position(), TgMessages.SYNC_UNUSED, TgMessages.syncUnused(label.text(), component));
            }
        }
    }

    private void checkCount(Count count, long found) {
        if (count != null && !count.value().equals(Long.toString(found))) {
            warn(count.position(), TgMessages.COUNT, TgMessages.count(count.directive(), count.value(), found));
        }
    }

    // ------------------------------------------------------------------ diagnostics and names

    /** Holds an error of the static checks; the file gives no automaton any more. */
    private void hold(Position position, String code, String message) {
        fail();
        checks.add(position.error(code, file, message));
    }

    private void warn(Position position, String code, String message) {
        checks.add(TgMessages.warning(position, code, file, message));
    }

    /** Gives up the automaton: the rest of the file is read for its checks and names only. */
    private void fail() {
        failed = true;
        if (builder != null) {
            builder.close();
            builder = null;
        }
    }

    /** Tells whether a word taken as a name is reserved, and reports it if it is. */
    private boolean isReserved(String word, Position position) {
        if (!RESERVED.contains(word)) {
            return false;
        }
        fail();
        sink.report(position.error(TgMessages.RESERVED, file, Messages.reserved(word)));
        return true;
    }

    /** Keeps the first occurrence of a name for the checks across files. */
    private void keep(GrowingList<Name> kept, String text, Position position) {
        names.add(Estimates.nameLeaf(text.length()));
        kept.add(new Name(text, position));
    }

    // ------------------------------------------------------------------ tokens

    private void next() throws ComponentFileError, IOException, EncodingError {
        if (tokens.advance() == TgTokenKind.PRODUCT) {
            throw new ComponentFileError(TgMessages.PRODUCT, here(), TgMessages.product());
        }
    }

    private TgTokenKind kind() {
        return tokens.kind();
    }

    private Position here() {
        return new Position(tokens.line(), tokens.column());
    }

    /** Tells whether the current token can be a name where the words of the structure cannot. */
    private boolean atName() {
        if (kind() != TgTokenKind.WORD) {
            return false;
        }
        for (String word : STRUCTURAL) {
            if (tokens.isWord(word)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Takes a name and returns its text; a word of the structure is none. A reserved word gets its
     * diagnostic before anything after it is read, and sets {@link #nameReserved}.
     */
    private String name() throws ComponentFileError, IOException, EncodingError {
        if (!atName()) {
            throw unexpected("a name");
        }
        String text = tokens.text();
        nameReserved = isReserved(text, here());
        next();
        return text;
    }

    /** Takes a natural number and returns its value in decimal, without leading zeros. */
    private String number() throws ComponentFileError, IOException, EncodingError {
        if (kind() != TgTokenKind.NUMBER) {
            throw unexpected("a number");
        }
        checkDigits();
        String text = tokens.text();
        int zeros = 0;
        while (zeros < text.length() - 1 && text.charAt(zeros) == '0') {
            zeros++;
        }
        next();
        return text.substring(zeros);
    }

    /** Ends the file if the current number has more digits than a number may have. */
    private void checkDigits() throws ComponentFileError {
        if (tokens.digitCount() > Lexer.MAX_DIGITS) {
            throw new ComponentFileError(TgMessages.NUMBER, here(), Messages.numberLength(tokens.digitCount()));
        }
    }

    /** Takes a token of the given kind; {@code others} are what the grammar admits besides it. */
    private void take(TgTokenKind expected, String... others) throws ComponentFileError, IOException, EncodingError {
        if (kind() != expected) {
            throw unexpected(expected(expected.description(), others));
        }
        next();
    }

    /** Returns the names of the tokens that may come next; the first may be null. */
    private static String[] expected(String first, String... others) {
        if (first == null) {
            return others;
        }
        String[] all = Arrays.copyOf(others, others.length + 1);
        all[others.length] = first;
        return all;
    }

    /** Returns the syntax error at the current token, where the grammar admits {@code expected}. */
    private ComponentFileError unexpected(String... expected) {
        String[] sorted = kind() == TgTokenKind.UNCLOSED_COMMENT ? new String[] {"'*/'"} : expected.clone();
        Arrays.sort(sorted);
        return new ComponentFileError(TgMessages.SYNTAX, here(),
                TgMessages.syntax(Messages.alternatives(sorted), tokens.found()));
    }
}
