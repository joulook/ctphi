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

package io.github.joulook.ctphi.syntax.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Reads the models in {@code fixtures/kronos} and compares what comes out with the list
 * {@code expected.txt} there, which was written from the files and not from a reader.
 */
class KronosModelsTest {

    private static final Path MODELS = Path.of(System.getProperty("ctphi.repository"), "fixtures", "kronos");
    private static final Pattern LINE = Pattern.compile("group \\S.*"
            + "|file \\S+\\.tg locations \\d+ edges \\d+"
            + "|diag \\S+\\.tg \\d+:\\d+ [EW]-TG-[A-Z-]+"
            + "|network accepted clocks \\d+ channels \\d+ events \\d+ props \\d+|network (invalid|skipped)");

    private static List<String> expected() throws IOException {
        List<String> lines = Files.readAllLines(MODELS.resolve("expected.txt"), StandardCharsets.UTF_8);
        for (int i = 0; i < lines.size(); i++) {
            if (!LINE.matcher(lines.get(i)).matches()) {
                throw new AssertionError("expected.txt:" + (i + 1) + ": " + lines.get(i));
            }
        }
        return lines;
    }

    /** Returns the lines of one model: its files in the order of their names, the findings, the network. */
    private static List<String> lines(String group, List<String> names) throws IOException {
        Budget budget = Budget.unlimited();
        List<String> lines = new ArrayList<>(List.of("group " + group));
        List<Diagnostic> found = new ArrayList<>();
        List<ComponentFile> files = new ArrayList<>();
        for (String name : names) {
            List<Diagnostic> own = new ArrayList<>();
            ComponentFile file = TgReader.readTg(MODELS.resolve(group).resolve(name), name, budget, own::add);
            files.add(file);
            lines.add("file " + name + file.automaton().map(automaton -> " locations " + automaton.locationCount()
                    + " edges " + automaton.edgeCount()).orElse(" invalid"));
            own.sort(Comparator.comparingInt(Diagnostic::line).thenComparingInt(Diagnostic::column)
                    .thenComparing(Diagnostic::code));
            found.addAll(own);
        }
        List<Diagnostic> across = new ArrayList<>();
        ModelDeclaration network = NetworkStep.run(files, "system", budget, across::add);
        across.sort(Comparator.comparingInt((Diagnostic d) -> names.indexOf(d.file()))
                .thenComparingInt(Diagnostic::line).thenComparingInt(Diagnostic::column)
                .thenComparing(Diagnostic::code));
        found.addAll(across);
        for (Diagnostic diagnostic : found) {
            lines.add("diag " + diagnostic.file() + " " + diagnostic.line() + ":" + diagnostic.column() + " "
                    + diagnostic.code());
        }
        lines.add(network instanceof NetworkDeclaration declaration ? sizes(declaration.network()) : "network invalid");
        files.forEach(ComponentFile::close);
        network.close();
        assertEquals(0, budget.accountedMemory());
        return lines;
    }

    private static String sizes(Network network) {
        return "network accepted clocks " + network.clockCount() + " channels " + network.channelCount() + " events "
                + network.eventCount() + " props " + network.propositionCount();
    }

    @Test
    void everyModelGivesWhatTheListSays() throws IOException {
        List<String> actual = new ArrayList<>();
        String group = null;
        List<String> names = new ArrayList<>();
        for (String line : expected()) {
            if (line.startsWith("group ")) {
                group = line.substring(6);
                names.clear();
            } else if (line.startsWith("file ")) {
                names.add(line.split(" ")[1]);
            } else if (line.startsWith("network ")) {
                actual.addAll(lines(group, names));
            }
        }
        assertEquals(String.join("\n", expected()), String.join("\n", actual));
    }

    @Test
    void theListNamesEveryFileOnce() throws IOException {
        List<String> listed = new ArrayList<>();
        List<String> groups = new ArrayList<>();
        for (String line : expected()) {
            if (line.startsWith("group ")) {
                groups.add(line.substring(6));
            } else if (line.startsWith("file ")) {
                listed.add(groups.get(groups.size() - 1) + "/" + line.split(" ")[1]);
            }
        }
        assertEquals(groups.stream().sorted().distinct().toList(), groups);
        assertEquals(22, groups.size());
        assertEquals(82, listed.size());
        try (Stream<Path> files = Files.walk(MODELS)) {
            assertEquals(files.filter(Files::isRegularFile).map(path -> MODELS.relativize(path).toString()
                    .replace('\\', '/')).filter(name -> name.endsWith(".tg")).sorted().toList(),
                    listed.stream().sorted().toList());
        }
    }
}
