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

package io.github.joulook.ctphi.testkit;

import io.github.joulook.ctphi.core.api.BooleanFormula;
import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Check;
import io.github.joulook.ctphi.core.api.CheckDeclaration;
import io.github.joulook.ctphi.core.api.CheckOption;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.Interval;
import io.github.joulook.ctphi.core.api.InvalidDeclaration;
import io.github.joulook.ctphi.core.api.Literal;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.core.api.StateAtom;
import io.github.joulook.ctphi.core.api.UnavailableDeclaration;
import io.github.joulook.ctphi.syntax.api.CrossFileStep;
import io.github.joulook.ctphi.syntax.api.ModelFile;
import io.github.joulook.ctphi.syntax.api.ModelReader;
import io.github.joulook.ctphi.syntax.api.PropertyFile;
import io.github.joulook.ctphi.syntax.api.PropertyReader;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

/**
 * The canonical dump of what the readers make of a {@code .ctm} or {@code .ctp} file, compared
 * with the dump of the independent reader in {@code oracles/}. Test-only; not part of the tool.
 *
 * <p>The dump has no positions apart from those of the diagnostics of the file, every one of
 * them, which are listed as {@code diag LINE:COLUMN CODE} in the order of line, column and code,
 * before the declarations or checks. A model file then lists each declaration: a valid dtg with its
 * events, propositions, states with their sorted labels, edges grouped by source in the order
 * written, and initial state; a valid network as {@link ComponentDump#declared} says; an invalid
 * declaration as {@code invalid NAME}; an rdtg as {@code unavailable rdtg NAME}. A property file
 * lists each check with its model, its options in the order written, and its formula in prefix form,
 * each member or clause as its keyword followed by its parts in the order of the grammar.
 */
final class ReaderDump {

    /** The parts of each node with a keyword, in the order of the grammar. */
    private static final Map<String, List<String>> PARTS = Map.ofEntries(
            Map.entry("Sd", List.of("first", "second", "lower", "upper")),
            Map.entry("Order", List.of("first", "second")),
            Map.entry("StrongSync", List.of("events", "tolerance")),
            Map.entry("Rank", List.of("g", "e", "f", "interval")),
            Map.entry("Oblig", List.of("e", "f", "interval")),
            Map.entry("Nn", List.of("e", "f", "interval")),
            Map.entry("Card", List.of("g", "e")),
            Map.entry("Ranks", List.of("items")),
            Map.entry("ReactionIdx", List.of("stimulus", "response", "lower", "upper")),
            Map.entry("AgeIdx", List.of("stimulus", "response", "lower", "upper")),
            Map.entry("InsyncIdx", List.of("stimuli", "response", "tolerance")),
            Map.entry("Repeat", List.of("event", "lower", "upper", "step")),
            Map.entry("Span", List.of("min", "max")),
            Map.entry("Arbitrary", List.of("event", "spans")),
            Map.entry("Burst", List.of("event", "length", "maximum", "minimum")),
            Map.entry("Repetition0", List.of("event", "lower", "upper", "step")),
            Map.entry("Sporadic0", List.of("event", "lower", "upper", "minimumInterArrival")),
            Map.entry("Periodic0", List.of("event", "period", "minimumInterArrival")),
            Map.entry("Pattern", List.of("event", "period", "offsets", "jitter", "minimumInterArrival")),
            Map.entry("Se", List.of("event")),
            Map.entry("Ec", List.of("stimulus", "response")),
            Map.entry("Reaction", List.of("stimulus", "response", "lower", "upper")),
            Map.entry("Age", List.of("stimulus", "response", "lower", "upper")),
            Map.entry("Outsync", List.of("stimulus", "responses", "tolerance")),
            Map.entry("Insync", List.of("stimuli", "response", "tolerance")),
            Map.entry("ReactionLocal", List.of("stimulus", "response", "lower", "upper")),
            Map.entry("ClauseI", List.of("e", "f", "formula")),
            Map.entry("ClauseR", List.of("e", "f", "trigger", "skip", "left", "within", "target")),
            Map.entry("ClauseS", List.of("e", "f", "trigger", "skip", "within")));

    /** The order of the diagnostics of a dump: file index, line, column and code. */
    private static final Comparator<Diagnostic> ORDER = Comparator.comparingInt(
            (Diagnostic d) -> d.file() == null ? -1 : Integer.parseInt(d.file())).thenComparingLong(Diagnostic::line)
            .thenComparingLong(Diagnostic::column).thenComparing(Diagnostic::code);

    private ReaderDump() {
    }

    /**
     * Dumps one file, read with an unlimited budget.
     *
     * @param path the file, a {@code .ctm} or a {@code .ctp}
     * @param out where the lines go
     * @throws IOException if the file cannot be read
     */
    static void dump(Path path, List<String> out) throws IOException {
        List<Diagnostic> diagnostics = new ArrayList<>();
        Budget budget = Budget.unlimited();
        if (path.toString().endsWith(".ctm")) {
            try (ModelFile file = ModelReader.readCtm(path, "0", budget, diagnostics::add)) {
                out.add("file " + (file.parsed() ? "parsed" : "failed"));
                listed(diagnostics, false, out);
                for (ModelDeclaration declaration : file.declarations()) {
                    declaration(declaration, out);
                }
            }
        } else {
            try (PropertyFile file = PropertyReader.readCtp(path, "0", budget, diagnostics::add)) {
                out.add("file " + (file.parsed() ? "parsed" : "failed"));
                listed(diagnostics, false, out);
                for (CheckDeclaration check : file.checks()) {
                    check(check.check(), out);
                }
            }
        }
    }

    /**
     * Dumps the step across the files of one group, read with an unlimited budget: the model files
     * and then one property file. Each file is named by its index in the group. If every file is
     * parsed, the diagnostics of the step are listed as {@code diag INDEX LINE:COLUMN CODE} in the
     * order of index, line, column and code; otherwise the step is skipped and the one line is
     * {@code skipped}.
     *
     * @param paths the model files, then the property file
     * @param out where the lines go
     * @throws IOException if a file cannot be read
     */
    static void group(List<Path> paths, List<String> out) throws IOException {
        Budget budget = Budget.unlimited();
        List<Accounted> held = new ArrayList<>();
        try {
            List<ModelFile> models = new ArrayList<>();
            boolean parsed = true;
            for (int i = 0; i < paths.size() - 1; i++) {
                ModelFile model = ModelReader.readCtm(paths.get(i), String.valueOf(i), budget, d -> { });
                held.add(model);
                models.add(model);
                parsed &= model.parsed();
            }
            int last = paths.size() - 1;
            PropertyFile properties = PropertyReader.readCtp(paths.get(last), String.valueOf(last), budget, d -> { });
            held.add(properties);
            if (!parsed || !properties.parsed()) {
                out.add("skipped");
                return;
            }
            List<Diagnostic> diagnostics = new ArrayList<>();
            held.add(CrossFileStep.run(models, properties, budget, diagnostics::add));
            listed(diagnostics, true, out);
        } finally {
            for (Accounted result : held) {
                result.close();
            }
        }
    }

    private static void listed(List<Diagnostic> diagnostics, boolean withFile, List<String> out) {
        diagnostics.sort(ORDER);
        for (Diagnostic d : diagnostics) {
            out.add("diag " + (withFile ? d.file() + " " : "") + d.line() + ":" + d.column() + " " + d.code());
        }
    }

    private static void declaration(ModelDeclaration declaration, List<String> out) {
        if (declaration instanceof UnavailableDeclaration unavailable) {
            out.add("unavailable " + unavailable.kind().name().toLowerCase(Locale.ROOT) + " "
                    + unavailable.name().text());
            return;
        }
        if (declaration instanceof InvalidDeclaration invalid) {
            out.add("invalid " + invalid.name().text());
            return;
        }
        if (declaration instanceof NetworkDeclaration network) {
            ComponentDump.declared(network, out);
            return;
        }
        DtgDeclaration dtg = (DtgDeclaration) declaration;
        Dtg graph = dtg.dtg();
        out.add("dtg " + dtg.name().text());
        StringBuilder events = new StringBuilder("events");
        StringBuilder props = new StringBuilder("props");
        for (int p = 0; p < graph.propositionCount(); p++) {
            (p < dtg.eventCount() ? events : props).append(' ').append(graph.propositionName(p));
        }
        out.add(events.toString());
        out.add(props.toString());
        for (int s = 0; s < graph.stateCount(); s++) {
            TreeSet<String> labels = new TreeSet<>();
            int label = graph.label(s);
            for (int i = 0; i < graph.labelSize(label); i++) {
                labels.add(graph.propositionName(graph.labelElement(label, i)));
            }
            out.add("state " + dtg.stateName(s) + " {" + String.join(" ", labels) + "}");
        }
        for (int s = 0; s < graph.stateCount(); s++) {
            for (int e = graph.edgeStart(s); e < graph.edgeEnd(s); e++) {
                out.add("edge " + dtg.stateName(s) + " " + dtg.stateName(graph.target(e)) + " " + graph.lower(e) + " "
                        + graph.upper(e));
            }
        }
        out.add("init " + dtg.stateName(graph.initialState().getAsInt()));
    }

    private static void check(Check check, List<String> out) {
        out.add("check " + check.id().text() + check.model().map(m -> " on " + m.text()).orElse(""));
        for (CheckOption option : check.options()) {
            out.add("option " + option(option));
        }
        out.add("formula " + formula(check.formula()));
    }

    private static String option(CheckOption option) {
        if (option instanceof CheckOption.Time time) {
            return "time " + lower(time.mode());
        } else if (option instanceof CheckOption.Backend backend) {
            return "backend " + lower(backend.engine());
        } else if (option instanceof CheckOption.LabellingBudget budget) {
            return "budget " + budget.e().text() + " " + budget.f().text() + " " + budget.amount().value();
        } else if (option instanceof CheckOption.Reference reference) {
            return "reference " + lower(reference.mode());
        } else if (option instanceof CheckOption.Names names) {
            return "names " + lower(names.mode());
        }
        return option.keyword();
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    /** Prints a formula in prefix form with an explicit stack: {@code (and X Y)}, {@code (not X)}. */
    private static String formula(BooleanFormula<?> formula) {
        StringBuilder text = new StringBuilder();
        Deque<Object> work = new ArrayDeque<>();
        work.push(formula.root());
        while (!work.isEmpty()) {
            Object item = work.pop();
            if (item instanceof String piece) {
                text.append(piece);
                continue;
            }
            int node = (Integer) item;
            BooleanFormula.Operator operator = formula.operator(node);
            if (operator == BooleanFormula.Operator.ATOM) {
                text.append(term(formula.atom(node)));
            } else if (operator == BooleanFormula.Operator.NOT) {
                text.append("(not ");
                work.push(")");
                work.push(formula.operand(node));
            } else {
                text.append(operator == BooleanFormula.Operator.AND ? "(and " : "(or ");
                work.push(")");
                work.push(formula.secondOperand(node));
                work.push(" ");
                work.push(formula.operand(node));
            }
        }
        return text.toString();
    }

    private static String term(Object value) {
        if (value instanceof Name name) {
            return name.text();
        } else if (value instanceof Literal literal) {
            return literal.value().toString();
        } else if (value instanceof List<?> list) {
            List<String> parts = new ArrayList<>();
            for (Object element : list) {
                parts.add(term(element));
            }
            return "[" + String.join(" ", parts) + "]";
        } else if (value instanceof BooleanFormula<?> formula) {
            return formula(formula);
        } else if (value instanceof Interval.Empty) {
            return "empty";
        } else if (value instanceof Interval.Bounded bounded) {
            return (bounded.lowerClosed() ? "[" : "(") + bounded.lower().value() + "," + bounded.upper().value()
                    + (bounded.upperClosed() ? "]" : ")");
        } else if (value instanceof StateAtom.Constant constant) {
            return Boolean.toString(constant.value());
        } else if (value instanceof StateAtom.Proposition proposition) {
            return proposition.name().text();
        } else if (value instanceof StateAtom.Location location) {
            return location.text();
        } else if (value instanceof StateAtom.CountComparison count) {
            return "#" + count.left().text() + count.comparison().symbol() + "#" + count.right().text();
        } else if (value instanceof StateAtom.FreezeComparison freeze) {
            return "#" + freeze.event().text() + freeze.comparison().symbol() + "$x";
        }
        List<String> names = PARTS.get(value.getClass().getSimpleName());
        if (names == null) {
            throw new IllegalArgumentException("no dump for " + value.getClass().getName());
        }
        List<String> parts = new ArrayList<>();
        for (String accessor : names) {
            parts.add(term(get(value, accessor)));
        }
        String keyword = value.getClass().getSimpleName().equals("Span") ? "span" : (String) get(value, "keyword");
        return keyword + "(" + String.join(" ", parts) + ")";
    }

    private static Object get(Object value, String accessor) {
        try {
            Method method = value.getClass().getMethod(accessor);
            Object result = method.invoke(value);
            return result instanceof Optional<?> optional ? optional.orElse(null) : result;
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException(value.getClass().getSimpleName() + "." + accessor, e);
        }
    }
}
