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

import io.github.joulook.ctphi.core.api.BooleanFormula;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Check;
import io.github.joulook.ctphi.core.api.CheckDeclaration;
import io.github.joulook.ctphi.core.api.CheckOption;
import io.github.joulook.ctphi.core.api.Clause;
import io.github.joulook.ctphi.core.api.Comparison;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.Interval;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Literal;
import io.github.joulook.ctphi.core.api.Member;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.Position;
import io.github.joulook.ctphi.core.api.Positioned;
import io.github.joulook.ctphi.core.api.PropertyTerm;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.core.api.StateAtom;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The parser of a property file: its checks, as written, into the syntax tree of the core. The
 * tree keeps the written structure: every {@code !}, {@code &&} and {@code ||} as written and
 * associated to the left, {@code ranks} as one member with its items, arguments, bounds and
 * intervals as written, and the options in written order with repetitions. Parentheses only
 * group. Boolean formulas are parsed with explicit stacks, so their nesting is not limited by the
 * stack of the thread.
 *
 * <p>The tree of each check is accounted while it is read, by the estimates of {@link Estimates}:
 * the fixed objects of the check, each node with its position, each name and number leaf, each
 * retained list once complete, the {@code Optional} of a written model, and each Boolean formula
 * with the positions of its negations. Parentheses are not kept: while a formula is read, its
 * parse stacks, the position of each pending {@code !} or {@code (} and the arrays of its builder
 * are temporaries in a scratch reservation of the formula, given back once it is built. The
 * reservation of a check goes with it to its declaration; the list of declarations is accounted
 * as a retained list. Each list
 * being built (the options, the names, rank items, spans and offsets of a member, and the checks
 * of the file) is accounted by capacity as a {@link GrowingList} until its retained copy is made.
 */
final class CtpParser extends Parser {

    /** The keywords of the members and raw clauses, which begin a leaf of a check's formula. */
    private static final String[] TERM_KEYWORDS = {"age", "age_idx", "arbitrary", "burst", "card", "clauseI",
        "clauseR", "clauseS", "ec", "insync", "insync_idx", "nn", "oblig", "order", "outsync", "pattern",
        "periodic0", "rank", "ranks", "reaction", "reaction_idx", "reaction_local", "repeat", "repetition0", "se",
        "sd", "sporadic0", "strongsync"};

    /** The keywords of the options. */
    private static final String[] OPTION_KEYWORDS = {"backend", "budget", "kleene", "lms", "names", "reference",
        "time"};

    /** The accounted bytes of the record of a check read, without its slot in the list. */
    static final long READ_BYTES = 24;

    /** The checks read, with their reservations, in file order. */
    private final GrowingList<Read> read;
    /** Accounts the list of checks and their records. */
    private final Reservation list;
    /** Accounts the tree of the check being read; null between checks. */
    private Reservation tree;

    /**
     * A check as read.
     *
     * @param check its tree
     * @param storage the reservation of its tree
     * @param reserved whether it uses a reserved word as a name
     */
    record Read(Check check, Reservation storage, boolean reserved) {
    }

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
    CtpParser(InputStream input, String file, Budget budget, DiagnosticSink sink) {
        super(input, file, budget, sink, Messages.CTP_ENCODING, Messages.CTP_SYNTAX, Messages.CTP_NUMBER,
                Messages.CTP_RESERVED);
        Reservation storage = null;
        boolean made = false;
        try {
            storage = budget.reserve(0);
            beforeConstruction("parser lists");
            this.read = new GrowingList<>(storage, meter);
            this.list = storage;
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

    /**
     * Returns the checks read, in file order, with their reservations; they stay the parser's.
     *
     * @return the checks
     */
    List<Read> checks() {
        return read.view();
    }

    /**
     * Gives up the checks as declarations, with the accounting of their retained list, reserved in
     * {@code target} before the list is made: the caller closes them.
     *
     * @param hasError whether each check, in file order, has an error
     * @param target the reservation that takes the accounting of the list
     * @return the declarations, in file order
     */
    List<CheckDeclaration> takeChecks(boolean[] hasError, Reservation target) {
        // The result is complete before the parser lets go of the checks and their reservations,
        // so that a failure while it is made leaves the parser their only owner.
        long retained = Estimates.list(read.size());
        target.add(retained);
        boolean made = false;
        try {
            // The array of the declarations, from which the retained list is copied.
            list.add(Estimates.ARRAY_HEADER + Estimates.SLOT * read.size());
            CheckDeclaration[] declarations = new CheckDeclaration[read.size()];
            for (int i = 0; i < read.size(); i++) {
                meter.tick();
                declarations[i] = new CheckDeclaration(file, read.get(i).check(), hasError[i], read.get(i).storage());
            }
            meter.add(declarations.length);
            List<CheckDeclaration> result = List.of(declarations);
            made = true;
            read.release();
            list.remove(list.accountedBytes());
            return result;
        } finally {
            if (!made) {
                target.remove(retained);
            }
        }
    }

    /** Closes the reservations of the checks not taken, and everything the parser holds. */
    @Override
    public void close() {
        for (Read check : read.view()) {
            check.storage().close();
        }
        read.release();
        if (tree != null) {
            tree.close();
        }
        list.close();
        super.close();
    }

    /** Accounts more of the tree of the current check. */
    private void charge(long bytes) {
        tree.add(bytes);
    }

    /** Returns an empty list being built, whose slots the tree of the current check accounts. */
    private <E> GrowingList<E> building() {
        return new GrowingList<>(tree, meter);
    }

    /**
     * Returns the retained copy of a list built for the tree: its bytes are reserved before the
     * copy, and the list being built is given back after it. The tree's constructors keep the copy
     * as it is.
     */
    private <E> List<E> retain(GrowingList<E> building) {
        charge(Estimates.list(building.size()));
        meter.add(building.size());
        List<E> copy = List.copyOf(building.view());
        building.release();
        return copy;
    }

    @Override
    void parseFile() throws SyntaxError, IOException, EncodingError {
        while (kind() != TokenKind.END) {
            if (!atWord("check")) {
                throw unexpected(word("check"), TokenKind.END.description());
            }
            list.add(READ_BYTES);
            long reservedBefore = reservedCount;
            tree = budget.reserve(Estimates.CHECK_FIXED + Estimates.NODE);
            Check check = check();
            read.add(new Read(check, tree, reservedCount > reservedBefore));
            tree = null;
        }
    }

    private Check check() throws SyntaxError, IOException, EncodingError {
        Position position = here();
        next();
        Name id = leaf();
        Optional<Name> model = Optional.empty();
        if (atWord("on")) {
            next();
            charge(Estimates.OPTIONAL);
            model = Optional.of(leaf());
        }
        GrowingList<CheckOption> written = building();
        while (kind() != TokenKind.LEFT_BRACE) {
            charge(Estimates.NODE);
            written.add(option(model.isEmpty() && written.isEmpty()));
        }
        List<CheckOption> options = retain(written);
        next();
        BooleanFormula<PropertyTerm> formula = formula(new Terms(), TokenKind.SEMICOLON);
        expect(TokenKind.SEMICOLON);
        expect(TokenKind.RIGHT_BRACE);
        return new Check(position, id, model, options, formula);
    }

    /** Takes a name, accounted as a leaf of the tree. */
    private Name leaf(String... alternatives) throws SyntaxError, IOException, EncodingError {
        charge(Estimates.nameLeaf(tokens.textLength()));
        return name(alternatives);
    }

    private CheckOption option(boolean onAllowed) throws SyntaxError, IOException, EncodingError {
        Position position = here();
        if (atWord("time")) {
            next();
            Position mode = here();
            charge(Estimates.POSITION);
            return new CheckOption.Time(position, choose(CheckOption.Time.Mode.values(), "dense", "integer"), mode);
        }
        if (atWord("backend")) {
            next();
            return new CheckOption.Backend(position, choose(CheckOption.Backend.Engine.values(), "both", "lbl",
                    "obs"));
        }
        if (atWord("budget")) {
            next();
            expect(TokenKind.LEFT_PARENTHESIS);
            Name e = leaf();
            expect(TokenKind.COMMA);
            Name f = leaf();
            expect(TokenKind.RIGHT_PARENTHESIS);
            return new CheckOption.LabellingBudget(position, e, f, natural());
        }
        if (atWord("kleene")) {
            next();
            return new CheckOption.Kleene(position);
        }
        if (atWord("lms")) {
            next();
            return new CheckOption.Lms(position);
        }
        if (atWord("reference")) {
            next();
            return new CheckOption.Reference(position, choose(CheckOption.Reference.Mode.values(), "nondecreasing",
                    "strict"));
        }
        if (atWord("names")) {
            next();
            return new CheckOption.Names(position, choose(CheckOption.Names.Mode.values(), "identity", "raw"));
        }
        String[] expected = new String[OPTION_KEYWORDS.length + (onAllowed ? 2 : 1)];
        for (int i = 0; i < OPTION_KEYWORDS.length; i++) {
            expected[i] = word(OPTION_KEYWORDS[i]);
        }
        expected[OPTION_KEYWORDS.length] = TokenKind.LEFT_BRACE.description();
        if (onAllowed) {
            expected[OPTION_KEYWORDS.length + 1] = word("on");
        }
        throw unexpected(expected);
    }

    /**
     * Takes the word of a constant of an enum, its name in lower case; the words are those names,
     * for the message of an error.
     */
    private <E extends Enum<E>> E choose(E[] values, String... words) throws SyntaxError, IOException,
            EncodingError {
        for (E value : values) {
            String spelled = value.name().toLowerCase(Locale.ROOT);
            if (atWord(spelled)) {
                next();
                return value;
            }
        }
        String[] expected = new String[words.length];
        for (int i = 0; i < words.length; i++) {
            expected[i] = word(words[i]);
        }
        throw unexpected(expected);
    }

    // ------------------------------------------------------------------ Boolean formulas

    /** Reads the atoms of a Boolean formula. */
    private interface Atoms<A extends Positioned> {

        /** Reads one atom at the current token, which is not {@code !} or {@code (}. */
        A read() throws SyntaxError, IOException, EncodingError;

        /** What may begin an atom, for the message of an error. */
        String[] expected();
    }

    /**
     * Reads a Boolean formula over {@code &&}, {@code ||}, {@code !} and parentheses, with explicit
     * stacks: {@code !} binds tighter than {@code &&}, which binds tighter than {@code ||}, and both
     * are associative to the left. The formula ends at the first token after a complete operand,
     * outside parentheses, that is not {@code &&} or {@code ||}; that token must be {@code end},
     * which is left for the caller to read.
     *
     * @param atoms the atoms of the formula
     * @param end the token that follows the formula
     * @return the formula
     */
    private <A extends Positioned> BooleanFormula<A> formula(Atoms<A> atoms, TokenKind end) throws SyntaxError,
            IOException,
            EncodingError {
        // The stacks, the pending positions and the builder's arrays are temporaries of this
        // formula, accounted in its scratch reservation until the formula is built.
        Reservation scratch = budget.reserve(0);
        try {
            BooleanFormula.Builder<A> builder = new BooleanFormula.Builder<>(scratch, meter);
            Stacks stacks = new Stacks(scratch);
            long depth = 0;
            while (true) {
                // An operand: negations and groups, then an atom.
                while (kind() == TokenKind.NOT || kind() == TokenKind.LEFT_PARENTHESIS) {
                    boolean group = kind() == TokenKind.LEFT_PARENTHESIS;
                    stacks.pushPending(group ? GROUP : NOT, here());
                    if (group) {
                        depth++;
                    }
                    next();
                }
                if (kind() != TokenKind.WORD && kind() != TokenKind.HASH && kind() != TokenKind.LOCATION) {
                    String[] own = atoms.expected();
                    String[] expected = Arrays.copyOf(own, own.length + 2);
                    expected[own.length] = TokenKind.NOT.description();
                    expected[own.length + 1] = TokenKind.LEFT_PARENTHESIS.description();
                    throw unexpected(expected);
                }
                stacks.pushOperand(builder.atom(atoms.read()));
                // After an operand: close groups, apply negations, and take a binary operator.
                while (true) {
                    while (stacks.topOperator() == NOT) {
                        // The position of a negation now belongs to the formula.
                        Position position = stacks.popPending(tree);
                        stacks.replaceOperand(builder.not(stacks.topOperand(), position));
                    }
                    if (kind() == TokenKind.RIGHT_PARENTHESIS && depth > 0) {
                        while (stacks.topOperator() != GROUP) {
                            stacks.reduce(builder);
                        }
                        // A grouping parenthesis is not kept: its entry and position are dropped.
                        stacks.popPending(null);
                        depth--;
                        next();
                    } else {
                        break;
                    }
                }
                int binary;
                if (kind() == TokenKind.AND) {
                    binary = AND;
                } else if (kind() == TokenKind.OR) {
                    binary = OR;
                } else if (depth > 0) {
                    throw unexpected(TokenKind.AND.description(), TokenKind.OR.description(),
                            TokenKind.RIGHT_PARENTHESIS.description());
                } else if (kind() != end) {
                    throw unexpected(TokenKind.AND.description(), TokenKind.OR.description(), end.description());
                } else {
                    while (stacks.topOperator() >= 0) {
                        stacks.reduce(builder);
                    }
                    return builder.build(tree);
                }
                while (stacks.topOperator() >= 0 && stacks.topOperator() != GROUP
                        && (stacks.topOperator() == AND || binary == OR)) {
                    stacks.reduce(builder);
                }
                stacks.pushBinary(binary);
                next();
            }
        } finally {
            scratch.close();
        }
    }

    /**
     * The parse stacks of one formula, accounted in its scratch reservation: the operator stack 12
     * bytes per slot of capacity (the operator and the slot of its position) and 32 per pending
     * {@code !} or {@code (} for its position, the operand stack 4 per slot of capacity. Both grow
     * by the growth protocol.
     */
    private final class Stacks {

        private final Reservation scratch;
        private int[] operators = new int[0];
        private Position[] positions = new Position[0];
        private int operatorCount;
        private int[] operands = new int[0];
        private int operandCount;

        Stacks(Reservation scratch) {
            this.scratch = scratch;
        }

        /** Returns the operator on top, or -1 if there is none. */
        int topOperator() {
            return operatorCount == 0 ? -1 : operators[operatorCount - 1];
        }

        /** Pushes a {@code !} or a {@code (}, accounting its position. */
        void pushPending(int operator, Position position) {
            scratch.add(Estimates.POSITION);
            boolean pushed = false;
            try {
                pushOperator(operator, position);
                pushed = true;
            } finally {
                if (!pushed) {
                    scratch.remove(Estimates.POSITION);
                }
            }
        }

        /**
         * Pops the pending {@code !} or {@code (} on top and returns its position; its accounting
         * moves to {@code keeper}, or is given back if {@code keeper} is null.
         */
        Position popPending(Reservation keeper) {
            if (keeper == null) {
                scratch.remove(Estimates.POSITION);
            } else {
                scratch.moveTo(keeper, Estimates.POSITION);
            }
            operatorCount--;
            Position position = positions[operatorCount];
            positions[operatorCount] = null;
            return position;
        }

        void pushBinary(int operator) {
            pushOperator(operator, null);
        }

        void pushOperand(int node) {
            if (operandCount == operands.length) {
                int larger = larger(operandCount);
                scratch.add(OPERAND_SLOT_BYTES * larger);
                boolean grown = false;
                try {
                    meter.add(operandCount);
                    operands = Arrays.copyOf(operands, larger);
                    grown = true;
                } finally {
                    if (!grown) {
                        scratch.remove(OPERAND_SLOT_BYTES * larger);
                    }
                }
                scratch.remove(OPERAND_SLOT_BYTES * operandCount);
            }
            operands[operandCount++] = node;
        }

        int topOperand() {
            return operands[operandCount - 1];
        }

        void replaceOperand(int node) {
            operands[operandCount - 1] = node;
        }

        /** Applies the binary operator on top to the two topmost operands. */
        <A extends Positioned> void reduce(BooleanFormula.Builder<A> builder) {
            int operator = operators[--operatorCount];
            int left = operands[operandCount - 2];
            int right = operands[operandCount - 1];
            operands[operandCount - 2] = operator == AND ? builder.and(left, right) : builder.or(left, right);
            operandCount--;
        }

        private void pushOperator(int operator, Position position) {
            if (operatorCount == operators.length) {
                int larger = larger(operatorCount);
                scratch.add(OPERATOR_SLOT_BYTES * larger);
                boolean grown = false;
                try {
                    meter.add(2L * operatorCount);
                    int[] grownOperators = Arrays.copyOf(operators, larger);
                    Position[] grownPositions = Arrays.copyOf(positions, larger);
                    operators = grownOperators;
                    positions = grownPositions;
                    grown = true;
                } finally {
                    if (!grown) {
                        scratch.remove(OPERATOR_SLOT_BYTES * larger);
                    }
                }
                scratch.remove(OPERATOR_SLOT_BYTES * operatorCount);
            }
            positions[operatorCount] = position;
            operators[operatorCount++] = operator;
        }

        private int larger(int length) {
            if (length >= GrowingList.MAX_CAPACITY) {
                throw new LimitExceeded(LimitExceeded.Kind.MEMORY,
                        "a formula nests more than " + GrowingList.MAX_CAPACITY + " operators");
            }
            return length == 0 ? FIRST_STACK : (int) Math.min(GrowingList.MAX_CAPACITY, 2L * length);
        }
    }

    /** The accounted bytes of a slot of the operator stack: the operator and its position's slot. */
    static final long OPERATOR_SLOT_BYTES = 4 + 8;
    /** The accounted bytes of a slot of the operand stack. */
    static final long OPERAND_SLOT_BYTES = 4;
    /** The first capacity of each stack. */
    static final int FIRST_STACK = 16;

    private static final int NOT = 0;
    private static final int AND = 1;
    private static final int OR = 2;
    private static final int GROUP = 3;

    // ------------------------------------------------------------------ members and clauses

    /** The leaves of a check's formula. */
    private final class Terms implements Atoms<PropertyTerm> {

        @Override
        public PropertyTerm read() throws SyntaxError, IOException, EncodingError {
            return term();
        }

        @Override
        public String[] expected() {
            String[] expected = new String[TERM_KEYWORDS.length];
            for (int i = 0; i < expected.length; i++) {
                expected[i] = word(TERM_KEYWORDS[i]);
            }
            return expected;
        }
    }

    private PropertyTerm term() throws SyntaxError, IOException, EncodingError {
        Position at = here();
        String keyword = kind() == TokenKind.WORD ? tokens.text() : "";
        if (!Arrays.asList(TERM_KEYWORDS).contains(keyword)) {
            throw unexpected(new Terms().expected());
        }
        charge(Estimates.NODE);
        next();
        if (keyword.equals("ranks")) {
            expect(TokenKind.LEFT_BRACE);
            GrowingList<Member.RankItem> items = building();
            do {
                charge(Estimates.NODE);
                items.add(rankItem());
            } while (accept(TokenKind.SEMICOLON));
            if (kind() != TokenKind.RIGHT_BRACE) {
                throw unexpected(TokenKind.SEMICOLON.description(), TokenKind.RIGHT_BRACE.description());
            }
            List<Member.RankItem> retained = retain(items);
            next();
            return new Member.Ranks(at, retained);
        }
        expect(TokenKind.LEFT_PARENTHESIS);
        PropertyTerm term = switch (keyword) {
            case "sd" -> new Member.Sd(at, nameComma(), leaf(), commaLower(), commaUpper());
            case "order" -> new Member.Order(at, nameComma(), leaf());
            case "strongsync" -> new Member.StrongSync(at, names(), tolerance());
            case "rank", "oblig", "nn", "card" -> rankArguments(keyword, at);
            case "reaction_idx" -> new Member.ReactionIdx(at, nameComma(), leaf(), commaLower(), commaUpper());
            case "age_idx" -> new Member.AgeIdx(at, nameComma(), leaf(), commaLower(), commaUpper());
            case "insync_idx" -> new Member.InsyncIdx(at, names(), nameSemicolon(), tolerance());
            case "repeat" -> new Member.Repeat(at, nameComma(), naturalComma(), upperNaturalComma(), natural());
            case "arbitrary" -> new Member.Arbitrary(at, nameSemicolon(), spans());
            case "burst" -> new Member.Burst(at, nameComma(), naturalComma(), naturalComma(), natural());
            case "repetition0" -> new Member.Repetition0(at, nameComma(), naturalComma(), upperNaturalComma(),
                    natural());
            case "sporadic0" -> new Member.Sporadic0(at, nameComma(), naturalComma(), upperNaturalComma(),
                    natural());
            case "periodic0" -> new Member.Periodic0(at, nameComma(), naturalComma(), natural());
            case "pattern" -> new Member.Pattern(at, nameComma(), naturalSemicolon(), offsets(), naturalComma(),
                    natural());
            case "se" -> new Member.Se(at, leaf());
            case "ec" -> new Member.Ec(at, nameComma(), leaf());
            case "reaction" -> new Member.Reaction(at, nameComma(), leaf(), commaLower(), commaUpper());
            case "age" -> new Member.Age(at, nameComma(), leaf(), commaLower(), commaUpper());
            case "outsync" -> new Member.Outsync(at, nameSemicolon(), names(), tolerance());
            case "insync" -> new Member.Insync(at, names(), nameSemicolon(), tolerance());
            case "reaction_local" -> new Member.ReactionLocal(at, nameComma(), leaf(), commaLower(), commaUpper());
            case "clauseI" -> new Clause.ClauseI(at, nameComma(), nameSemicolon(),
                    formula(new StateAtoms(), TokenKind.RIGHT_PARENTHESIS));
            case "clauseR" -> clauseR(at);
            default -> clauseS(at);
        };
        expect(TokenKind.RIGHT_PARENTHESIS);
        return term;
    }

    private Member.RankItem rankItem() throws SyntaxError, IOException, EncodingError {
        Position at = here();
        for (String keyword : List.of("card", "nn", "oblig", "rank")) {
            if (atWord(keyword)) {
                next();
                expect(TokenKind.LEFT_PARENTHESIS);
                Member.RankItem item = rankArguments(keyword, at);
                expect(TokenKind.RIGHT_PARENTHESIS);
                return item;
            }
        }
        throw unexpected(word("card"), word("nn"), word("oblig"), word("rank"));
    }

    /** Reads the arguments of a rank item after its opening parenthesis. */
    private Member.RankItem rankArguments(String keyword, Position at) throws SyntaxError, IOException,
            EncodingError {
        return switch (keyword) {
            case "rank" -> new Member.Rank(at, nameSemicolon(), nameComma(), nameSemicolon(), signedInterval());
            case "oblig" -> {
                Name e = leaf();
                expect(TokenKind.ARROW);
                yield new Member.Oblig(at, e, nameComma(), signedInterval());
            }
            case "nn" -> new Member.Nn(at, nameComma(), nameComma(), signedInterval());
            default -> {
                Name g = leaf();
                expect(TokenKind.LESS_OR_EQUAL);
                yield new Member.Card(at, g, leaf());
            }
        };
    }

    private Clause.ClauseR clauseR(Position at) throws SyntaxError, IOException, EncodingError {
        Name e = nameComma();
        Name f = nameSemicolon();
        BooleanFormula<StateAtom> trigger = field("trigger", true);
        BooleanFormula<StateAtom> skip = field("skip", true);
        BooleanFormula<StateAtom> left = field("left", true);
        expectWord("within");
        Interval within = logicInterval();
        expect(TokenKind.SEMICOLON);
        BooleanFormula<StateAtom> target = field("target", false);
        return new Clause.ClauseR(at, e, f, trigger, skip, left, within, target);
    }

    private Clause.ClauseS clauseS(Position at) throws SyntaxError, IOException, EncodingError {
        Name e = nameComma();
        Name f = nameSemicolon();
        BooleanFormula<StateAtom> trigger = field("trigger", true);
        BooleanFormula<StateAtom> skip = field("skip", true);
        expectWord("within");
        return new Clause.ClauseS(at, e, f, trigger, skip, oneSided());
    }

    /** Reads a keyword field of a clause and its formula, and the semicolon after it if asked. */
    private BooleanFormula<StateAtom> field(String keyword, boolean semicolon) throws SyntaxError, IOException,
            EncodingError {
        expectWord(keyword);
        BooleanFormula<StateAtom> formula = formula(new StateAtoms(),
                semicolon ? TokenKind.SEMICOLON : TokenKind.RIGHT_PARENTHESIS);
        if (semicolon) {
            expect(TokenKind.SEMICOLON);
        }
        return formula;
    }

    /** The atoms of the state formulas of raw clauses. */
    private final class StateAtoms implements Atoms<StateAtom> {

        @Override
        public StateAtom read() throws SyntaxError, IOException, EncodingError {
            Position at = here();
            if (kind() == TokenKind.HASH) {
                charge(Estimates.NODE);
                next();
                Name left = leaf();
                Comparison comparison = comparison();
                if (kind() == TokenKind.FREEZE_VARIABLE) {
                    next();
                    return new StateAtom.FreezeComparison(at, left, comparison);
                }
                if (kind() != TokenKind.HASH) {
                    throw unexpected(TokenKind.HASH.description(), TokenKind.FREEZE_VARIABLE.description());
                }
                next();
                return new StateAtom.CountComparison(at, left, comparison, leaf());
            }
            if (kind() == TokenKind.LOCATION) {
                checkDigits();
                String text = tokens.text();
                int sign = text.indexOf('@');
                String digits = text.substring(sign + 1);
                charge(Estimates.NODE + Estimates.string(sign) + Estimates.EXT + bigValueBytes(digits));
                Ext location = digits.length() <= 18 ? Ext.of(Long.parseLong(digits)) : Ext.of(new BigInteger(digits));
                next();
                return new StateAtom.Location(at, text.substring(0, sign), location);
            }
            if (atWord("true") || atWord("false")) {
                boolean value = atWord("true");
                charge(Estimates.NODE);
                next();
                return new StateAtom.Constant(at, value);
            }
            // A proposition has no position of its own: its name's is used.
            charge(Estimates.OBJECT);
            return new StateAtom.Proposition(leaf());
        }

        @Override
        public String[] expected() {
            return new String[] {TokenKind.HASH.description(), TokenKind.LOCATION.description(),
                TokenKind.WORD.description()};
        }
    }

    private Comparison comparison() throws SyntaxError, IOException, EncodingError {
        Comparison comparison = switch (kind()) {
            case LESS -> Comparison.LESS;
            case LESS_OR_EQUAL -> Comparison.LESS_OR_EQUAL;
            case EQUAL -> Comparison.EQUAL;
            case GREATER_OR_EQUAL -> Comparison.GREATER_OR_EQUAL;
            case GREATER -> Comparison.GREATER;
            default -> throw unexpected(TokenKind.LESS.description(), TokenKind.LESS_OR_EQUAL.description(),
                    TokenKind.EQUAL.description(), TokenKind.GREATER_OR_EQUAL.description(),
                    TokenKind.GREATER.description());
        };
        next();
        return comparison;
    }

    // ------------------------------------------------------------------ arguments

    private Name nameComma() throws SyntaxError, IOException, EncodingError {
        Name name = leaf();
        expect(TokenKind.COMMA);
        return name;
    }

    private Name nameSemicolon() throws SyntaxError, IOException, EncodingError {
        Name name = leaf();
        expect(TokenKind.SEMICOLON);
        return name;
    }

    /** Reads names separated by commas up to the semicolon that ends them, which it takes. */
    private List<Name> names() throws SyntaxError, IOException, EncodingError {
        GrowingList<Name> names = building();
        do {
            names.add(leaf());
        } while (accept(TokenKind.COMMA));
        endOfList(TokenKind.SEMICOLON);
        return retain(names);
    }

    /** Takes a comma, then a lower bound: an integer or {@code -inf}. */
    private Literal commaLower() throws SyntaxError, IOException, EncodingError {
        expect(TokenKind.COMMA);
        if (kind() == TokenKind.MINUS_INFINITY) {
            return minusInfinity();
        }
        return integer(TokenKind.MINUS_INFINITY.description());
    }

    /** Takes a comma, then an upper bound: an integer or {@code inf}. */
    private Literal commaUpper() throws SyntaxError, IOException, EncodingError {
        expect(TokenKind.COMMA);
        if (atWord("inf")) {
            return infinity();
        }
        return integer(word("inf"));
    }

    /** Takes an integer: a natural or a negative number. */
    private Literal integer(String... alternatives) throws SyntaxError, IOException, EncodingError {
        if (kind() != TokenKind.NUMBER && kind() != TokenKind.NEGATIVE_NUMBER) {
            String[] expected = Arrays.copyOf(alternatives, alternatives.length + 2);
            expected[alternatives.length] = TokenKind.NUMBER.description();
            expected[alternatives.length + 1] = TokenKind.NEGATIVE_NUMBER.description();
            throw unexpected(expected);
        }
        return number();
    }

    /**
     * Takes the current number token as a literal, accounted as a leaf. The number's length is
     * checked before its digits are measured or converted.
     */
    private Literal number() throws SyntaxError, IOException, EncodingError {
        checkDigits();
        charge(Estimates.NUMBER_LEAF + bigValueBytes(tokens.text()));
        Literal literal = new Literal(numberValue(), here());
        next();
        return literal;
    }

    /**
     * Returns the estimate of the {@code BigInteger} of a written integer, 0 if it fits a
     * {@code long}. The caller has checked the number's length, so the conversion here is bounded.
     */
    private static long bigValueBytes(String digits) {
        if (digits.length() <= 18) {
            return 0;
        }
        BigInteger value = new BigInteger(digits);
        return value.bitLength() < Long.SIZE ? 0 : Estimates.bigValue(value);
    }

    private Literal infinity() throws IOException, EncodingError {
        charge(Estimates.INFINITY_LEAF);
        Literal literal = new Literal(Ext.POS_INF, here());
        next();
        return literal;
    }

    private Literal minusInfinity() throws IOException, EncodingError {
        charge(Estimates.INFINITY_LEAF);
        Literal literal = new Literal(Ext.NEG_INF, here());
        next();
        return literal;
    }

    /** Takes a natural number. */
    private Literal natural(String... alternatives) throws SyntaxError, IOException, EncodingError {
        if (kind() != TokenKind.NUMBER) {
            String[] expected = Arrays.copyOf(alternatives, alternatives.length + 1);
            expected[alternatives.length] = TokenKind.NUMBER.description();
            throw unexpected(expected);
        }
        return number();
    }

    /** Takes a natural number or {@code inf}. */
    private Literal naturalOrInfinity() throws SyntaxError, IOException, EncodingError {
        return atWord("inf") ? infinity() : natural(word("inf"));
    }

    private Literal naturalComma() throws SyntaxError, IOException, EncodingError {
        Literal literal = natural();
        expect(TokenKind.COMMA);
        return literal;
    }

    private Literal naturalSemicolon() throws SyntaxError, IOException, EncodingError {
        Literal literal = natural();
        expect(TokenKind.SEMICOLON);
        return literal;
    }

    private Literal upperNaturalComma() throws SyntaxError, IOException, EncodingError {
        Literal literal = naturalOrInfinity();
        expect(TokenKind.COMMA);
        return literal;
    }

    /** Reads a tolerance, a natural number or {@code inf}. */
    private Literal tolerance() throws SyntaxError, IOException, EncodingError {
        return naturalOrInfinity();
    }

    /** Reads the offsets of {@code pattern} and the semicolon after them. */
    private List<Literal> offsets() throws SyntaxError, IOException, EncodingError {
        GrowingList<Literal> offsets = building();
        do {
            offsets.add(natural());
        } while (accept(TokenKind.COMMA));
        endOfList(TokenKind.SEMICOLON);
        return retain(offsets);
    }

    /** Reads the spans of {@code arbitrary}, up to its closing parenthesis, which it leaves. */
    private List<Member.Span> spans() throws SyntaxError, IOException, EncodingError {
        GrowingList<Member.Span> spans = building();
        do {
            charge(Estimates.NODE);
            Position at = expect(TokenKind.LEFT_PARENTHESIS);
            Literal min = naturalComma();
            Literal max = naturalOrInfinity();
            expect(TokenKind.RIGHT_PARENTHESIS);
            spans.add(new Member.Span(at, min, max));
        } while (accept(TokenKind.COMMA));
        return retain(spans);
    }

    // ------------------------------------------------------------------ intervals

    /** Takes {@code empty}, if it is the current token. */
    private Interval empty() throws IOException, EncodingError {
        charge(Estimates.NODE);
        Interval empty = new Interval.Empty(here());
        next();
        return empty;
    }

    /**
     * Reads a signed interval: {@code empty}, or {@code (-inf} or an opening bracket and an
     * integer, a comma, and an integer with a closing bracket or {@code inf)}.
     */
    private Interval signedInterval() throws SyntaxError, IOException, EncodingError {
        if (atWord("empty")) {
            return empty();
        }
        Position at = here();
        boolean lowerClosed = opening(true);
        Literal lower;
        if (!lowerClosed && kind() == TokenKind.MINUS_INFINITY) {
            lower = minusInfinity();
        } else {
            lower = lowerClosed ? integer() : integer(TokenKind.MINUS_INFINITY.description());
        }
        expect(TokenKind.COMMA);
        if (atWord("inf")) {
            Literal upper = infinity();
            expect(TokenKind.RIGHT_PARENTHESIS);
            return new Interval.Bounded(at, lower, lowerClosed, upper, false);
        }
        Literal upper = integer(word("inf"));
        return new Interval.Bounded(at, lower, lowerClosed, upper, closing());
    }

    /**
     * Reads an interval of the logic over the naturals: {@code empty}, or an opening bracket, a
     * natural number, a comma, and a natural number with a closing bracket or {@code inf)}.
     */
    private Interval logicInterval() throws SyntaxError, IOException, EncodingError {
        if (atWord("empty")) {
            return empty();
        }
        Position at = here();
        boolean lowerClosed = opening(true);
        Literal lower = naturalComma();
        if (atWord("inf")) {
            Literal upper = infinity();
            expect(TokenKind.RIGHT_PARENTHESIS);
            return new Interval.Bounded(at, lower, lowerClosed, upper, false);
        }
        Literal upper = natural(word("inf"));
        return new Interval.Bounded(at, lower, lowerClosed, upper, closing());
    }

    /**
     * Reads the interval of {@code clauseS}: {@code [n,m)}, {@code [n,m]}, {@code (n,inf)} or
     * {@code [n,inf)}.
     */
    private Interval oneSided() throws SyntaxError, IOException, EncodingError {
        Position at = here();
        boolean lowerClosed = opening(false);
        Literal lower = naturalComma();
        if (atWord("inf")) {
            Literal upper = infinity();
            expect(TokenKind.RIGHT_PARENTHESIS);
            return new Interval.Bounded(at, lower, lowerClosed, upper, false);
        }
        if (!lowerClosed) {
            throw unexpected(word("inf"));
        }
        Literal upper = natural(word("inf"));
        return new Interval.Bounded(at, lower, true, upper, closing());
    }

    /**
     * Takes the opening bracket or parenthesis of an interval, which it accounts as a node;
     * returns whether it is a bracket.
     *
     * @param emptyAllowed whether {@code empty} may stand in place of the interval, and so is
     *     listed among the expected alternatives when neither bracket follows
     */
    private boolean opening(boolean emptyAllowed) throws SyntaxError, IOException, EncodingError {
        if (kind() != TokenKind.LEFT_BRACKET && kind() != TokenKind.LEFT_PARENTHESIS) {
            if (emptyAllowed) {
                throw unexpected(TokenKind.LEFT_BRACKET.description(), TokenKind.LEFT_PARENTHESIS.description(),
                        word("empty"));
            }
            throw unexpected(TokenKind.LEFT_BRACKET.description(), TokenKind.LEFT_PARENTHESIS.description());
        }
        charge(Estimates.NODE);
        boolean closed = kind() == TokenKind.LEFT_BRACKET;
        next();
        return closed;
    }

    /** Takes a closing bracket or parenthesis; returns whether it is a bracket. */
    private boolean closing() throws SyntaxError, IOException, EncodingError {
        if (kind() != TokenKind.RIGHT_BRACKET && kind() != TokenKind.RIGHT_PARENTHESIS) {
            throw unexpected(TokenKind.RIGHT_BRACKET.description(), TokenKind.RIGHT_PARENTHESIS.description());
        }
        boolean closed = kind() == TokenKind.RIGHT_BRACKET;
        next();
        return closed;
    }
}
