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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Writes the files of a run of {@code replay} for tests: a model with one source and no target, a
 * property file, and certificates made for these two.
 */
public final class ReplayFiles {

    /** A graph with 2 states and 2 edges: the source {@code a} at time 0, and never the target {@code b}. */
    public static final String MODEL = "dtg waiting { events a, b; state q0 {a}; state q1; edge q0 -> q1 [1,1];"
            + " edge q1 -> q1 [1,1]; init q0; }\n";

    /** Two checks that the model violates. */
    public static final String PROPERTY = "check within5 { sd(a, b, 0, 5); }\n"
            + "check within7 on waiting { sd(a, b, 0, 7); }\n";

    private final Path directory;
    private final Path model;
    private final Path property;

    /**
     * Writes the model and the property file.
     *
     * @param directory where the files go
     * @param model the text of the model file {@code model.ctm}
     * @param property the text of the property file {@code property.ctp}
     * @throws IOException if a file cannot be written
     */
    public ReplayFiles(Path directory, String model, String property) throws IOException {
        this.directory = directory;
        this.model = Files.writeString(directory.resolve("model.ctm"), model);
        this.property = Files.writeString(directory.resolve("property.ctp"), property);
    }

    /**
     * Returns the model file.
     *
     * @return the path
     */
    public Path model() {
        return model;
    }

    /**
     * Returns the property file.
     *
     * @return the path
     */
    public Path property() {
        return property;
    }

    /**
     * Writes a certificate that the target is too late. At its decided position {@code times + 1}
     * time units have passed.
     *
     * @param name the name of the file
     * @param check the check that it names
     * @param times how often the step without an event is repeated before the decided position
     * @return the path
     * @throws IOException if the file cannot be written
     */
    public Path tooLate(String name, String check, String times) throws IOException {
        return write(name, check, List.of("node 1 step q0 1 1", "node 2 step q1 1 1", "node 3 pow 2 " + times),
                3);
    }

    /**
     * Writes a certificate that the target is too late, whose run waits more than 2 to the power
     * {@code doublings} time units, so that its replay needs numbers of so many bits.
     *
     * @param name the name of the file
     * @param check the check that it names
     * @param doublings the number of nodes that each double the one before
     * @return the path
     * @throws IOException if the file cannot be written
     */
    public Path doubling(String name, String check, int doublings) throws IOException {
        List<String> nodes = new ArrayList<>(List.of("node 1 step q0 1 1", "node 2 step q1 1 1"));
        for (int node = 3; node < 3 + doublings; node++) {
            nodes.add("node " + node + " cat " + (node - 1) + " " + (node - 1));
        }
        return write(name, check, nodes, 2 + doublings);
    }

    private Path write(String name, String check, List<String> nodes, int middle) throws IOException {
        List<String> lines = new ArrayList<>(List.of("ctphi-certificate-1", "tool 0.1.0", "model " + digest(model),
                "property " + digest(property), "check " + check, "job " + check + ".1", "witness target-too-late",
                "start q0"));
        lines.addAll(nodes);
        lines.addAll(List.of("part 1", "part " + middle, "part 2", "trigger 0", "decided 2", "loop 2", "end"));
        return Files.writeString(directory.resolve(name), String.join("\n", lines) + "\n");
    }

    /**
     * Returns the digest of a file.
     *
     * @param file the file
     * @return its SHA-256 digest in 64 lower-case hexadecimal digits
     * @throws IOException if the file cannot be read
     */
    public static String digest(Path file) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Shortens a text report to what a run decides: the code of each diagnostic, the lines on the inputs,
     * the stop and the model, the name of the file and the outcome of each record, and the status.
     *
     * @param report the text report, which must end with its marker
     * @return the lines, without repeated spaces
     */
    public static List<String> summary(String report) {
        List<String> lines = report.lines().toList();
        if (!lines.get(lines.size() - 1).equals("END ctphi-report-1")) {
            throw new AssertionError("no complete report: " + report);
        }
        List<String> kept = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.startsWith("diagnostic: ")) {
                kept.add(line.split(" ")[2]);
            } else if (line.startsWith("CTPHI-REPLAY ")) {
                String path = line.substring(line.indexOf('"') + 1, line.indexOf('"', line.indexOf('"') + 1));
                kept.add(Path.of(path).getFileName() + " " + lines.get(++i).strip().replaceFirst("^\\w+: +", ""));
            } else if (line.startsWith("inputs:") || line.startsWith("stop:") || line.startsWith("model:")
                    || line.startsWith("status:")) {
                kept.add(line.replaceAll(" +", " "));
            }
        }
        return kept;
    }
}
