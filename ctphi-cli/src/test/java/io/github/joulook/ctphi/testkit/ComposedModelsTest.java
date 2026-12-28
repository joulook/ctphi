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

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.frontend.api.ComposedGraph;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Compares the sizes of the composed graphs of the component models with the list beside them. */
class ComposedModelsTest {

    private static final Path MODELS = Composed.METRO.getParent();

    @Test
    void everyModelHasTheListedSize() throws IOException {
        List<Path> files;
        try (Stream<Path> all = Files.walk(MODELS)) {
            files = all.filter(path -> path.toString().endsWith(".tg")).sorted().toList();
        }
        List<Path> groups = files.stream().map(Path::getParent).distinct().toList();
        assertEquals(22, groups.size());
        List<String> actual = new ArrayList<>();
        for (Path group : groups) {
            Budget budget = Budget.unlimited();
            List<Path> components = files.stream().filter(file -> file.getParent().equals(group)).toList();
            try (Composed.Input input = Composed.read(components, budget);
                    ComposedGraph composed = input.compose(budget)) {
                actual.add("group " + MODELS.relativize(group).toString().replace('\\', '/') + " states "
                        + composed.graph().stateCount() + " edges " + composed.graph().edgeCount());
            }
            assertEquals(0, budget.accountedMemory());
        }
        actual.sort(null);
        List<String> expected = new ArrayList<>(
                Files.readAllLines(MODELS.resolve("composed.txt"), StandardCharsets.UTF_8));
        expected.sort(null);
        assertEquals(String.join("\n", expected), String.join("\n", actual));
    }
}
