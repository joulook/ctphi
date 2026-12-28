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

import io.github.joulook.ctphi.cli.internal.output.ReplayFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Runs {@code replay} on certificates that an event comes too early or too late, for every time between
 * the two events from below the lower bound to above the upper bound. By the page on the format, the first
 * kind is confirmed exactly for the times less than every allowed time, and the second exactly for
 * those greater than every allowed time.
 */
class ReplayBoundsTest {

    private static final int LARGEST_BOUND = 4;
    private static final String REJECTED = "REJECTED (\"the time from the trigger position to the decided position does"
            + " not violate the bounds\")";

    @TempDir
    Path directory;

    /**
     * The first event occurs at time 0 and the second after a time that the certificate chooses. If the source
     * comes first, the bounds are the allowed times; if the target does, they are the allowed times negated
     * and exchanged.
     */
    @ParameterizedTest
    @CsvSource({"a, b, target", "b, a, source"})
    void aTimeIsTooEarlyOrTooLateExactlyOutsideTheBounds(String first, String second, String awaited)
            throws IOException {
        Path model = Files.writeString(directory.resolve("model.ctm"), "dtg answer { events a, b; state q0 {" + first
                + "}; state q1 {" + second + "}; state q2; edge q0 -> q1 [0,20]; edge q1 -> q2 [1,1];"
                + " edge q2 -> q2 [1,1]; init q0; }\n");
        StringBuilder checks = new StringBuilder();
        for (int lower = 0; lower <= LARGEST_BOUND; lower++) {
            for (int upper = lower; upper <= LARGEST_BOUND; upper++) {
                String bounds = awaited.equals("target") ? lower + ", " + upper
                        : negated(upper) + ", " + negated(lower);
                checks.append("check c").append(lower).append('_').append(upper).append(" { sd(a, b, ").append(bounds)
                        .append("); }\n");
            }
        }
        Path property = Files.writeString(directory.resolve("property.ctp"), checks);
        List<String> arguments = new ArrayList<>(List.of(model.toString(), property.toString()));
        List<String> expected = new ArrayList<>(List.of("inputs: accepted", "stop: none",
                "model: dtg \"answer\", states 3, edges 3"));
        for (int lower = 0; lower <= LARGEST_BOUND; lower++) {
            for (int upper = lower; upper <= LARGEST_BOUND; upper++) {
                for (int time = 0; time <= LARGEST_BOUND + 2; time++) {
                    for (String kind : List.of("early", "late")) {
                        String check = "c" + lower + "_" + upper;
                        String name = check + "-" + time + "-" + kind + ".ctc";
                        arguments.add(Files.writeString(directory.resolve(name), String.join("\n",
                                "ctphi-certificate-1", "tool 0.1.0", "model " + ReplayFiles.digest(model),
                                "property " + ReplayFiles.digest(property), "check " + check, "job " + check + ".1",
                                "witness " + awaited + "-too-" + kind, "start q0", "node 1 step q0 1 " + time,
                                "node 2 step q1 1 1", "node 3 step q2 1 1", "part 1", "part 2", "part 3",
                                "trigger 0", "decided 1", "loop 2", "end") + "\n").toString());
                        boolean violated = kind.equals("early") ? time < lower : time > upper;
                        expected.add(name + " " + (violated ? "CONFIRMED" : REJECTED));
                    }
                }
            }
        }
        expected.add("status: interrupted=no exit=1");
        List<String> lines = ReplayRuns.run(arguments);
        assertEquals("1", lines.get(0));
        assertEquals(expected, ReplayFiles.summary(String.join("\n", lines.subList(1, lines.size()))));
    }

    private static String negated(int bound) {
        return bound == 0 ? "0" : "-" + bound;
    }
}
