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

import io.github.joulook.ctphi.cli.internal.ComposeRuns;
import io.github.joulook.ctphi.cli.internal.ReplayRuns;
import io.github.joulook.ctphi.cli.internal.report.RandomReports;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgBuilder;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.graph.api.Components;
import io.github.joulook.ctphi.graph.api.Graphs;
import io.github.joulook.ctphi.graph.api.StateSet;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * A test-only command that runs library functions on inputs from standard input and writes the
 * results as canonical JSON, one document per line: object keys sorted, no spaces. The Python
 * differential tests in {@code oracles/} run it and compare its output with their own reference
 * implementations. It is not part of the installed command.
 *
 * <p>{@code graphs}: reads graphs, each written as
 *
 * <pre>
 * graph STATES
 * label STATE PROPOSITION...      (optional, at most once per state)
 * edge FROM TO LOWER UPPER        (UPPER is a natural or inf)
 * avoid PROPOSITION...            (optional)
 * within STATE...                 (optional)
 * end
 * </pre>
 *
 * <p>and writes for each {@code {"components": [[...], ...], "div": [...], "divAvoiding": [...],
 * "divIn": [...], "reach": [...]}}: the components in their numbering order, each with its states
 * in increasing order; the divergent states; those of {@code divAvoiding} with the {@code avoid}
 * propositions; those of {@code divIn} with the {@code within} states; and the states reachable
 * from state 0. State 0 is the initial state.
 *
 * <p>{@code reports}: reads one line {@code SEED COUNT} and writes {@code COUNT} random reports, built
 * from that seed through the constructors of the report model and written by both report writers,
 * one line each, as {@link RandomReports#jsonLines} describes.
 *
 * <p>{@code readers}: reads one path of a {@code .ctm} or {@code .ctp} file per line and writes the
 * canonical dump of what the readers make of each, as {@link ReaderDump} describes, each followed
 * by a line {@code end}.
 *
 * <p>{@code groups}: reads one group of paths per line, separated by tabs, the model files and then
 * one property file, and writes the diagnostics of the step across the files of each group, as
 * {@link ReaderDump#group} describes, each group followed by a line {@code end}.
 *
 * <p>{@code components}: reads one path of a {@code .tg} file per line and writes the canonical dump of
 * what the reader makes of each, as {@link ComponentDump} describes, each followed by a line {@code end}.
 *
 * <p>{@code networks}: reads one group of paths of {@code .tg} files per line, separated by tabs, and
 * writes the dump of the files and of their network, as {@link ComponentDump#network} describes, each
 * group followed by a line {@code end}.
 *
 * <p>{@code composed}: reads on each line a limit for the number of states and the paths of one network, separated
 * by tabs: one {@code .ctm} file, or the {@code .tg} files of a group; and writes the dump of the composed graph
 * of each network, as {@link ComposedDump} describes, each line's dumps followed by a line {@code end}.
 *
 * <p>{@code compose}: reads on each line the arguments of one run of the command {@code compose}, separated by
 * tabs, runs it, and writes its exit code, the lines it wrote to standard error and a line {@code end}.
 *
 * <p>{@code certificates}: reads on each line the paths of model files, a property file and a certificate,
 * separated by tabs, and writes the outcome of replaying the certificate, as {@link CertificateDump} describes,
 * each followed by a line {@code end}.
 *
 * <p>{@code replay}: reads on each line the arguments of one run of the command {@code replay}, separated by
 * tabs, runs it, and writes its exit code, the lines of its report and a line {@code end}.
 *
 * <p>A number is written in ASCII decimal digits without a sign or leading zeros. Input that is not
 * of this form, such as a malformed number, a second {@code label} line for one state or a line
 * outside a block, is refused with one line on standard error and exit status 1; a wrong command
 * line gives exit status 2.
 */
public final class Testkit {

    private static final List<String> COMMANDS = List.of("graphs", "reports", "readers", "groups", "components",
            "networks", "composed", "compose", "certificates", "replay");

    /** The largest number of states of one graph: the adapter is meant for small graphs. */
    private static final int MAX_STATES = 1_000_000;

    private Testkit() {
    }

    /**
     * Runs the command named by the first argument and exits with a non-zero status if it fails.
     *
     * @param args the command name
     */
    public static void main(String[] args) {
        int status = run(args, System.in, System.out, System.err);
        if (status != 0) {
            System.exit(status);
        }
    }

    /**
     * Runs the command named by the first argument.
     *
     * @param args the command name
     * @param input the input
     * @param output where the results go
     * @param errors where a refusal goes
     * @return the exit status: 0, 1 for refused input, 2 for a wrong command line
     */
    static int run(String[] args, InputStream input, PrintStream output, PrintStream errors) {
        if (args.length != 1 || !COMMANDS.contains(args[0])) {
            errors.println("usage: Testkit " + String.join("|", COMMANDS) + " < input");
            return 2;
        }
        BufferedReader in = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
        PrintStream out = new PrintStream(output, false, StandardCharsets.UTF_8);
        if (args[0].equals("reports")) {
            return reports(in, out, errors);
        }
        if (args[0].equals("compose") || args[0].equals("replay")) {
            in.lines().forEach(line -> {
                List<String> arguments = List.of(line.split("\t"));
                (args[0].equals("compose") ? ComposeRuns.run(arguments) : ReplayRuns.run(arguments))
                        .forEach(out::println);
                out.println("end");
            });
            out.flush();
            return 0;
        }
        if (!args[0].equals("graphs")) {
            return readers(in, out, errors, args[0]);
        }
        int lineNumber = 0;
        try {
            List<String[]> block = new ArrayList<>();
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                lineNumber++;
                String[] words = line.trim().split("\\s+");
                if (words[0].isEmpty()) {
                    continue;
                }
                if (block.isEmpty() && !words[0].equals("graph")) {
                    throw new IllegalArgumentException("expected 'graph STATES'");
                }
                if (words[0].equals("end")) {
                    if (words.length != 1) {
                        throw new IllegalArgumentException("an end line has no arguments");
                    }
                    out.println(graphs(block));
                    block.clear();
                } else {
                    block.add(words);
                }
            }
            if (!block.isEmpty()) {
                throw new IllegalArgumentException("the input ends inside a graph");
            }
            out.flush();
            return 0;
        } catch (IOException | IllegalArgumentException | LimitExceeded e) {
            out.flush();
            errors.println("testkit: line " + lineNumber + ": " + e.getMessage());
            return 1;
        }
    }

    /**
     * Runs one of the commands that dump what the readers make of files, with one path, or for
     * {@code groups}, {@code networks} and {@code certificates} one group of paths separated by tabs,
     * on each line; each dump is followed by {@code end}.
     */
    private static int readers(BufferedReader in, PrintStream out, PrintStream errors, String command) {
        try {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                if (line.isEmpty()) {
                    continue;
                }
                List<String> lines = new ArrayList<>();
                List<Path> paths = new ArrayList<>();
                String[] words = List.of("groups", "networks", "composed", "certificates").contains(command)
                        ? line.split("\t") : new String[] {line};
                boolean composed = command.equals("composed");
                for (int i = composed ? 1 : 0; i < words.length; i++) {
                    paths.add(Path.of(words[i]));
                }
                switch (command) {
                    case "readers" -> ReaderDump.dump(paths.get(0), lines);
                    case "groups" -> ReaderDump.group(paths, lines);
                    case "certificates" -> CertificateDump.dump(paths, lines);
                    case "components" -> ComponentDump.dump(paths.get(0), lines);
                    case "composed" -> ComposedDump.dump(paths, parse(words[0], Integer.MAX_VALUE, "a limit"), lines);
                    default -> ComponentDump.network(paths, lines);
                }
                lines.forEach(out::println);
                out.println("end");
            }
        } catch (IOException | RuntimeException e) {
            errors.println(e);
            return 1;
        }
        out.flush();
        return 0;
    }

    /** Runs the {@code reports} command. */
    private static int reports(BufferedReader in, PrintStream out, PrintStream errors) {
        try {
            String line = in.readLine();
            String[] words = line == null ? new String[0] : line.trim().split("\\s+");
            if (words.length != 2 || in.readLine() != null) {
                throw new IllegalArgumentException("expected one line 'SEED COUNT'");
            }
            out.print(RandomReports.jsonLines(parse(words[0], Integer.MAX_VALUE, "a seed"),
                    parse(words[1], 100_000, "a count")));
            out.flush();
            return 0;
        } catch (IOException | IllegalArgumentException e) {
            out.flush();
            errors.println("testkit: " + e.getMessage());
            return 1;
        }
    }

    /** Returns whether {@code word} is a natural number in ASCII digits without leading zeros. */
    private static boolean isNumber(String word) {
        if (word.isEmpty() || word.length() > 1 && word.charAt(0) == '0') {
            return false;
        }
        for (int i = 0; i < word.length(); i++) {
            if (word.charAt(i) < '0' || word.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }

    /** Parses a non-negative int from {@code word}, at most {@code max}. */
    private static int parse(String word, int max, String what) {
        if (!isNumber(word) || word.length() > 10 || Long.parseLong(word) > max) {
            throw new IllegalArgumentException(what + " '" + word + "' is not a number from 0 to " + max);
        }
        return Integer.parseInt(word);
    }

    /** Parses an interval endpoint: a natural number of any size, or {@code inf} if allowed. */
    private static Ext endpoint(String word, boolean infinityAllowed) {
        if (infinityAllowed && word.equals("inf")) {
            return Ext.POS_INF;
        }
        if (!isNumber(word)) {
            throw new IllegalArgumentException("the endpoint '" + word + "' is not a number");
        }
        return Ext.of(new BigInteger(word));
    }

    /** Builds the graph of one block and returns the results as one line of canonical JSON. */
    private static String graphs(List<String[]> block) {
        if (block.isEmpty() || !block.get(0)[0].equals("graph") || block.get(0).length != 2) {
            throw new IllegalArgumentException("a block must start with 'graph STATES'");
        }
        int n = parse(block.get(0)[1], MAX_STATES, "the number of states");
        Budget budget = Budget.unlimited();
        Dtg graph;
        List<Integer> avoid = new ArrayList<>();
        int[] within;
        try (DtgBuilder builder = new DtgBuilder(budget)) {
            int[][] labels = new int[n][];
            List<String[]> edges = new ArrayList<>();
            List<Integer> withinStates = new ArrayList<>();
            boolean avoidSeen = false;
            boolean withinSeen = false;
            for (String[] words : block.subList(1, block.size())) {
                switch (words[0]) {
                    case "label" -> {
                        if (words.length < 2) {
                            throw new IllegalArgumentException("a label line names no state");
                        }
                        int state = parse(words[1], n - 1, "the state");
                        if (labels[state] != null) {
                            throw new IllegalArgumentException("a second label line for state " + state);
                        }
                        labels[state] = new int[words.length - 2];
                        for (int i = 2; i < words.length; i++) {
                            labels[state][i - 2] = builder.proposition(words[i]);
                        }
                    }
                    case "edge" -> {
                        if (words.length != 5) {
                            throw new IllegalArgumentException("an edge line needs FROM TO LOWER UPPER");
                        }
                        edges.add(words);
                    }
                    case "avoid" -> {
                        if (avoidSeen) {
                            throw new IllegalArgumentException("a second avoid line");
                        }
                        avoidSeen = true;
                        for (int i = 1; i < words.length; i++) {
                            avoid.add(builder.proposition(words[i]));
                        }
                    }
                    case "within" -> {
                        if (withinSeen) {
                            throw new IllegalArgumentException("a second within line");
                        }
                        withinSeen = true;
                        for (int i = 1; i < words.length; i++) {
                            withinStates.add(parse(words[i], n - 1, "the state"));
                        }
                    }
                    default -> throw new IllegalArgumentException("unknown line: " + String.join(" ", words));
                }
            }
            for (int[] label : labels) {
                builder.addState(label == null ? new int[0] : label);
            }
            for (String[] edge : edges) {
                builder.addEdge(parse(edge[1], n - 1, "the source"), parse(edge[2], n - 1, "the target"),
                        endpoint(edge[3], false), endpoint(edge[4], true));
            }
            if (n > 0) {
                builder.setInitialState(0);
            }
            within = withinStates.stream().mapToInt(Integer::intValue).toArray();
            graph = builder.build();
        }

        StringBuilder json = new StringBuilder("{\"components\":[");
        try (Components components = Graphs.scc(graph, budget)) {
            List<List<Integer>> members = new ArrayList<>();
            for (int c = 0; c < components.count(); c++) {
                members.add(new ArrayList<>());
            }
            for (int q = 0; q < n; q++) {
                members.get(components.component(q)).add(q);
            }
            for (int c = 0; c < members.size(); c++) {
                json.append(c > 0 ? "," : "").append('[');
                for (int i = 0; i < members.get(c).size(); i++) {
                    json.append(i > 0 ? "," : "").append(members.get(c).get(i));
                }
                json.append(']');
            }
        }
        json.append("],\"div\":");
        append(json, Graphs.div(graph, budget));
        json.append(",\"divAvoiding\":");
        append(json, Graphs.divAvoiding(graph, avoid.stream().mapToInt(Integer::intValue).toArray(), budget));
        json.append(",\"divIn\":");
        try (StateSet states = StateSet.of(budget, n, within)) {
            append(json, Graphs.divIn(graph, states, budget));
        }
        json.append(",\"reach\":");
        try (StateSet start = n == 0 ? StateSet.of(budget, 0) : StateSet.of(budget, n, 0)) {
            append(json, Graphs.reach(graph, start, budget));
        }
        graph.close();
        return json.append('}').toString();
    }

    /** Appends the members of {@code set} as a JSON array in increasing order, and closes the set. */
    private static void append(StringBuilder json, StateSet set) {
        try (set) {
            json.append('[');
            int[] states = set.toArray();
            for (int i = 0; i < states.length; i++) {
                json.append(i > 0 ? "," : "").append(states[i]);
            }
            json.append(']');
        }
    }
}
