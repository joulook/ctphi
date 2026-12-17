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

package io.github.joulook.ctphi.cli.internal.output;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.joulook.ctphi.cli.internal.output.SyntheticRuns.Outcome;
import io.github.joulook.ctphi.cli.internal.output.SyntheticRuns.Scenario;
import io.github.joulook.ctphi.cli.internal.report.JsonWriter;
import io.github.joulook.ctphi.cli.internal.report.ReportFormat;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Compares the reports of the synthetic runs with the golden files in {@code fixtures/reports},
 * which the schema checker in {@code oracles/} validates, and the list of runs with the
 * fixtures' manifest. Each actual output is also written under {@code build/golden-actual} of this
 * project, for inspection.
 */
class GoldenReportsTest {

    private static final Path FIXTURES = Path.of(System.getProperty("ctphi.repository"), "fixtures", "reports");
    private static final Path ACTUAL = Path.of("build", "golden-actual");

    static Stream<Arguments> reports() {
        List<Arguments> reports = new ArrayList<>();
        for (Scenario scenario : SyntheticRuns.all()) {
            for (ReportFormat format : ReportFormat.values()) {
                reports.add(Arguments.of(scenario.name() + extension(format), scenario, format));
            }
        }
        return reports.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("reports")
    void reportMatchesItsGoldenFile(String file, Scenario scenario, ReportFormat format) throws IOException {
        Outcome outcome = SyntheticRuns.toStandardOutput(scenario, format);
        String actual = new String(outcome.stdout(), StandardCharsets.US_ASCII);
        compare(file, actual);
    }

    @Test
    void manifestListsEveryRun() throws IOException {
        StringWriter text = new StringWriter();
        JsonWriter json = new JsonWriter(text);
        json.beginObject().name("reports").beginArray();
        for (Scenario scenario : SyntheticRuns.all()) {
            OptionalInt exit = SyntheticRuns.toStandardOutput(scenario, ReportFormat.JSON).exit();
            json.beginObject();
            json.name("name").value(scenario.name());
            json.name("command").value(scenario.kind().id());
            json.name("selection").beginArray();
            for (String selected : scenario.selection()) {
                json.value(selected);
            }
            json.endArray();
            json.name("exit");
            if (exit.isPresent()) {
                json.value(exit.getAsInt());
            } else {
                json.nullValue();
            }
            json.endObject();
        }
        json.endArray().endObject();
        text.write('\n');
        compare("manifest.json", text.toString());
    }

    private static void compare(String file, String actual) throws IOException {
        Files.createDirectories(ACTUAL);
        Files.writeString(ACTUAL.resolve(file), actual, StandardCharsets.US_ASCII);
        Path golden = FIXTURES.resolve(file);
        String expected = Files.exists(golden) ? Files.readString(golden, StandardCharsets.US_ASCII) : "<missing>";
        assertEquals(expected, actual, file);
    }

    private static String extension(ReportFormat format) {
        return format == ReportFormat.JSON ? ".json" : ".txt";
    }
}
