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
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.Position;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The static checks across the component files of a network: component names used twice, clocks of
 * several components, how the components use the labels of their synchronisation, and names that
 * are both a proposition and a label. Not part of the interface of the module.
 *
 * <p>The diagnostics go to the sink as they are found: the names used twice, by file; the clocks, by
 * the later component and then in file order; the labels, in the order of their first appearance
 * (for each component those of {@code #sync}, then those of the edges); and the names of both
 * kinds, by position. The rules of a label are tried in the order of {@link #label}, and the first
 * that applies is the only one.
 *
 * <p>All temporaries are accounted in a reservation of the caller. The work is one unit per element
 * of each list in each pass, one more per use of a map, and one per step along a chain.
 */
public final class NetworkRules {

    private static final int NONE = -1;
    /** The bytes of the arrays of a {@link Chains} per element: the next element, the component and the name. */
    private static final long CHAIN_BYTES = 4 + 4 + 8;

    private final List<FileReading.Component> components;
    private final Reservation scratch;
    private final Budget.Meter meter;
    private final DiagnosticSink sink;
    /** The number of each label, in the order of first appearance. */
    private final Map<String, Integer> labels = new HashMap<>();
    private final Chains declarations;
    private final Chains uses;
    private boolean failed;

    private NetworkRules(List<FileReading.Component> components, Reservation scratch, Budget.Meter meter,
            DiagnosticSink sink) {
        this.components = components;
        this.scratch = scratch;
        this.meter = meter;
        this.sink = sink;
        scratch.add(Estimates.TABLE_ALLOWANCE);
        long declared = 0;
        long used = 0;
        for (FileReading.Component component : components) {
            meter.tick();
            declared += component.syncLabels().size();
            used += component.edgeLabels().size();
        }
        this.declarations = new Chains(declared);
        this.uses = new Chains(used);
    }

    /**
     * Tells whether a name can be that of a network: an identifier that is no reserved word.
     *
     * @param name the name
     * @return whether it can
     */
    public static boolean isNetworkName(String name) {
        return Name.isName(name) && !Parser.RESERVED.contains(name);
    }

    /**
     * Runs the checks.
     *
     * @param components what was read of each file, in the order of the network; every file was read
     *     to its end
     * @param scratch the reservation that accounts the temporaries; its owner closes it
     * @param meter the meter that counts the work
     * @param sink where the diagnostics go
     * @return whether an error was found; warnings are none
     * @throws LimitExceeded if a limit is reached
     */
    public static boolean run(List<FileReading.Component> components, Reservation scratch, Budget.Meter meter,
            DiagnosticSink sink) {
        NetworkRules rules = new NetworkRules(components, scratch, meter, sink);
        rules.componentNames();
        rules.clocks();
        rules.labels();
        rules.nameClashes();
        return rules.failed;
    }

    private void componentNames() {
        scratch.add(Estimates.TABLE_ALLOWANCE);
        Map<String, Integer> seen = new HashMap<>();
        for (int c = 0; c < components.size(); c++) {
            int first = first(seen, name(c), c);
            if (first != c) {
                failed = true;
                sink.report(new Diagnostic(
                        Diagnostic.Severity.ERROR, TgMessages.NAME, file(c), 0, 0,
                        TgMessages.componentTwice(name(c), file(first))));
            }
        }
    }

    private void clocks() {
        scratch.add(Estimates.TABLE_ALLOWANCE);
        Map<String, Integer> seen = new HashMap<>();
        for (int c = 0; c < components.size(); c++) {
            meter.tick();
            for (Name clock : components.get(c).clocks()) {
                int first = first(seen, clock.text(), c);
                if (first != c) {
                    error(c, clock.position(), TgMessages.CLOCK_DUP,
                            TgMessages.clockTwice(clock.text(), name(first), name(c)));
                }
            }
        }
    }

    /** Returns the component that first had {@code name}, which is {@code component} if none had it. */
    private int first(Map<String, Integer> seen, String name, int component) {
        meter.add(2);
        Integer first = seen.get(name);
        if (first != null) {
            return first;
        }
        meter.tick();
        scratch.add(Estimates.MAP_ENTRY);
        seen.put(name, component);
        return component;
    }

    // ------------------------------------------------------------------ labels

    private void labels() {
        for (int c = 0; c < components.size(); c++) {
            meter.tick();
            for (Name label : components.get(c).syncLabels()) {
                declarations.add(number(label), c, label);
            }
            for (Name label : components.get(c).edgeLabels()) {
                uses.add(number(label), c, label);
            }
        }
        for (int label = 0; label < labels.size(); label++) {
            meter.tick();
            label(label);
        }
    }

    private int number(Name label) {
        meter.add(2);
        Integer known = labels.get(label.text());
        if (known != null) {
            return known;
        }
        meter.tick();
        scratch.add(Estimates.MAP_ENTRY);
        int number = labels.size();
        labels.put(label.text(), number);
        declarations.first.add(NONE);
        declarations.last.add(NONE);
        declarations.count.add(0);
        uses.first.add(NONE);
        uses.last.add(NONE);
        uses.count.add(0);
        return number;
    }

    /**
     * Applies the rules of one label: at most two components declare it; every component that uses
     * it declares it if one does; a label that one component alone declares is on no edge; and, as a
     * warning, a label that none declares belongs to one component.
     */
    private void label(int label) {
        int declarers = declarations.count.get(label);
        int users = uses.count.get(label);
        if (declarers > 2) {
            int third = declarations.element(label, 2);
            Name name = declarations.names[third];
            error(declarations.components[third], name.position(), TgMessages.SYNC_ARITY,
                    TgMessages.syncArity(name.text(), declarations.firstNames(label), declarations.others(label)));
        } else if (declarers > 0) {
            int first = declarations.first.get(label);
            int firstComponent = declarations.components[first];
            int lastComponent = declarations.components[declarations.last.get(label)];
            boolean mixed = false;
            for (int use = uses.first.get(label); use != NONE; use = uses.next[use]) {
                meter.tick();
                int user = uses.components[use];
                if (user != firstComponent && user != lastComponent) {
                    mixed = true;
                    Name name = uses.names[use];
                    error(user, name.position(), TgMessages.SYNC_MIXED,
                            TgMessages.syncMixed(name.text(), name(firstComponent), name(user)));
                }
            }
            if (!mixed && declarers == 1 && users > 0) {
                Name name = declarations.names[first];
                error(firstComponent, name.position(), TgMessages.SYNC_ALONE,
                        TgMessages.syncAlone(name.text(), name(firstComponent)));
            }
        } else if (users > 1) {
            int second = uses.element(label, 1);
            Name name = uses.names[second];
            sink.report(TgMessages.warning(name.position(), TgMessages.LOCAL_SHARED, file(uses.components[second]),
                    TgMessages.localShared(name.text(), uses.firstNames(label), uses.others(label))));
        }
    }

    private void nameClashes() {
        for (int c = 0; c < components.size(); c++) {
            meter.tick();
            for (Name proposition : components.get(c).propositions()) {
                meter.add(2);
                Integer label = labels.get(proposition.text());
                if (label != null && uses.count.get(label) > 0) {
                    error(c, proposition.position(), TgMessages.NAME_CLASH, TgMessages.nameClash(proposition.text(),
                            name(c), name(uses.components[uses.first.get(label)])));
                    // One diagnostic per name: the number of its uses is not needed any more.
                    uses.count.set(label, 0);
                }
            }
        }
    }

    /**
     * The occurrences of all labels in one kind of list, at most one per component and label,
     * chained per label in the order of the components.
     */
    private final class Chains {

        private final int[] next;
        private final int[] components;
        private final Name[] names;
        private int size;
        private final IntList first = new IntList(scratch, meter);
        private final IntList last = new IntList(scratch, meter);
        private final IntList count = new IntList(scratch, meter);

        Chains(long elements) {
            if (elements > GrowingList.MAX_CAPACITY) {
                throw new LimitExceeded(LimitExceeded.Kind.MEMORY,
                        "a network has more than " + GrowingList.MAX_CAPACITY + " labels in its lists");
            }
            scratch.add(3 * Estimates.ARRAY_HEADER + CHAIN_BYTES * elements);
            next = new int[(int) elements];
            components = new int[(int) elements];
            names = new Name[(int) elements];
        }

        void add(int label, int component, Name name) {
            int element = size++;
            next[element] = NONE;
            components[element] = component;
            names[element] = name;
            if (count.get(label) == 0) {
                first.set(label, element);
            } else {
                next[last.get(label)] = element;
            }
            last.set(label, element);
            count.set(label, count.get(label) + 1);
        }

        /** Returns the element with the given index, counted from 0, in the chain of a label. */
        int element(int label, int index) {
            int element = first.get(label);
            for (int i = 0; i < index; i++) {
                meter.tick();
                element = next[element];
            }
            return element;
        }

        /** Returns the names of the first components of a label, as many as a list names, cut. */
        String[] firstNames(int label) {
            String[] cut = new String[Math.min(count.get(label), Messages.LIST_LIMIT)];
            int element = first.get(label);
            for (int i = 0; i < cut.length; i++) {
                meter.tick();
                cut[i] = Messages.name(name(components[element]));
                element = next[element];
            }
            return cut;
        }

        /** Returns the number of components of a label that {@link #firstNames} leaves out. */
        long others(int label) {
            return Math.max(0, count.get(label) - Messages.LIST_LIMIT);
        }
    }

    // ------------------------------------------------------------------ diagnostics

    private String name(int component) {
        return components.get(component).component();
    }

    private String file(int component) {
        return components.get(component).file();
    }

    private void error(int component, Position position, String code, String message) {
        failed = true;
        sink.report(position.error(code, file(component), message));
    }
}
