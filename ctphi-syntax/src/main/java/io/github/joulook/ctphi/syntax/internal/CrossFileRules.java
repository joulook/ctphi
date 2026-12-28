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
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.InvalidDeclaration;
import io.github.joulook.ctphi.core.api.Member;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.core.api.Position;
import io.github.joulook.ctphi.core.api.PropertyTerm;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.core.api.StateAtom;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;

/**
 * The static checks that need all inputs, run once every input has been parsed to its end: a
 * declaration name repeated in a later model file, the model of each check, and the names, the
 * time domain, the causal members and the option {@code names} of each check against its model.
 *
 * <p>Overlaps: a name that is a reserved word got its own diagnostic while it was parsed and gets
 * none here; a name declared as a proposition in a place that needs an event gets only the
 * diagnostic that says so; a check whose model is not resolved, or whose model is a declaration
 * this build does not implement, gets nothing beyond the diagnostic of its {@code on}.
 *
 * <p>For a network the rules that look only at the kind of the model apply. Its names are not looked
 * up, and dense time is written for networks.
 *
 * <p>Accounting, each map or set charged an allowance for its tables of 416 bytes once and each
 * family through one charging method: per distinct declaration name 96 bytes for its map entry
 * and 8 for its slot in the array copy of the list of distinct names, and that list's slots by
 * capacity as the list grows; per invalid
 * declaration that a check uses, a map entry, the header of its sorted index and 4 bytes per name
 * of its vocabulary; per budget pair of a check a set entry of 72 bytes and its key; all of it
 * given back on return, whatever is thrown. The result keeps 144 bytes for its object, its
 * reservation and the headers of its arrays, and 9 bytes per check. Work: linear in
 * the declarations, checks and name uses, apart from {@code O(log P)} comparisons per name lookup
 * in a model of {@code P} names and {@code O(P log P)} for sorting the index of an invalid
 * declaration.
 */
public final class CrossFileRules {

    /** The bytes the result keeps per check: a reference to its model and a flag. */
    static final long CHECK_BYTES = 9;

    /** The fixed bytes of the result: its object, its reservation and the headers of its two arrays. */
    static final long RESULT_BYTES = Estimates.OBJECT + Estimates.RESERVATION + 2 * Estimates.ARRAY_HEADER;

    /**
     * What the step found per check, in file order.
     *
     * @param models the model each check resolves to, or null where it does not resolve
     * @param errors per check, whether an error names it or a token inside it, from parsing to
     *     this step
     * @param storage the reservation of the two arrays, owned by the caller
     */
    public record Outcome(ModelDeclaration[] models, boolean[] errors, Reservation storage) {
    }

    /** The earliest declaration of a name, and the last model file that declared it. */
    private static final class Entry {
        private final ModelDeclaration earliest;
        private int lastFile;

        private Entry(ModelDeclaration earliest, int lastFile) {
            this.earliest = earliest;
            this.lastFile = lastFile;
        }
    }

    private final Budget budget;
    private final DiagnosticSink sink;
    private final Budget.Meter meter;
    private final Reservation scratch;
    private final Map<InvalidDeclaration, int[]> sortedVocabularies = new IdentityHashMap<>();
    private String file;
    private String checkName;
    private boolean failed;

    private CrossFileRules(Budget budget, DiagnosticSink sink) {
        this.budget = budget;
        this.sink = sink;
        this.meter = budget.meter();
        this.scratch = budget.reserve(0);
    }

    /**
     * Runs the step over the declarations of the model files, in command-line order, and the
     * checks of the property file. Each diagnostic goes to the sink as it is found.
     *
     * @param modelFiles the declarations of each model file, in command-line order
     * @param checks the checks of the property file, in file order
     * @param budget the budget, polled and charged
     * @param sink the sink
     * @return what the step found per check
     * @throws io.github.joulook.ctphi.core.api.LimitExceeded if a limit is reached
     * @throws io.github.joulook.ctphi.core.api.Interrupted if the budget is interrupted
     */
    public static Outcome run(List<List<ModelDeclaration>> modelFiles, List<CheckDeclaration> checks, Budget budget,
            DiagnosticSink sink) {
        CrossFileRules rules = new CrossFileRules(budget, sink);
        try {
            return rules.apply(modelFiles, checks);
        } finally {
            rules.scratch.close();
        }
    }

    /**
     * Reports each declaration whose name an earlier model file declares too, and nothing else: the
     * part of {@link #run} that needs no checks.
     *
     * @param modelFiles the declarations of each model file, in command-line order
     * @param budget the budget, polled and charged; all is given back on return
     * @param sink the sink
     * @throws io.github.joulook.ctphi.core.api.LimitExceeded if a limit is reached
     * @throws io.github.joulook.ctphi.core.api.Interrupted if the budget is interrupted
     */
    public static void declarations(List<List<ModelDeclaration>> modelFiles, Budget budget, DiagnosticSink sink) {
        CrossFileRules rules = new CrossFileRules(budget, sink);
        try {
            rules.declare(modelFiles, new HashMap<>());
        } finally {
            rules.scratch.close();
        }
    }

    private Outcome apply(List<List<ModelDeclaration>> modelFiles, List<CheckDeclaration> checks) {
        chargeIndexMap(Estimates.TABLE_ALLOWANCE);
        Map<String, Entry> declared = new HashMap<>();
        GrowingList<String> modelNames = declare(modelFiles, declared);
        Reservation storage = budget.reserve(RESULT_BYTES + CHECK_BYTES * checks.size());
        boolean handedOver = false;
        try {
            ModelDeclaration[] models = new ModelDeclaration[checks.size()];
            boolean[] errors = new boolean[checks.size()];
            String[] names = modelNames.view().toArray(new String[0]);
            for (int index = 0; index < checks.size(); index++) {
                meter.tick();
                CheckDeclaration declaration = checks.get(index);
                file = declaration.file();
                checkName = declaration.check().id().text();
                failed = false;
                ModelDeclaration model = resolve(declaration.check(), declared, names);
                models[index] = model;
                if (model instanceof DtgDeclaration || model instanceof InvalidDeclaration
                        || model instanceof NetworkDeclaration) {
                    names(declaration.check(), model);
                }
                errors[index] = declaration.hasError() || failed;
            }
            Outcome outcome = new Outcome(models, errors, storage);
            handedOver = true;
            return outcome;
        } finally {
            if (!handedOver) {
                storage.close();
            }
        }
    }

    /**
     * Puts the declarations of all files into a map by their names, reports each name that is declared
     * in two files, and returns the distinct names in the order in which they are first declared.
     */
    private GrowingList<String> declare(List<List<ModelDeclaration>> modelFiles, Map<String, Entry> declared) {
        chargeNameMap(Estimates.TABLE_ALLOWANCE);
        GrowingList<String> modelNames = new GrowingList<>(scratch, meter);
        for (int index = 0; index < modelFiles.size(); index++) {
            for (ModelDeclaration declaration : modelFiles.get(index)) {
                meter.tick();
                Name name = declaration.name();
                Entry entry = declared.get(name.text());
                if (entry == null) {
                    // The map entry and the name's slot in the array of names for messages; its
                    // slot in the list of distinct names is accounted by capacity.
                    chargeNameMap(Estimates.MAP_ENTRY + Estimates.SLOT);
                    declared.put(name.text(), new Entry(declaration, index));
                    modelNames.add(name.text());
                } else {
                    if (entry.lastFile != index && !Parser.isReserved(name)) {
                        sink.report(name.position().error(Messages.CTM_NAME_DUP, declaration.file(),
                                Messages.declarationInTwoFiles(name.text(), entry.earliest.file(), declaration.file())));
                    }
                    entry.lastFile = index;
                }
            }
        }
        return modelNames;
    }

    /** Resolves the model of a check, or reports why it does not resolve and returns null. */
    private ModelDeclaration resolve(Check check, Map<String, Entry> declared, String[] modelNames) {
        if (check.model().isPresent()) {
            Name model = check.model().get();
            if (Parser.isReserved(model)) {
                return null;
            }
            Entry entry = declared.get(model.text());
            if (entry == null) {
                error(model.position(), Messages.CTP_ON, Messages.noSuchModel(checkName, model.text(), modelNames));
                return null;
            }
            return entry.earliest;
        }
        if (modelNames.length == 1) {
            return declared.get(modelNames[0]).earliest;
        }
        if (!Parser.isReserved(check.id())) {
            error(check.id().position(), Messages.CTP_ON,
                    modelNames.length == 0 ? Messages.noModel(checkName) : Messages.nameTheModel(checkName));
        } else {
            failed = true;
        }
        return null;
    }

    /** Checks the names, the time domain, the causal members and the option names of a check. */
    private void names(Check check, ModelDeclaration model) {
        boolean timeSeen = false;
        boolean namesSeen = false;
        // The effective budgets: a budget repeating the unordered pair of an earlier one, an equal
        // pair included, has its diagnostic already and is otherwise ignored.
        Set<String> pairs = new HashSet<>();
        long pairBytes = 0;
        try {
            chargePairSet(Estimates.TABLE_ALLOWANCE);
            pairBytes += Estimates.TABLE_ALLOWANCE;
            for (CheckOption option : check.options()) {
                meter.tick();
                if (option instanceof CheckOption.LabellingBudget pair) {
                    String e = pair.e().text();
                    String f = pair.f().text();
                    // Charged from the two lengths before the key is made; given back below.
                    long bytes = CheckRules.pairBytes(e.length(), f.length());
                    chargePairSet(bytes);
                    pairBytes += bytes;
                    String key = CheckRules.pairKey(e, f);
                    if (!pairs.add(key)) {
                        continue;
                    }
                    event(pair.e(), model);
                    event(pair.f(), model);
                } else if (option instanceof CheckOption.Time time && !timeSeen) {
                    timeSeen = true;
                    if (time.mode() == CheckOption.Time.Mode.DENSE && !isNetwork(model)) {
                        error(time.modePosition(), Messages.CTP_DENSE,
                                Messages.denseNeedsNetwork(checkName, model.name().text(), model.kind().keyword()));
                    }
                } else if (option instanceof CheckOption.Names names && !namesSeen) {
                    namesSeen = true;
                    error(names.position(), Messages.CTP_OPTION,
                            Messages.namesNeedsRdtg(checkName, model.name().text(), model.kind().keyword()));
                }
            }
        } finally {
            scratch.remove(pairBytes);
        }
        BooleanFormula<PropertyTerm> formula = check.formula();
        for (int node = 0; node < formula.size(); node++) {
            meter.tick();
            if (formula.operator(node) == BooleanFormula.Operator.ATOM) {
                PropertyTerm term = formula.atom(node);
                if (term instanceof Member.Ranks ranks) {
                    for (Member.RankItem item : ranks.items()) {
                        meter.tick();
                        term(item, model);
                    }
                } else {
                    term(term, model);
                }
            }
        }
    }

    private void term(PropertyTerm term, ModelDeclaration model) {
        if (term instanceof Clause clause) {
            event(clause.e(), model);
            event(clause.f(), model);
            if (clause instanceof Clause.ClauseI i) {
                stateFormula(i.formula(), model);
            } else if (clause instanceof Clause.ClauseR r) {
                stateFormula(r.trigger(), model);
                stateFormula(r.skip(), model);
                stateFormula(r.left(), model);
                stateFormula(r.target(), model);
            } else if (clause instanceof Clause.ClauseS s) {
                stateFormula(s.trigger(), model);
                stateFormula(s.skip(), model);
            }
            return;
        }
        if (isCausal(term)) {
            error(term.position(), Messages.CTP_CAUSAL,
                    Messages.causalNeedsRdtg(checkName, ((Member) term).keyword(), model.name().text(),
                            model.kind().keyword()));
        }
        MemberEvents.forEach((Member) term, event -> event(event, model));
    }

    /**
     * Returns whether a term is a causal member, which needs an rdtg.
     *
     * @param term the term
     * @return whether it is causal
     */
    static boolean isCausal(PropertyTerm term) {
        return term instanceof Member.Ec || term instanceof Member.Reaction || term instanceof Member.Age
                || term instanceof Member.Outsync || term instanceof Member.Insync
                || term instanceof Member.ReactionLocal;
    }

    private void stateFormula(BooleanFormula<StateAtom> formula, ModelDeclaration model) {
        for (int node = 0; node < formula.size(); node++) {
            meter.tick();
            if (formula.operator(node) != BooleanFormula.Operator.ATOM) {
                continue;
            }
            StateAtom atom = formula.atom(node);
            if (atom instanceof StateAtom.Proposition proposition) {
                proposition(proposition.name().text(), proposition.name(), proposition.position(), model);
            } else if (atom instanceof StateAtom.Location location) {
                proposition(location.text(), null, location.position(), model);
            } else if (atom instanceof StateAtom.CountComparison count) {
                event(count.left(), model);
                event(count.right(), model);
            } else if (atom instanceof StateAtom.FreezeComparison freeze) {
                event(freeze.event(), model);
            }
        }
    }

    /** Tells whether a model is a network, in which names are not looked up yet. */
    private static boolean isNetwork(ModelDeclaration model) {
        return model.kind() == ModelDeclaration.Kind.NETWORK;
    }

    /** Checks a name in a place that needs an event of the model; names of a network are not checked. */
    private void event(Name name, ModelDeclaration model) {
        if (Parser.isReserved(name) || isNetwork(model)) {
            return;
        }
        int number = lookup(name.text(), model);
        if (number < 0) {
            error(name.position(), Messages.CTP_UNKNOWN_NAME,
                    Messages.notAnEvent(checkName, name.text(), model.kind().keyword(), model.name().text()));
        } else if (number >= eventCount(model)) {
            error(name.position(), Messages.CTP_NOT_EVENT,
                    Messages.propositionNotEvent(checkName, name.text(), model.name().text()));
        }
    }

    /** Checks a proposition atom: an event or a proposition of the model; those of a network are not checked. */
    private void proposition(String text, Name name, Position position, ModelDeclaration model) {
        if (name != null && Parser.isReserved(name) || isNetwork(model)) {
            return;
        }
        if (lookup(text, model) < 0) {
            error(position, Messages.CTP_UNKNOWN_NAME,
                    Messages.notAnEventOrProposition(checkName, text, model.kind().keyword(), model.name().text()));
        }
    }

    private static int eventCount(ModelDeclaration model) {
        return model instanceof DtgDeclaration dtg ? dtg.eventCount() : ((InvalidDeclaration) model).eventCount();
    }

    /** Returns the number of a name in the model's vocabulary, or -1. */
    private int lookup(String text, ModelDeclaration model) {
        meter.tick();
        if (model instanceof DtgDeclaration dtg) {
            OptionalInt number = dtg.dtg().proposition(text);
            return number.isPresent() ? number.getAsInt() : -1;
        }
        InvalidDeclaration invalid = (InvalidDeclaration) model;
        int[] sorted = sortedVocabularies.get(invalid);
        if (sorted == null) {
            sorted = index(invalid);
            sortedVocabularies.put(invalid, sorted);
        }
        int low = 0;
        int high = sorted.length - 1;
        while (low <= high) {
            meter.tick();
            int middle = (low + high) >>> 1;
            int order = invalid.vocabularyName(sorted[middle]).compareTo(text);
            if (order == 0) {
                return sorted[middle];
            }
            if (order < 0) {
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        return -1;
    }

    /** Charges the map of declaration names across the files: its allowance, then each entry. */
    private void chargeNameMap(long bytes) {
        scratch.add(bytes);
    }

    /** Charges the map of vocabulary indexes: its allowance, then each entry with its index. */
    private void chargeIndexMap(long bytes) {
        scratch.add(bytes);
    }

    /** Charges the set of budget pairs of one check: its allowance, then each entry. */
    private void chargePairSet(long bytes) {
        scratch.add(bytes);
    }

    /**
     * Builds the index of an invalid declaration's vocabulary: its name numbers sorted by name,
     * with a heap sort that counts each comparison, accounted in the scratch reservation.
     */
    private int[] index(InvalidDeclaration invalid) {
        int size = invalid.vocabularySize();
        chargeIndexMap(Estimates.MAP_ENTRY + Estimates.ARRAY_HEADER + 4L * size);
        int[] sorted = new int[size];
        for (int number = 0; number < size; number++) {
            meter.tick();
            sorted[number] = number;
        }
        for (int root = size / 2 - 1; root >= 0; root--) {
            siftDown(invalid, sorted, root, size);
        }
        for (int end = size - 1; end > 0; end--) {
            int largest = sorted[0];
            sorted[0] = sorted[end];
            sorted[end] = largest;
            siftDown(invalid, sorted, 0, end);
        }
        return sorted;
    }

    private void siftDown(InvalidDeclaration invalid, int[] heap, int root, int size) {
        int parent = root;
        while (2 * parent + 1 < size) {
            meter.tick();
            int child = 2 * parent + 1;
            if (child + 1 < size && name(invalid, heap, child + 1).compareTo(name(invalid, heap, child)) > 0) {
                child++;
            }
            if (name(invalid, heap, parent).compareTo(name(invalid, heap, child)) >= 0) {
                return;
            }
            int swap = heap[parent];
            heap[parent] = heap[child];
            heap[child] = swap;
            parent = child;
        }
    }

    private static String name(InvalidDeclaration invalid, int[] heap, int slot) {
        return invalid.vocabularyName(heap[slot]);
    }

    private void error(Position position, String code, String message) {
        failed = true;
        sink.report(position.error(code, file, message));
    }
}
