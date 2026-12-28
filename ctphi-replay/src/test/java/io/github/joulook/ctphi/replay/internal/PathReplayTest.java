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

package io.github.joulook.ctphi.replay.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.syntax.api.ModelReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests of the times and counts at the boundaries of a path, and of the size of numbers. */
class PathReplayTest {

    private static final String DIGEST = "0123456789abcdef".repeat(4);

    @TempDir
    Path directory;

    private DtgDeclaration model(String graph) throws IOException {
        Path file = directory.resolve("model.ctm");
        Files.writeString(file, "dtg model { " + graph + " }");
        return (DtgDeclaration) ModelReader.readCtm(file, Budget.unlimited(), diagnostic -> { }).declarations().get(0);
    }

    /** What is known at the decided position, as state, time and the two counts. */
    private static String at(DtgDeclaration model, String nodes, String parts, String positions) throws IOException {
        String[] marks = positions.split("/");
        String text = "ctphi-certificate-1\ntool t\nmodel " + DIGEST + "\nproperty " + DIGEST
                + "\ncheck c\njob j\nwitness target-missing\nstart q0\n" + nodes + parts + "trigger " + marks[0]
                + "\ndecided " + marks[1] + "\nloop " + marks[2] + "\nend\n";
        Budget budget = Budget.unlimited();
        Reservation storage = budget.reserve(0);
        Certificate certificate = CertificateParser.read(
                new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII)), "c", budget, diagnostic -> {
                    throw new AssertionError(diagnostic);
                }, storage).certificate();
        PathReplay path = new PathReplay(model, 0, 1, certificate, storage, budget.meter());
        assertEquals(null, path.check());
        PathReplay.Boundary boundary = path.decided();
        return model.stateName(boundary.state()) + " " + boundary.time() + " " + boundary.firstCount() + " "
                + boundary.secondCount();
    }

    @Test
    void addsUpTimesAndCountsAlongThePath() throws IOException {
        DtgDeclaration cycle = model("events a, b; state q0; state q1 {a}; state q2 {a}; state q3 {b}; "
                + "edge q0 -> q1 [4,4]; edge q1 -> q2 [3,3]; edge q2 -> q3 [1,1]; edge q3 -> q2 [2,2]; init q0;");
        String nodes = "node 1 step q0 1 4\nnode 2 step q1 1 3\nnode 3 step q2 1 1\nnode 4 step q3 1 2\n"
                + "node 5 cat 3 4\nnode 6 cat 1 2\n";
        String parts = "part 1\npart 2\npart 3\npart 4\npart 3\npart 4\n";
        List<String> found = new ArrayList<>();
        for (int position = 0; position <= 4; position++) {
            found.add(at(cycle, nodes, parts, "0/" + position + "/4"));
        }
        found.add(at(cycle, nodes, parts + "part 3\n", "5/5/5"));
        assertEquals(List.of("q0 0 0 0", "q1 4 1 0", "q2 7 2 0", "q3 8 2 1", "q2 10 3 1", "q3 11 3 2"), found);
        // The same with the middle in one part, once and seven times.
        assertEquals("q2 7 2 0", at(cycle, nodes, "part 6\npart 5\n", "0/1/1"));
        assertEquals("q2 10 3 1", at(cycle, nodes, "part 6\npart 5\npart 5\n", "0/2/2"));
        assertEquals("q2 28 9 7", at(cycle, nodes + "node 7 pow 5 7\n", "part 6\npart 7\npart 5\n", "0/2/2"));
    }

    @Test
    void countsAnEventInsideASequenceAndInTheFirstState() throws IOException {
        DtgDeclaration model = model("events e, f; state q0 {e, f}; state q1 {f}; state q2; edge q0 -> q1 [1,1]; "
                + "edge q1 -> q2 [1,1]; edge q2 -> q2 [1,1]; init q0;");
        String nodes = "node 1 step q0 1 1\nnode 2 step q1 1 1\nnode 3 cat 1 2\nnode 4 step q2 1 1\n";
        assertEquals("q0 0 1 1", at(model, nodes, "part 3\npart 4\n", "0/0/1"));
        assertEquals("q2 2 1 2", at(model, nodes, "part 3\npart 4\n", "0/1/1"));
    }

    @Test
    void refusesANumberLongerThanTheMachineHas() {
        assertEquals(56, Sizes.number(0));
        assertEquals(64, Sizes.number(1));
        assertEquals(64, Sizes.number(64));
        assertEquals(72, Sizes.number(65));
        assertEquals(40 + 16 + (1L << 28), Sizes.number(Integer.MAX_VALUE));
        assertEquals(LimitExceeded.Kind.MEMORY,
                assertThrows(LimitExceeded.class, () -> Sizes.number(Integer.MAX_VALUE + 1L)).kind());
        assertEquals(Sizes.MAX_ARRAY, Sizes.grown(1 << 30));
        assertEquals(LimitExceeded.Kind.MEMORY,
                assertThrows(LimitExceeded.class, () -> Sizes.grown(Sizes.MAX_ARRAY)).kind());
    }
}
