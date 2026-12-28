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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.cli.internal.ComposeRuns;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.frontend.api.ComposedGraph;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Compares the composed graphs of the component models with the list of their sizes, and with their files. */
class ComposedModelsTest {

    private static final Path MODELS = Composed.METRO.getParent();

    /** Returns the component files of each model by its name in the list. */
    private static Map<String, List<Path>> models() throws IOException {
        Map<String, List<Path>> models = new TreeMap<>();
        try (Stream<Path> all = Files.walk(MODELS)) {
            for (Path file : all.filter(path -> path.toString().endsWith(".tg")).sorted().toList()) {
                models.computeIfAbsent(MODELS.relativize(file.getParent()).toString().replace('\\', '/'),
                        name -> new ArrayList<>()).add(file);
            }
        }
        assertEquals(22, models.size());
        return models;
    }

    /** Compares lines {@code group NAME states S edges E} with the list. */
    private static void compare(List<String> actual) throws IOException {
        actual.sort(null);
        List<String> expected = new ArrayList<>(
                Files.readAllLines(MODELS.resolve("composed.txt"), StandardCharsets.UTF_8));
        expected.sort(null);
        assertEquals(String.join("\n", expected), String.join("\n", actual));
    }

    @Test
    void everyModelHasTheListedSize() throws IOException {
        List<String> actual = new ArrayList<>();
        for (Map.Entry<String, List<Path>> model : models().entrySet()) {
            Budget budget = Budget.unlimited();
            try (Composed.Input input = Composed.read(model.getValue(), budget);
                    ComposedGraph composed = input.compose(budget)) {
                actual.add("group " + model.getKey() + " states " + composed.graph().stateCount() + " edges "
                        + composed.graph().edgeCount());
            }
            assertEquals(0, budget.accountedMemory());
        }
        compare(actual);
    }

    @Test
    void theCommandWritesEveryModel(@TempDir Path directory) throws IOException {
        List<String> actual = new ArrayList<>();
        Path output = directory.resolve("o.ctm");
        String start = "ctphi: wrote '" + output + "': network 'system' composed, ";
        for (Map.Entry<String, List<Path>> model : models().entrySet()) {
            List<String> arguments = new ArrayList<>(model.getValue().stream().map(Path::toString).toList());
            arguments.addAll(List.of("--output", output.toString(), "--max-states", "200000"));
            List<String> lines = ComposeRuns.run(arguments);
            assertEquals("0", lines.get(0), lines.toString());
            String summary = lines.get(lines.size() - 1);
            assertTrue(summary.startsWith(start), summary);
            String[] words = summary.substring(start.length()).split("[ ,]+");
            actual.add("group " + model.getKey() + " states " + words[0] + " edges " + words[2]);
            try (Composed.Input input = Composed.read(model.getValue(), Budget.unlimited());
                    ComposedGraph composed = input.compose(Budget.unlimited())) {
                ComposedFiles.checkEqual(output, "system", composed);
            }
        }
        compare(actual);
    }
}
