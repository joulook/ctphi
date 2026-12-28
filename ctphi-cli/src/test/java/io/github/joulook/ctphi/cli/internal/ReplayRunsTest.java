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

import io.github.joulook.ctphi.cli.internal.output.ReplayFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Runs the command {@code replay} on the committed files and compares each report with the list
 * {@code fixtures/replay/runs.txt}, whose outcomes were derived by hand.
 */
class ReplayRunsTest {

    private static final Path FIXTURES = Path.of(System.getProperty("ctphi.repository"), "fixtures");
    private static final Path REPLAY = FIXTURES.resolve("replay");
    private static final Pattern INPUT = Pattern.compile("input: +\"([^\"]*)\" (?:tg|ctm|ctp|ctc) (\\S+)");
    private static final Pattern DIAGNOSTIC = Pattern.compile(
            "diagnostic: (?:error|warning) (\\S+) (?:-|\"([^\"]*)\"(?::(\\d+):(\\d+))?) \"(.*)\"");
    private static final Pattern RECORD = Pattern.compile("CTPHI-REPLAY \"([^\"]*)\" .*");
    private static final Pattern OUTCOME = Pattern.compile("  outcome: +(CONFIRMED|REJECTED)(?: \\(\"(.*)\"\\))?");

    /** The messages, by the name of the run; the list has only the codes. */
    private static final Map<String, List<String>> MESSAGES = Map.of(
            "no-certificate-for-the-selected-check", List.of("no given certificate is for a selected check"),
            "two-graphs", List.of("the certificates to replay are for checks on different models; replay them one"
                    + " model at a time with '--check'"),
            "unknown-check-selected", List.of("no check named 'absent' in the property file"),
            "combination", List.of("the operator '&&' is not implemented in this build"),
            "other-member", List.of("the member 'oblig' is not implemented in this build"),
            "other-method", List.of("the option 'backend lbl' is not implemented in this build"),
            "check-on-a-network", List.of("the member 'sd' on a network is not implemented in this build"),
            "check-on-component-files", List.of("the member 'sd' on a network is not implemented in this build"),
            "register-graph-beside-the-graph", List.of("'rdtg' declarations are not implemented in this build"));

    /**
     * One run of the list.
     *
     * @param name its name
     * @param arguments the arguments, with files relative to the fixtures
     * @param exit the exit code
     * @param results the lines on diagnostics and records
     */
    record Run(String name, List<String> arguments, int exit, List<String> results) {

        /** Returns the arguments with the paths of the files. */
        List<String> paths() {
            return arguments.stream().map(argument -> argument.matches(".*\\.(tg|ctm|ctp|ctc)")
                    ? FIXTURES.resolve(argument).toString() : argument).toList();
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static List<Run> runs() throws IOException {
        List<Run> runs = new ArrayList<>();
        for (String block : Files.readString(REPLAY.resolve("runs.txt")).split("\n\n+")) {
            List<String> lines = block.lines().filter(line -> !line.startsWith("#")).toList();
            if (!lines.isEmpty()) {
                runs.add(new Run(after("run ", lines.get(0)), List.of(after("args ", lines.get(1)).split(" ")),
                        Integer.parseInt(after("exit ", lines.get(2))), lines.subList(3, lines.size())));
            }
        }
        return runs;
    }

    private static String after(String prefix, String line) {
        assertTrue(line.startsWith(prefix), line);
        return line.substring(prefix.length());
    }

    private static String relative(String path) {
        return FIXTURES.relativize(Path.of(path)).toString();
    }

    private static List<String> with(List<String> arguments, String... more) {
        List<String> all = new ArrayList<>(arguments);
        all.addAll(List.of(more));
        return all;
    }

    @ParameterizedTest
    @MethodSource("runs")
    void theReportIsTheOneDerivedByHand(Run run) throws IOException {
        List<String> lines = ReplayRuns.run(run.paths());
        List<String> results = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            Matcher input = INPUT.matcher(lines.get(i));
            Matcher diagnostic = DIAGNOSTIC.matcher(lines.get(i));
            Matcher certificate = RECORD.matcher(lines.get(i));
            if (input.matches() && run.exit() != 3) {
                assertEquals(ReplayFiles.digest(Path.of(input.group(1))), input.group(2), input.group(1));
            } else if (diagnostic.matches()) {
                results.add("diagnostic " + (diagnostic.group(2) == null ? "-" : relative(diagnostic.group(2))) + " "
                        + (diagnostic.group(3) == null ? "0:0" : diagnostic.group(3) + ":" + diagnostic.group(4))
                        + " " + diagnostic.group(1));
                messages.add(diagnostic.group(5));
            } else if (certificate.matches()) {
                Matcher outcome = OUTCOME.matcher(lines.get(++i));
                assertTrue(outcome.matches(), lines.get(i));
                results.add("record " + relative(certificate.group(1)) + " " + outcome.group(1)
                        + (outcome.group(2) == null ? "" : " " + outcome.group(2)));
            }
        }
        assertEquals(run.results(), results);
        assertEquals(Integer.toString(run.exit()), lines.get(0));
        assertEquals(List.of("status: interrupted=no exit=" + run.exit(), "END ctphi-report-1"),
                lines.subList(lines.size() - 2, lines.size()));
        if (MESSAGES.containsKey(run.name())) {
            assertEquals(MESSAGES.get(run.name()), messages);
        }

        List<String> json = ReplayRuns.run(with(run.paths(), "--format", "json"));
        assertEquals(Integer.toString(run.exit()), json.get(0));
        assertEquals(List.of("  \"interrupted\": false,", "  \"exit\": " + run.exit() + ",",
                "  \"end\": \"ctphi-report-1\"", "}"), json.subList(json.size() - 4, json.size()));
    }

    @Test
    void theMessagesAreOfRunsInTheList() throws IOException {
        Set<String> names = new HashSet<>();
        for (Run run : runs()) {
            assertTrue(names.add(run.name()), run.name());
        }
        assertTrue(names.containsAll(MESSAGES.keySet()));
    }

    /** The name of a network changes nothing in a run on a model file. */
    @Test
    void theNameOfANetworkHasNoEffectOnAModelFile() throws IOException {
        Run run = runs().stream().filter(r -> r.name().equals("name-given-with-a-model-file")).findFirst()
                .orElseThrow();
        List<String> without = new ArrayList<>(run.paths());
        assertEquals("net", without.remove(without.size() - 1));
        assertEquals("--model-name", without.remove(without.size() - 1));
        assertEquals(ReplayRuns.run(without), ReplayRuns.run(run.paths()));
    }

    /** The page on the command shows the files of its example and their report, but for the version of the build. */
    @Test
    void theExampleOfTheDocumentation() throws IOException {
        Path example = REPLAY.resolve("server");
        String page = Files.readString(FIXTURES.resolveSibling("docs").resolve("REPLAYING.md"));
        assertTrue(page.contains("```\n" + Files.readString(example.resolve("server.ctm")) + "```\n"));
        assertTrue(page.contains("```\n" + Files.readString(example.resolve("server.ctp")) + "```\n"));
        String certificate = Files.readString(example.resolve("fast.ctc"));
        assertTrue(page.contains("```\n" + certificate.substring(certificate.indexOf("start ")) + "```\n"));

        List<String> names = List.of("server.ctm", "server.ctp", "fast.ctc", "in-time.ctc");
        String command = "$ ctphi replay " + String.join(" ", names) + "\n";
        int start = page.indexOf(command) + command.length();
        List<String> shown = new ArrayList<>(page.substring(start, page.indexOf("```", start)).lines().toList());
        List<String> report = new ArrayList<>(ReplayRuns.run(names.stream()
                .map(name -> example.resolve(name).toString()).toList()));
        assertEquals("1", report.remove(0));
        assertTrue(shown.remove(1).startsWith("tool:  "));
        assertTrue(report.remove(1).startsWith("tool:  "));
        assertEquals(shown, report.stream().map(line -> line.replace(example + "/", "")).toList());
    }

    private static List<Path> files(Path directory, String ending) throws IOException {
        try (Stream<Path> files = Files.walk(directory)) {
            return files.filter(file -> file.toString().matches(".*\\." + ending)).sorted().toList();
        }
    }

    @Test
    void everyCertificateIsInARun() throws IOException {
        Set<String> named = new TreeSet<>();
        for (Run run : runs()) {
            run.arguments().stream().filter(argument -> argument.matches("replay/.*\\.ctc")).forEach(named::add);
        }
        assertEquals(named, new TreeSet<>(files(REPLAY, "ctc").stream().map(Path::toString)
                .map(ReplayRunsTest::relative).toList()));
    }

    /** No certificate has a wrong digest: what does not match in a run is the files that it is given. */
    @Test
    void theDigestsAreThoseOfTheFilesBeside() throws IOException {
        List<Path> certificates = files(REPLAY, "ctc");
        assertTrue(certificates.size() > 10);
        for (Path certificate : certificates) {
            Set<String> models = new HashSet<>();
            for (Path model : files(certificate.getParent(), "(tg|ctm)")) {
                models.add(ReplayFiles.digest(model));
            }
            List<Path> properties = files(certificate.getParent(), "ctp");
            assertEquals(1, properties.size());
            for (String line : Files.readAllLines(certificate)) {
                if (line.startsWith("model ")) {
                    assertTrue(models.contains(after("model ", line)), certificate + ": " + line);
                } else if (line.startsWith("property ")) {
                    assertEquals("property " + ReplayFiles.digest(properties.get(0)), line, certificate.toString());
                }
            }
        }
    }
}
