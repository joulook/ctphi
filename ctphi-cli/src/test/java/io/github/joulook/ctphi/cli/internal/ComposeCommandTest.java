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

package io.github.joulook.ctphi.cli.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.cli.internal.output.RunControl;
import io.github.joulook.ctphi.testkit.Composed;
import io.github.joulook.ctphi.testkit.ComposedFiles;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the command {@code compose} through the command line: the bytes of the model file, every line on
 * standard error, the exit code, and what is left on the disk.
 *
 * <p>In the arguments and in the expected lines, {@code @in} is the directory of the inputs and
 * {@code @out} that of the output. An earlier file stands at the output before each run.
 */
class ComposeCommandTest {

    private static final String EARLIER = "an earlier file\n";
    private static final String SYNOPSIS =
            "Usage: ctphi check   [options] <model-file>... <property.ctp>\n"
            + "       ctphi compose [options] <model-file>... --output <file.ctm>\n"
            + "       ctphi replay  [options] <model-file>... <property.ctp> <certificate.ctc>...\n"
            + "       ctphi --help | --version\n"
            + "Run 'ctphi --help' for more information.\n";
    private static final String GRAPH = "dtg D { events a; state q; init q; }";
    private static final String REJECTED = "inputs rejected; no model written";

    @TempDir
    Path directory;

    private Path in;
    private Path out;
    private Path output;

    @BeforeEach
    void createDirectories() throws IOException {
        in = Files.createDirectory(directory.resolve("in"));
        out = Files.createDirectory(directory.resolve("out"));
        output = out.resolve("o.ctm");
    }

    private String file(String name, String text) throws IOException {
        Files.writeString(in.resolve(name), text);
        return "@in/" + name;
    }

    private String place(String text) {
        return text.replace("@in", in.toString()).replace("@out", out.toString());
    }

    /** Returns every file below the test's directory with its bytes as a text, and every directory. */
    private Map<String, String> snapshot(Path root) throws IOException {
        Map<String, String> files = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.toList()) {
                files.put(path.toString(), Files.isRegularFile(path)
                        ? Files.readString(path, StandardCharsets.ISO_8859_1) : "");
            }
        }
        return files;
    }

    /** Runs a command line and returns what it wrote to standard error; everything else is checked here. */
    private String run(int exit, List<String> args) throws IOException {
        ByteArrayOutputStream standardOutput = new ByteArrayOutputStream();
        ByteArrayOutputStream standardError = new ByteArrayOutputStream();
        PrintStream outStream = new PrintStream(standardOutput, false, StandardCharsets.UTF_8);
        PrintStream errStream = new PrintStream(standardError, false, StandardCharsets.UTF_8);
        PrintStream systemOut = System.out;
        System.setOut(outStream);
        try {
            Cli.Invocation invocation = Cli.parse(args, outStream, errStream);
            if (invocation.line() == null) {
                assertEquals(exit, invocation.code().code());
            } else {
                RunControl control = Cli.control(invocation.line());
                int code = Cli.start(invocation.line(), standardOutput, errStream, control).code();
                assertEquals(exit, code, standardError.toString(StandardCharsets.UTF_8));
                assertEquals(0, control.budget().accountedMemory());
            }
        } finally {
            System.setOut(systemOut);
        }
        outStream.flush();
        assertEquals("", standardOutput.toString(StandardCharsets.UTF_8));
        return standardError.toString(StandardCharsets.UTF_8);
    }

    /**
     * Runs {@code compose} with {@code --output @out/o.ctm} and checks the exit code, the lines of standard
     * error, that the inputs are unchanged, and that the output directory holds the output after exit code 0
     * and else nothing.
     */
    private void composes(int exit, List<String> lines, String... args) throws IOException {
        Files.writeString(output, EARLIER);
        Map<String, String> inputs = snapshot(in);
        List<String> all = new ArrayList<>(List.of("compose"));
        Stream.of(args).map(this::place).forEach(all::add);
        all.addAll(List.of("--output", output.toString()));
        String err = run(exit, all);
        StringBuilder expected = new StringBuilder();
        lines.forEach(line -> expected.append("ctphi: ").append(place(line)).append('\n'));
        assertEquals(expected.toString(), err);
        assertEquals(inputs, snapshot(in));
        assertEquals(exit == 0 ? List.of(out.toString(), output.toString()) : List.of(out.toString()),
                List.copyOf(snapshot(out).keySet()));
    }

    /** Runs {@code compose} on inputs that are composed and returns the text of the file. */
    private String composed(String summary, String... args) throws IOException {
        composes(0, List.of("wrote '@out/o.ctm': network " + summary), args);
        return Files.readString(output, StandardCharsets.ISO_8859_1);
    }

    /** Checks that the inputs are rejected with the given diagnostics. */
    private void rejects(List<String> diagnostics, String... args) throws IOException {
        List<String> lines = new ArrayList<>(diagnostics);
        lines.add(REJECTED);
        composes(4, lines, args);
    }

    /** Checks that a command line is refused, with or without the synopsis, and that no file changes. */
    private void refused(int exit, String message, boolean synopsis, String... args) throws IOException {
        Files.writeString(output, EARLIER);
        Map<String, String> before = snapshot(directory);
        List<String> all = new ArrayList<>(List.of("compose"));
        Stream.of(args).map(this::place).forEach(all::add);
        assertEquals("ctphi: " + place(message) + "\n" + (synopsis ? SYNOPSIS : ""), run(exit, all));
        assertEquals(before, snapshot(directory));
    }

    private void usage(String message, String... args) throws IOException {
        refused(5, message, true, args);
    }

    // ------------------------------------------------------------------ the bytes of the file

    @Test
    void theHandshakeOfTwoAutomata() throws IOException {
        String text = composed("'N' composed, 5 states, 5 edges, constraints closed",
                file("n1.ctm", Composed.HANDSHAKE));
        assertEquals(ComposedFiles.expected("handshake"), text);
        assertEquals(1256, text.length());
        assertEquals("fd42e1e7e496d3f188ed82b4544fe21fcfa5cf4a229c10b6a69b9167fcba874a",
                ComposedFiles.sha256(Files.readAllBytes(output)));
    }

    @Test
    void networksOfOneFile() throws IOException {
        assertEquals(ComposedFiles.expected("two-origins"), composed(
                "'N' composed, 3 states, 5 edges, constraints closed", file("n.ctm", Composed.TWO_ORIGINS)));
        assertEquals(ComposedFiles.expected("no-successor"), composed(
                "'N' composed, 2 states, 1 edge, constraints closed", file("n.ctm", Composed.NO_SUCCESSOR)));
        assertEquals(ComposedFiles.expected("handshake-and-edge"), composed(
                "'N' composed, 1 state, 2 edges, constraints closed", file("n.ctm", Composed.HANDSHAKE_AND_EDGE)));
        assertEquals(ComposedFiles.expected("keywords"), composed(
                "'N' composed, 4 states, 4 edges, constraints closed", file("n.ctm", Composed.KEYWORDS)));
        composed("'N' composed, 4 states, 5 edges, constraints not closed", file("n.ctm", "network N { events a, b;"
                + " clocks x; automaton A { location l0; init l0; edge l0 -> l0 guard x > 1 reset x emit {a}; } }"));
    }

    @Test
    void anInvalidStart() throws IOException {
        composes(0, List.of("wrote '@out/o.ctm': network 'N' composed, 1 state, 0 edges, constraints not closed",
                "the initial state of the network violates its invariant; the model has one state without label"),
                file("n.ctm", Composed.INVALID_START));
        assertEquals(ComposedFiles.expected("invalid-start"), Files.readString(output));
    }

    @Test
    void componentFiles() throws IOException {
        String a = file("A.tg", Composed.TWO_COMPONENTS.get(0));
        String b = file("B.tg", Composed.TWO_COMPONENTS.get(1));
        String expected = ComposedFiles.expected("two-components");
        assertEquals(expected, composed("'system' composed, 3 states, 4 edges, constraints closed", a, b));
        assertEquals(expected.replace("system", "M"),
                composed("'M' composed, 3 states, 4 edges, constraints closed", a, b, "--model-name", "M"));
    }

    @Test
    void theOrderOfClocksAndPropositions() throws IOException {
        // Component files: the clocks as declared, used or not; the locations before the other propositions.
        assertEquals(ComposedFiles.expected("clock-order"), composed(
                "'system' composed, 4 states, 3 edges, constraints closed", file("A.tg", Composed.CLOCK_ORDER.get(0)),
                file("B.tg", Composed.CLOCK_ORDER.get(1))));
        // A model file: events and clocks by their first use, the unused ones at the end.
        String text = composed("'N' composed, 5 states, 6 edges, constraints closed", file("n.ctm", "network N {"
                + " events e1, e2, e3; clocks unused, second, first; automaton A { location l1;"
                + " location l2 inv first <= 1; location l3; init l3; edge l3 -> l2 guard first >= 1 && second >= 1"
                + " reset first, second emit {e3, e1}; } }"));
        assertTrue(text.contains("\n  events e3, e1, e2;\n  props l1, l2, l3;\n"
                + "  state q0 {l3}; // first=0, second=0, unused=0\n"), text);
    }

    @Test
    void aGroupWithAWarning() throws IOException {
        for (Path file : Composed.METRO_FILES) {
            Files.copy(file, in.resolve(file.getFileName()));
        }
        String warning = "'@in/swcB.tg':3:9: warning W-TG-COUNT: '#clocks' gives 2, but the file has 1";
        String summary = "wrote '@out/o.ctm': network 'system' composed, 31 states, 31 edges, constraints closed";
        composes(0, List.of(warning, summary), "@in/swcA.tg", "@in/swcB.tg");
        byte[] bytes = Files.readAllBytes(output);
        assertEquals(ComposedFiles.expected("METRO"), new String(bytes, StandardCharsets.ISO_8859_1));
        assertEquals("c37fd7f5cea5bbcd06dd445e4af24e47e6c390010d08408aa7e56c16677dc801",
                ComposedFiles.sha256(bytes));
        rejects(List.of(warning.replace("warning", "error")), "@in/swcA.tg", "@in/swcB.tg", "--warnings-as-errors");

        composes(0, List.of(warning, summary), "@in/swcB.tg", "@in/swcA.tg");
        List<String> lines = Files.readAllLines(output);
        assertEquals(List.of("//   \"swcB.tg\"", "//   \"swcA.tg\""), lines.subList(2, 4));
        assertTrue(lines.containsAll(List.of(
                "  events RUNME, GETDATA, TAU_B_1, TAU_B_2, TAU_A_1, TAU_A_2, TAU_A_3;",
                "  state q0 {swcB@0, swcA@0, START2, START1}; // Y2=0, X1=0, Y1=0, Z1=0",
                "  edge q16 -> q17 [0,0]; // swcB:2+swcA:3")), String.join("\n", lines));
    }

    @Test
    void theNamesOfTheSourceFilesAreQuoted() throws IOException {
        String expected = ComposedFiles.expected("handshake");
        Map<String, String> names = new TreeMap<>(Map.of("a \"b\".ctm", "\"a \\\"b\\\".ctm\"",
                "back\\slash.ctm", "\"back\\\\slash.ctm\"", "x\ny.ctm", "\"x\\ny.ctm\""));
        try {
            Path.of("\u00e9.ctm");
            names.put("\u00e9.ctm", "\"\\u00e9.ctm\"");
        } catch (InvalidPathException e) {
            // This platform has no file of that name.
        }
        for (Map.Entry<String, String> name : names.entrySet()) {
            assertEquals(expected.replace("\"n1.ctm\"", name.getValue()),
                    composed("'N' composed, 5 states, 5 edges, constraints closed",
                            file(name.getKey(), Composed.HANDSHAKE)));
        }
    }

    @Test
    void anotherNameForTheGraph() throws IOException {
        assertEquals(ComposedFiles.expected("handshake").replace("dtg N {", "dtg M {"),
                composed("'N' composed as 'M', 5 states, 5 edges, constraints closed",
                        file("n1.ctm", Composed.HANDSHAKE), "--model-name", "M"));
        String longName = "n".repeat(33);
        composed("'N' composed as '" + "n".repeat(32) + "...', 5 states, 5 edges, constraints closed",
                "@in/n1.ctm", "--model-name", longName);
        assertTrue(Files.readString(output).contains("\ndtg " + longName + " {\n"));
    }

    @Test
    void theNetworkIsSelectedAmongTheFiles() throws IOException {
        String summary = "'N' composed, 5 states, 5 edges, constraints closed";
        String d = file("d.ctm", GRAPH);
        String n = file("n1.ctm", Composed.HANDSHAKE);
        String expected = ComposedFiles.expected("handshake");
        String both = expected.replace("//   \"n1.ctm\"\n", "//   \"d.ctm\"\n//   \"n1.ctm\"\n");
        assertEquals(both, composed(summary, d, n, "--model", "N"));
        assertEquals(both, composed(summary, d, n));
        assertEquals(expected.replace("//   \"n1.ctm\"\n", "//   \"n1.ctm\"\n//   \"d.ctm\"\n"),
                composed(summary, n, d));
        String two = file("two.ctm", Composed.TWO_ORIGINS.replace("network N", "network P") + "\n"
                + Composed.HANDSHAKE);
        assertEquals(expected.replace("\"n1.ctm\"", "\"two.ctm\""), composed(summary, two, "--model", "N"));
        composed("'P' composed, 3 states, 5 edges, constraints closed", two, "--model", "P");
    }

    /** Composes a file of fixtures/networks and checks the graph's lists of names. */
    private void fixture(String name, String summary, String events, String props) throws IOException {
        Path fixture = Path.of(System.getProperty("ctphi.repository"), "fixtures", "networks", name + ".ctm");
        String text = composed(summary, file(name + ".ctm", Files.readString(fixture)));
        assertTrue(text.contains(" {\n  events" + events + ";\n  props " + props + ";\n  state q0"), text);
    }

    @Test
    void namesThatNoStateHasAreDeclared() throws IOException {
        String closed = ", constraints closed";
        fixture("unreachable-event", "'N' composed, 2 states, 4 edges" + closed, " a, b", "loop, dead");
        fixture("unreachable-location", "'N' composed, 3 states, 9 edges" + closed, " a, b", "l, P");
        fixture("no-events", "'N' composed, 5 states, 5 edges" + closed, "", "l, m");
        fixture("idle", "'N' composed, 2 states, 4 edges" + closed, " a, b", "idle, dead");
        fixture("cycle", "'Cycle' composed, 14 states, 14 edges" + closed, " a, b", "l0, l1, l2, l3");
        composes(0, List.of("wrote '@out/o.ctm': network 'N' composed, 1 state, 0 edges, constraints not closed",
                "the initial state of the network violates its invariant; the model has one state without label"),
                file("i.ctm", Files.readString(Path.of(System.getProperty("ctphi.repository"), "fixtures", "networks",
                        "invalid-start.ctm"))));
        assertTrue(Files.readString(output).contains("  events a, b;\n  props l0, l1;\n  state q0;\n  init q0;\n"));
    }

    // ------------------------------------------------------------------ what the bytes depend on

    /** Runs the program in a JVM of its own, in the directory of the inputs. */
    private String inAnotherJvm(List<String> properties, String outputName, String... args)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java")
                .toString()));
        command.addAll(properties);
        command.addAll(List.of("-cp", System.getProperty("java.class.path"), Main.class.getName(), "compose"));
        command.addAll(List.of(args));
        command.addAll(List.of("--output", outputName));
        Process process = new ProcessBuilder(command).directory(in.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), "the process ends");
        assertEquals(0, process.exitValue());
        return Files.readString(in.resolve(outputName), StandardCharsets.ISO_8859_1);
    }

    @Test
    void theBytesDoNotDependOnThePlatform() throws IOException, InterruptedException {
        for (Path file : Composed.METRO_FILES) {
            Files.copy(file, in.resolve(file.getFileName()));
        }
        file("n1.ctm", Composed.HANDSHAKE);
        List<String> other = List.of("-Dline.separator=\r\n", "-Duser.language=ar", "-Duser.country=EG",
                "-Dfile.encoding=UTF-16", "-Djdk.map.althashing.threshold=1");
        assertEquals(ComposedFiles.expected("handshake"), inAnotherJvm(other, "x.ctm", "n1.ctm"));
        assertEquals(ComposedFiles.expected("METRO"), inAnotherJvm(other, "other name.ctm", "./swcA.tg",
                in.resolve("swcB.tg").toString(), "--max-states", "31", "--max-memory", "1G", "--timeout", "1h"));
    }

    @Test
    void theSameInputsGiveTheSameBytes() throws IOException {
        String three = file("three.ctm", Composed.THREE_ON_ONE_CHANNEL);
        String summary = "'N' composed, 7 states, 10 edges, constraints closed";
        String first = composed(summary, three);
        for (int run = 0; run < 20; run++) {
            assertEquals(first, composed(summary, three));
        }
        for (int run = 0; run < 20; run++) {
            Path[] metro = Composed.METRO_FILES.toArray(Path[]::new);
            composes(0, List.of("'" + metro[1] + "':3:9: warning W-TG-COUNT: '#clocks' gives 2, but the file has 1",
                    "wrote '@out/o.ctm': network 'system' composed, 31 states, 31 edges, constraints closed"),
                    metro[0].toString(), metro[1].toString());
            assertEquals(ComposedFiles.expected("METRO"), Files.readString(output));
        }
    }

    // ------------------------------------------------------------------ usage errors

    @Test
    void optionsOfOtherCommandsAreRefused() throws IOException {
        String n = file("n.ctm", Composed.HANDSHAKE);
        for (String value : List.of("text", "json", "x")) {
            usage("the option --format does not apply to 'compose'", n, "--format", value, "--output", "@out/o.ctm");
        }
        usage("the option --check does not apply to 'compose'", n, "--check", "c", "--output", "@out/o.ctm");
        usage("the option --evidence does not apply to 'compose'", n, "--evidence", "d", "--output", "@out/o.ctm");
    }

    @Test
    void theOutputIsAModelFile() throws IOException {
        String n = file("n.ctm", Composed.HANDSHAKE);
        usage("'compose' needs --output <file.ctm>", n);
        for (String name : List.of("o.json", "o", "o.CTM", ".ctm", "")) {
            usage("the --output of 'compose' is a .ctm file", n, "--output", name.isEmpty() ? "" : "@out/" + name);
        }
    }

    @Test
    void theInputsAreModelFilesOfOneKind() throws IOException {
        String n = file("n.ctm", Composed.HANDSHAKE);
        String a = file("A.tg", Composed.TWO_COMPONENTS.get(0));
        String p = file("p.ctp", "");
        usage("'compose' needs one or more model files (.tg or .ctm) first", "--output", "@out/o.ctm");
        usage("'compose' takes model files only", n, p, "--output", "@out/o.ctm");
        usage("the model files are all .tg files or all .ctm files", a, n, "--output", "@out/o.ctm");
        usage("the file '@in/n.txt' has none of the extensions .tg, .ctm, .ctp and .ctc", "@in/n.txt", "--output",
                "@out/o.ctm");
        usage("--model selects a network of .ctm files and does not apply to .tg files", a, "--model", "N",
                "--output", "@out/o.ctm");
    }

    @Test
    void theValuesOfTheOptions() throws IOException {
        String n = file("n.ctm", Composed.HANDSHAKE);
        usage("the option --model needs a non-empty value", n, "--output", "@out/o.ctm", "--model", "");
        usage("the option --model-name needs a non-empty value", n, "--output", "@out/o.ctm", "--model-name", "");
        for (String name : List.of("true", "1a")) {
            usage("the option --model-name needs an identifier that is no reserved word, not '" + name + "'", n,
                    "--output", "@out/o.ctm", "--model-name", name);
        }
        for (String option : List.of("--model", "--model-name", "--max-states", "--max-memory", "--timeout")) {
            usage("the option " + option + " is given twice", n, "--output", "@out/o.ctm", option,
                    option.startsWith("--model") ? "N" : "1", option, "1");
            usage("the option " + option + " needs a value", n, "--output", "@out/o.ctm", option);
        }
        usage("the option --output is given twice", n, "--output", "@out/o.ctm", "--output", "@out/p.ctm");
        usage("the option --warnings-as-errors is given twice", n, "--warnings-as-errors", "--warnings-as-errors");
        usage("the value of --max-states is not a natural number with an allowed unit: '1K'", n, "--output",
                "@out/o.ctm", "--max-states", "1K");
        usage("the value of --max-memory is too large: '8388608T'", n, "--output", "@out/o.ctm", "--max-memory",
                "8388608T");
        usage("unknown option '--formats'", n, "--formats", "text");
    }

    @Test
    void theOutputIsARegularFileAndNoInput() throws IOException {
        String n = file("n.ctm", Composed.HANDSHAKE);
        Files.createDirectory(in.resolve("d.ctm"));
        Files.createSymbolicLink(in.resolve("null.ctm"), Path.of("/dev/null"));
        refused(5, "--output '@in/d.ctm' is a directory", false, n, "--output", "@in/d.ctm");
        refused(5, "--output '@in/null.ctm' exists and is not a regular file", false, n, "--output", "@in/null.ctm");
        Files.createSymbolicLink(in.resolve("sym.ctm"), in.resolve("n.ctm"));
        Files.createLink(in.resolve("hard.ctm"), in.resolve("n.ctm"));
        for (String alias : List.of("@in/n.ctm", "@in/./n.ctm", "@in/sym.ctm", "@in/hard.ctm")) {
            refused(5, "--output '" + alias + "' is the input '@in/n.ctm'", false, n, "--output", alias);
        }
        for (String alias : List.of("@in/n.ctm", "@in/sym.ctm")) {
            refused(5, "the input '" + alias + "' is the input '@in/n.ctm', given before", false, n, alias,
                    "--output", "@out/o.ctm");
        }
    }

    @Test
    void anOutputThatCannotBeInspected() throws IOException {
        String n = file("n.ctm", Composed.HANDSHAKE);
        Path locked = Files.createDirectory(directory.resolve("locked"));
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        try {
            Assumptions.assumeFalse(Files.isExecutable(locked), "the file system lets this user search anyway");
            String err = run(6, List.of("compose", place(n), "--output", locked.resolve("o.ctm").toString()));
            assertTrue(err.startsWith("ctphi: I/O error: cannot inspect the output paths of the run: ")
                    && err.endsWith("; nothing was created or removed\n") && err.lines().count() == 1, err);
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        assertEquals(1, snapshot(locked).size());
    }

    // ------------------------------------------------------------------ rejected inputs

    @Test
    void noNetworkIsSelected() throws IOException {
        String d = file("d.ctm", GRAPH);
        String n = file("n.ctm", Composed.HANDSHAKE);
        String select = "error E-MODEL-SELECT: ";
        rejects(List.of(select + "the model files declare no network"), d);
        rejects(List.of(select + "the model files declare no network named 'X'"), d, n, "--model", "X");
        rejects(List.of(select + "the model files declare no network named '" + "x".repeat(32) + "...'"), n, "--model",
                "x".repeat(40));
        rejects(List.of(select + "the model files declare no network named 'a\\u000ab'"), n, "--model", "a\nb");
        rejects(List.of(select + "the model 'D' is a dtg, not a network"), n, d, "--model", "D");
        String p = file("p.ctm", Composed.TWO_ORIGINS.replace("network N", "network P"));
        rejects(List.of(select + "the model files declare 2 networks: 'N', 'P'; choose one with --model"), n, d, p);
        rejects(List.of(select + "the model files declare 2 networks: 'P', 'N'; choose one with --model"), p, n);
        StringBuilder five = new StringBuilder();
        for (String name : List.of("Q1", "Q2", "Q".repeat(33), "Q4", "Q5")) {
            five.append(Composed.TWO_ORIGINS.replace("network N", "network " + name)).append('\n');
        }
        String names = "'Q1', 'Q2', '" + "Q".repeat(32) + "...', 'Q4', 'Q5'";
        String q = file("q.ctm", five.toString());
        rejects(List.of(select + "the model files declare 5 networks: " + names + "; choose one with --model"), q);
        rejects(List.of(select + "the model files declare 7 networks: " + names
                + ", and 2 more; choose one with --model"), q, n, p);
    }

    @Test
    void aNameInTwoFiles() throws IOException {
        String n = file("n.ctm", Composed.HANDSHAKE);
        String odd = file("x\ny.ctm", Composed.HANDSHAKE);
        rejects(List.of("'@in/x\\u000ay.ctm':1:9: error E-CTM-NAME-DUP: declaration 'N' is declared in @in/n.ctm and in"
                + " @in/x\\u000ay.ctm"), n, odd);
    }

    @Test
    void everyFileIsReadToItsEnd() throws IOException {
        String b = file("b.tg", "loc: 0 trans: TRUE => a ; ; goto 7 TRUE => a ; ; goto 8");
        String c = file("c.tg", "#locs 2 loc: 0");
        rejects(List.of("'@in/a.tg': error E-IO-READ: cannot read the file: no such file",
                "'@in/b.tg':1:34: error E-TG-LOC: goto 7: component b has no location 7",
                "'@in/b.tg':1:55: error E-TG-LOC: goto 8: component b has no location 8",
                "'@in/c.tg':1:7: warning W-TG-COUNT: '#locs' gives 2, but the file has 1"),
                "@in/a.tg", b, c);
        String m = file("m.ctm", "dtg true { events a; state q; init q; }");
        rejects(List.of("'@in/m.ctm':1:5: error E-CTM-RESERVED: 'true' is a reserved word and cannot be a name"),
                file("n.ctm", Composed.HANDSHAKE), m, "--model", "N");
        rejects(List.of("'@in/none.ctm': error E-IO-READ: cannot read the file: no such file",
                "'@in/m.ctm':1:5: error E-CTM-RESERVED: 'true' is a reserved word and cannot be a name"),
                "@in/none.ctm", m);
    }

    @Test
    void aModelOfAKindNotImplemented() throws IOException {
        composes(6, List.of("'@in/n.ctm':2:1: error E-FEATURE-UNAVAILABLE: 'rdtg' declarations are not implemented in"
                + " this build", REJECTED), file("n.ctm", Composed.HANDSHAKE + "\nrdtg R { events a; }\n"));
    }

    @Test
    void anArgumentThatIsTooLong() throws IOException {
        file("n.ctm", Composed.HANDSHAKE);
        int rest = 4097 - in.toString().length() - "/n.ctm".length();
        String path = in + "/".repeat(rest % 2) + "/.".repeat(rest / 2) + "/n.ctm";
        assertEquals(4097, path.length());
        rejects(List.of("'" + path + "': error E-IO-READ: cannot read the file: not a valid path"), path);
        composed("'N' composed, 5 states, 5 edges, constraints closed", path.replaceFirst("/\\./", "/"), "--model",
                "N");
    }

    @Test
    void aCopyOfAComponent() throws IOException {
        String text = "loc: 0 trans: TRUE => a ; ; goto 1 loc: 1";
        composes(0, List.of("'@in/B.tg':1:23: warning W-TG-LOCAL-SHARED: label 'a' is used in components A, B and"
                + " declared in no #sync; it is one event of the network",
                "wrote '@out/o.ctm': network 'system' composed, 7 states, 13 edges, constraints closed"),
                file("A.tg", text), file("B.tg", text));
        assertTrue(Files.readString(output).contains("  props A@0, A@1, B@0, B@1;\n"));
        rejects(List.of("'@in/D.tg':1:9: error E-TG-CLOCK-DUP: clock 'x' is declared by components C and D; Kronos"
                + " clocks are private and ctphi does not rename them; rename one"),
                file("C.tg", "#clocks x loc: 0"), file("D.tg", "#clocks x loc: 0"));
    }
}
