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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.cli.api.ExitCode;
import io.github.joulook.ctphi.cli.internal.output.StartValidation;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests the start of the commands {@code check}, {@code compose} and {@code replay} through the
 * command line: the grammar's usage errors, the validation of output paths against the inputs, and
 * the refusal of a command that this build does not implement. Every case checks that no input,
 * existing output file or evidence directory changed, and that nothing was created.
 */
class CommandStartTest {

    @TempDir
    Path dir;

    private Path model;
    private Path property;
    private Path certificate;
    private Path existingOutput;
    private Map<Path, byte[]> before;

    /** The outcome of one run: its exit code and what it wrote to each stream, a report to its own. */
    private record Outcome(ExitCode code, String out, String report, String err) {
    }

    @BeforeEach
    void createFiles() throws IOException {
        model = Files.writeString(dir.resolve("m.ctm"), "dtg D { }\n");
        property = Files.writeString(dir.resolve("p.ctp"), "check c1 : sd(a,b,0,1);\n");
        certificate = Files.writeString(dir.resolve("c1.ctc"), "certificate\n");
        existingOutput = Files.writeString(dir.resolve("old.json"), "an old report\n");
        before = snapshot();
    }

    private Outcome run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream report = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        ExitCode code = Cli.run(List.of(args), new PrintStream(out, false, StandardCharsets.UTF_8), report,
                new PrintStream(err, false, StandardCharsets.UTF_8));
        return new Outcome(code, out.toString(StandardCharsets.UTF_8), report.toString(StandardCharsets.UTF_8),
                err.toString(StandardCharsets.UTF_8));
    }

    /** Runs the command line, checks the exit code and that the file tree is unchanged. */
    private Outcome expect(ExitCode code, String... args) throws IOException {
        Outcome outcome = run(args);
        assertEquals(code, outcome.code(), outcome.err());
        assertEquals("", outcome.out() + outcome.report());
        assertTrue(outcome.err().startsWith("ctphi: "), outcome.err());
        if (code != ExitCode.USAGE_ERROR) {
            assertEquals(1, outcome.err().split("\n").length, outcome.err());
        }
        Map<Path, byte[]> after = snapshot();
        assertEquals(before.keySet(), after.keySet(), "nothing is created or removed");
        for (Map.Entry<Path, byte[]> entry : before.entrySet()) {
            assertArrayEquals(entry.getValue(), after.get(entry.getKey()), entry.getKey().toString());
        }
        return outcome;
    }

    /** Runs {@code replay} past its start: the inputs of these tests are refused, in a report. */
    private void expectReportOfRefusedInputs(String... args) {
        Outcome outcome = run(args);
        assertEquals(ExitCode.INPUT_REJECTED, outcome.code(), outcome.err());
        assertEquals("", outcome.out() + outcome.err());
        assertTrue(outcome.report().endsWith("status: interrupted=no exit=4\nEND ctphi-report-1\n"), outcome.report());
    }

    private String p(Path path) {
        return path.toString();
    }

    // ------------------------------------------------------------------ an unavailable command

    @Test
    void theNameOfANetworkIsAnIdentifierThatIsNotReserved() throws IOException {
        Path tg = Files.writeString(dir.resolve("Named.tg"), "loc: 0");
        Path property = Files.writeString(dir.resolve("Named.ctp"), "");
        before = snapshot();
        for (String name : List.of("3x", "a b", "true", "false", "fresh")) {
            Outcome outcome = expect(ExitCode.USAGE_ERROR, "check", p(tg), p(property), "--model-name", name);
            assertTrue(outcome.err().startsWith("ctphi: the option --model-name needs an identifier that is no"
                    + " reserved word, not "), outcome.err());
        }
    }

    @Test
    void unavailableCheckLeavesAnExistingOutputUnchanged() throws IOException {
        Outcome outcome = expect(ExitCode.TOOL_ERROR, "check", p(model), p(property), "--output", p(existingOutput));
        assertEquals("ctphi: the command 'check' is not implemented in this build\n", outcome.err());
    }

    /** The command {@code replay} runs: its report takes the place of an existing file. */
    @Test
    void replayPutsItsReportInThePlaceOfAnExistingOutput() throws IOException {
        Outcome outcome = run("replay", p(model), p(property), p(certificate), "--output", p(existingOutput),
                "--format", "json");
        assertEquals(ExitCode.INPUT_REJECTED, outcome.code(), outcome.err());
        assertEquals("", outcome.out() + outcome.report() + outcome.err());
        String report = Files.readString(existingOutput);
        assertTrue(report.startsWith("{\n  \"schema\": \"ctphi-report-1\",\n"), report);
        assertEquals(before.keySet(), snapshot().keySet());
    }

    @Test
    void unavailableCheckDoesNotCreateTheEvidenceDirectory() throws IOException {
        expect(ExitCode.TOOL_ERROR, "check", p(model), p(property), "--evidence", p(dir.resolve("evidence")));
    }

    // ------------------------------------------------------------------ the grammar

    @Test
    void graphFilesAndModelFilesTogetherAreAUsageError() throws IOException {
        Path tg = Files.writeString(dir.resolve("a.tg"), "#states 1\n");
        before = snapshot();
        expect(ExitCode.USAGE_ERROR, "check", p(tg), p(model), p(property));
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(tg), p(property));
        expect(ExitCode.USAGE_ERROR, "compose", p(tg), p(model), "--output", p(dir.resolve("o.ctm")));
    }

    @Test
    void missingPropertyFileIsAUsageError() throws IOException {
        expect(ExitCode.USAGE_ERROR, "check", p(model));
        expect(ExitCode.USAGE_ERROR, "replay", p(model), p(certificate));
        expect(ExitCode.USAGE_ERROR, "check");
    }

    @Test
    void filesOutOfOrderOrOfTheWrongKindAreUsageErrors() throws IOException {
        expect(ExitCode.USAGE_ERROR, "check", p(property), p(model));
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), p(property));
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), p(certificate));
        expect(ExitCode.USAGE_ERROR, "replay", p(model), p(property));
        expect(ExitCode.USAGE_ERROR, "replay", p(model), p(certificate), p(property));
        expect(ExitCode.USAGE_ERROR, "compose", p(model), p(property), "--output", p(dir.resolve("o.ctm")));
        Outcome unknown = expect(ExitCode.USAGE_ERROR, "check", p(model), p(dir.resolve("p.txt")));
        assertTrue(unknown.err().contains(".tg, .ctm, .ctp and .ctc"), unknown.err());
    }

    @Test
    void composeNeedsAModelFileOutput() throws IOException {
        expect(ExitCode.USAGE_ERROR, "compose", p(model));
        expect(ExitCode.USAGE_ERROR, "compose", p(model), "--output", p(dir.resolve("o.json")));
    }

    @Test
    void modelSelectionDoesNotApplyToGraphFiles() throws IOException {
        Path tg = Files.writeString(dir.resolve("a.tg"), "#states 1\n");
        before = snapshot();
        expect(ExitCode.USAGE_ERROR, "compose", p(tg), "--model", "N", "--output", p(dir.resolve("o.ctm")));
    }

    @Test
    void optionsThatDoNotApplyToTheCommandAreUsageErrors() throws IOException {
        expect(ExitCode.USAGE_ERROR, "compose", p(model), "--check", "c1", "--output", p(dir.resolve("o.ctm")));
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--model", "N");
        expect(ExitCode.USAGE_ERROR, "replay", p(model), p(property), p(certificate), "--evidence",
                p(dir.resolve("e")));
    }

    @Test
    void optionsOtherThanCheckAreGivenOnce() throws IOException {
        expect(ExitCode.TOOL_ERROR, "check", p(model), p(property), "--check", "c1", "--check", "c2");
        Outcome repeated = expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--check", "c1", "--check",
                "c2", "--check", "c1");
        assertTrue(repeated.err().startsWith("ctphi: the check 'c1' is given twice\n"), repeated.err());
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--format", "json", "--format", "json");
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--warnings-as-errors",
                "--warnings-as-errors");
    }

    @Test
    void optionWithoutItsValueIsAUsageError() throws IOException {
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--output");
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--check", "");
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--format", "xml");
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--frobnicate");
    }

    @ParameterizedTest
    @ValueSource(strings = {"--max-states 0", "--max-states 9223372036854775807", "--max-memory 512",
        "--max-memory 64K", "--max-memory 8M", "--max-memory 2G", "--max-memory 1T", "--timeout 0",
        "--timeout 1500ms", "--timeout 30", "--timeout 30s", "--timeout 5m", "--timeout 2h"})
    void wellFormedLimitsAreAccepted(String option) throws IOException {
        String[] parts = option.split(" ");
        expect(ExitCode.TOOL_ERROR, "check", p(model), p(property), parts[0], parts[1]);
    }

    @ParameterizedTest
    @ValueSource(strings = {"--max-states -1", "--max-states 1.5", "--max-states 9223372036854775808",
        "--max-states +3", "--max-memory 1KB", "--max-memory k", "--max-memory 8388608T", "--max-memory 1k",
        "--timeout 1d", "--timeout ms", "--timeout 9223372036854775807s", "--timeout 1H", "--timeout ١"})
    void malformedLimitsAreUsageErrors(String option) throws IOException {
        String[] parts = option.split(" ");
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), parts[0], parts[1]);
    }

    @Test
    void limitsAreConvertedToTheBudgetsUnits() throws CommandLine.UsageError {
        CommandLine line = CommandLine.parse(CommandLine.Command.CHECK, List.of("m.ctm", "p.ctp", "--max-memory",
                "3K", "--timeout", "1500ms", "--max-states", "7"));
        assertEquals(3 * 1024, line.maxMemory());
        assertEquals(1_500_000_000L, line.timeoutNanos());
        assertEquals(7, line.maxStates());
        CommandLine plain = CommandLine.parse(CommandLine.Command.CHECK, List.of("m.ctm", "p.ctp", "--timeout",
                "2", "--max-memory", "5M"));
        assertEquals(2_000_000_000L, plain.timeoutNanos());
        assertEquals(5L << 20, plain.maxMemory());
        CommandLine none = CommandLine.parse(CommandLine.Command.CHECK, List.of("m.ctm", "p.ctp"));
        assertEquals(io.github.joulook.ctphi.core.api.Budget.NO_LIMIT, none.timeoutNanos());
    }

    @Test
    void doubleDashEndsTheOptions() throws IOException, CommandLine.UsageError {
        Path dashed = Files.writeString(dir.resolve("-m.ctm"), "dtg D { }\n");
        before = snapshot();
        expect(ExitCode.USAGE_ERROR, "check", "-m.ctm", p(property));
        CommandLine line = CommandLine.parse(CommandLine.Command.CHECK, List.of("--format", "json", "--",
                "-m.ctm", "--check.ctp"));
        assertEquals(List.of("-m.ctm", "--check.ctp"), line.inputs().stream().map(i -> i.path()).toList());
        assertTrue(Files.exists(dashed));
    }

    // ------------------------------------------------------------------ the output paths

    @Test
    void outputThatIsADirectoryIsAUsageError() throws IOException {
        Path sub = Files.createDirectory(dir.resolve("out"));
        before = snapshot();
        Outcome outcome = expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--output", p(sub));
        assertTrue(outcome.err().contains("is a directory"), outcome.err());
        assertTrue(Files.isDirectory(sub));
    }

    @Test
    void outputEqualToAnInputIsAUsageError() throws IOException {
        Path hardLink = Files.createLink(dir.resolve("hard.json"), model);
        Path symbolicLink = Files.createSymbolicLink(dir.resolve("sym.json"), model);
        Path linkedDir = Files.createSymbolicLink(dir.resolve("linked"), dir);
        before = snapshot();
        for (Path alias : List.of(model, hardLink, symbolicLink, linkedDir.resolve("m.ctm"),
                dir.resolve("x").resolve("..").resolve("m.ctm"))) {
            expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--output", p(alias));
            expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--output", p(alias), "--format", "json");
        }
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--output", p(property));
        expect(ExitCode.USAGE_ERROR, "replay", p(model), p(property), p(certificate), "--output", p(certificate));
        Path certLink = Files.createSymbolicLink(dir.resolve("cert-link.txt"), certificate);
        before = snapshot();
        expect(ExitCode.USAGE_ERROR, "replay", p(model), p(property), p(certificate), "--output", p(certLink));
    }

    /**
     * One certificate given twice to replay, by the same path, another spelling or a link, is a
     * usage error; two different files with equal content are two certificates.
     */
    @Test
    void certificateGivenTwiceIsAUsageError() throws IOException {
        Path hardLink = Files.createLink(dir.resolve("hard.ctc"), certificate);
        Path symbolicLink = Files.createSymbolicLink(dir.resolve("sym.ctc"), certificate);
        Path copy = Files.writeString(dir.resolve("copy.ctc"), "certificate\n");
        before = snapshot();
        Path respelled = dir.resolve("x").resolve("..").resolve("c1.ctc");
        for (Path again : List.of(certificate, hardLink, symbolicLink, respelled)) {
            Outcome outcome = expect(ExitCode.USAGE_ERROR, "replay", p(model), p(property), p(certificate), p(again));
            assertTrue(outcome.err().startsWith("ctphi: the input '" + again + "' is the input '"
                    + certificate + "', given before\n"), outcome.err());
        }
        Path missing = dir.resolve("missing.ctc");
        expect(ExitCode.USAGE_ERROR, "replay", p(model), p(property), p(missing), p(missing));
        expectReportOfRefusedInputs("replay", p(model), p(property), p(certificate), p(copy));
        expectReportOfRefusedInputs("replay", p(model), p(property), p(certificate), p(missing));
    }

    /**
     * One model file given twice, by the same path, another spelling, a hard link or a symbolic
     * link with another name, is a usage error for every command, for {@code .tg} and for
     * {@code .ctm} files; an existing output stays unchanged and nothing is created.
     */
    @Test
    void modelFileGivenTwiceIsAUsageError() throws IOException {
        Path component = Files.writeString(dir.resolve("a.tg"), "#states 1\n");
        Path componentLink = Files.createSymbolicLink(dir.resolve("b.tg"), component);
        Path componentHardLink = Files.createLink(dir.resolve("c.tg"), component);
        Path modelLink = Files.createSymbolicLink(dir.resolve("other.ctm"), model);
        before = snapshot();
        Map<List<Path>, List<Path>> cases = new LinkedHashMap<>();
        cases.put(List.of(component, component), List.of(component, component));
        cases.put(List.of(component, componentLink), List.of(componentLink, component));
        cases.put(List.of(componentHardLink, component), List.of(component, componentHardLink));
        cases.put(List.of(model, model), List.of(model, model));
        cases.put(List.of(model, dir.resolve("x").resolve("..").resolve("m.ctm")),
                List.of(dir.resolve("x").resolve("..").resolve("m.ctm"), model));
        cases.put(List.of(modelLink, model), List.of(model, modelLink));
        for (Map.Entry<List<Path>, List<Path>> entry : cases.entrySet()) {
            List<String> models = entry.getKey().stream().map(this::p).toList();
            String message = "ctphi: the input '" + entry.getValue().get(0) + "' is the input '"
                    + entry.getValue().get(1) + "', given before\n";
            for (String command : List.of("check", "replay", "compose")) {
                List<String> args = new ArrayList<>(List.of(command));
                args.addAll(models);
                if (!command.equals("compose")) {
                    args.add(p(property));
                }
                if (command.equals("replay")) {
                    args.add(p(certificate));
                }
                args.addAll(List.of("--output", command.equals("compose") ? p(dir.resolve("composed.ctm"))
                        : p(existingOutput)));
                Outcome outcome = expect(ExitCode.USAGE_ERROR, args.toArray(String[]::new));
                assertTrue(outcome.err().startsWith(message), outcome.err());
            }
        }
    }

    /**
     * The property file given twice is a usage error, as two property files are; so is one file
     * given as two inputs of different kinds through a link, a model file and the property file or
     * a certificate.
     */
    @Test
    void oneFileGivenAsTwoInputsIsAUsageError() throws IOException {
        Path propertyAsModel = Files.createSymbolicLink(dir.resolve("p-as-model.ctm"), property);
        Path modelAsCertificate = Files.createLink(dir.resolve("m-as-certificate.ctc"), model);
        Path certificateAsProperty = Files.createSymbolicLink(dir.resolve("c-as-property.ctp"), certificate);
        before = snapshot();
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), p(property), "--output", p(existingOutput));
        Outcome propertyTwice = expect(ExitCode.USAGE_ERROR, "check", p(propertyAsModel), p(property));
        assertEquals("ctphi: the input '" + property + "' is the input '" + propertyAsModel + "', given before\n",
                propertyTwice.err().lines().findFirst().orElseThrow() + "\n");
        Outcome modelTwice = expect(ExitCode.USAGE_ERROR, "replay", p(model), p(property), p(modelAsCertificate));
        assertTrue(modelTwice.err().startsWith("ctphi: the input '" + modelAsCertificate + "' is the input '"
                + model + "', given before\n"), modelTwice.err());
        Outcome certificateTwice = expect(ExitCode.USAGE_ERROR, "replay", p(model), p(certificateAsProperty),
                p(certificate));
        assertTrue(certificateTwice.err().startsWith("ctphi: the input '" + certificate + "' is the input '"
                + certificateAsProperty + "', given before\n"), certificateTwice.err());
    }

    /**
     * Two different model files with equal content are two inputs: the command goes on to its
     * availability step, for {@code .tg} and for {@code .ctm} files.
     */
    @Test
    void differentModelFilesWithEqualContentAreTwoInputs() throws IOException {
        Path first = Files.writeString(dir.resolve("a.tg"), "#states 1\n");
        Path second = Files.writeString(dir.resolve("b.tg"), "#states 1\n");
        Path copy = Files.writeString(dir.resolve("copy.ctm"), Files.readString(model));
        before = snapshot();
        expect(ExitCode.TOOL_ERROR, "check", p(first), p(second), p(property), "--output", p(existingOutput));
        expect(ExitCode.TOOL_ERROR, "check", p(model), p(copy), p(property), "--output", p(existingOutput));
    }

    /**
     * The repeated certificate is found through chains of links, for directories and for missing
     * files written two ways, and the message names its first occurrence.
     */
    @Test
    void certificateRepeatsAreFoundInEveryForm() throws IOException {
        Path other = Files.writeString(dir.resolve("other.ctc"), "another certificate\n");
        Path first = Files.createSymbolicLink(dir.resolve("first.ctc"), certificate);
        Path second = Files.createSymbolicLink(dir.resolve("second.ctc"), first);
        Path folder = Files.createDirectory(dir.resolve("folder.ctc"));
        Path folderLink = Files.createSymbolicLink(dir.resolve("folder-link.ctc"), folder);
        before = snapshot();
        Map<List<Path>, List<Path>> cases = new LinkedHashMap<>();
        cases.put(List.of(certificate, other, second), List.of(second, certificate));
        cases.put(List.of(other, certificate, other), List.of(other, other));
        cases.put(List.of(folder, folderLink), List.of(folderLink, folder));
        cases.put(List.of(dir.resolve("gone.ctc"), dir.resolve("x").resolve("..").resolve("gone.ctc")),
                List.of(dir.resolve("x").resolve("..").resolve("gone.ctc"), dir.resolve("gone.ctc")));
        for (Map.Entry<List<Path>, List<Path>> entry : cases.entrySet()) {
            List<String> args = new ArrayList<>(List.of("replay", p(model), p(property)));
            entry.getKey().forEach(path -> args.add(p(path)));
            Outcome outcome = expect(ExitCode.USAGE_ERROR, args.toArray(String[]::new));
            assertTrue(outcome.err().startsWith("ctphi: the input '" + entry.getValue().get(0)
                    + "' is the input '" + entry.getValue().get(1) + "', given before\n"), outcome.err());
        }
    }

    /**
     * A certificate under a directory that may not be searched cannot be inspected: given twice,
     * also written two ways, it is a usage error by its normalised path, also beside a spelling
     * through a missing directory, which can be inspected; it is no other file.
     */
    @Test
    void uninspectableCertificateGivenTwiceIsAUsageError() throws IOException {
        Path locked = Files.createDirectory(dir.resolve("locked"));
        Path hidden = Files.writeString(locked.resolve("c.ctc"), "certificate\n");
        Path respelled = locked.resolve(".").resolve("c.ctc");
        Path viaMissing = dir.resolve("x").resolve("..").resolve("locked").resolve("c.ctc");
        before = snapshot();
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        Outcome twice;
        Outcome respelledTwice;
        Outcome distinct;
        Outcome inspectableFirst;
        Outcome inspectableLast;
        try {
            Assumptions.assumeFalse(Files.isReadable(hidden), "the file system lets this user search anyway");
            twice = run("replay", p(model), p(property), p(hidden), p(hidden));
            respelledTwice = run("replay", p(model), p(property), p(certificate), p(respelled), p(hidden));
            distinct = run("replay", p(model), p(property), p(hidden), p(certificate));
            inspectableFirst = run("replay", p(model), p(property), p(viaMissing), p(hidden));
            inspectableLast = run("replay", p(model), p(property), p(hidden), p(viaMissing));
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        assertEquals("ctphi: the input '" + hidden + "' is the input '" + hidden + "', given before\n",
                twice.err().lines().findFirst().orElseThrow() + "\n");
        assertEquals(ExitCode.USAGE_ERROR, twice.code());
        assertEquals(ExitCode.USAGE_ERROR, respelledTwice.code(), respelledTwice.err());
        assertTrue(respelledTwice.err().startsWith("ctphi: the input '" + hidden + "' is the input '"
                + respelled + "', given before\n"), respelledTwice.err());
        assertEquals(ExitCode.INPUT_REJECTED, distinct.code(), distinct.err());
        assertTrue(distinct.report().contains("diagnostic: error E-IO-READ \"" + hidden + "\""), distinct.report());
        assertEquals(ExitCode.USAGE_ERROR, inspectableFirst.code(), inspectableFirst.err());
        assertEquals(ExitCode.USAGE_ERROR, inspectableLast.code(), inspectableLast.err());
        assertEquals(before.keySet(), snapshot().keySet());
    }

    /**
     * Thousands of certificates are compared in time linear in their number: each is inspected
     * once and looked up by its canonical form and file key, so the check takes well under the
     * bound, which a comparison of every pair would exceed many times over.
     */
    @Test
    void manyCertificatesAreComparedQuickly() throws IOException {
        Path many = Files.createDirectory(dir.resolve("many"));
        List<Path> certificates = new ArrayList<>();
        for (int i = 0; i < 5_000; i++) {
            certificates.add(Files.writeString(many.resolve(i + ".ctc"), "certificate " + i + "\n"));
        }
        List<Path> inputs = new ArrayList<>(List.of(model, property));
        inputs.addAll(certificates);
        long start = System.nanoTime();
        assertEquals(Optional.empty(), StartValidation.validate(inputs, null, null));
        Path link = Files.createLink(many.resolve("link.ctc"), certificates.get(17));
        certificates.add(link);
        inputs.add(link);
        Optional<StartValidation.Refusal> refusal = StartValidation.validate(inputs, null, null);
        long seconds = (System.nanoTime() - start) / 1_000_000_000L;
        assertEquals("the input '" + link + "' is the input '" + certificates.get(17) + "', given before",
                refusal.orElseThrow().message());
        assertTrue(seconds < 60, "two checks of 5,000 certificates took " + seconds + " s");
    }

    @Test
    void composeOutputEqualToAnInputIsAUsageError() throws IOException {
        Path other = Files.writeString(dir.resolve("n.ctm"), "network N { }\n");
        Path hardLink = Files.createLink(dir.resolve("hard.ctm"), model);
        Path symbolicLink = Files.createSymbolicLink(dir.resolve("sym.ctm"), other);
        before = snapshot();
        expect(ExitCode.USAGE_ERROR, "compose", p(model), p(other), "--model", "N", "--output", p(other));
        expect(ExitCode.USAGE_ERROR, "compose", p(model), p(other), "--model", "N", "--output", p(hardLink));
        expect(ExitCode.USAGE_ERROR, "compose", p(model), p(other), "--model", "N", "--output", p(symbolicLink));
    }

    @Test
    void evidenceHoldingOrBeingAnInputIsAUsageError() throws IOException {
        Path evidence = Files.createDirectory(dir.resolve("ev"));
        Path inside = Files.writeString(evidence.resolve("q.ctp"), "check c : sd(a,b,0,1);\n");
        Path linkToInput = Files.createSymbolicLink(dir.resolve("ev-link"), model);
        before = snapshot();
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(inside), "--evidence", p(evidence));
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--evidence", p(model));
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--evidence", p(linkToInput));
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--evidence", p(evidence));
    }

    @Test
    void evidenceThatIsARegularFileIsAUsageError() throws IOException {
        Path file = Files.writeString(dir.resolve("ev.txt"), "not a directory\n");
        before = snapshot();
        Outcome outcome = expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--evidence", p(file));
        assertTrue(outcome.err().contains("is not a directory"), outcome.err());
    }

    @Test
    void outputInsideTheEvidenceDirectoryIsAUsageError() throws IOException {
        Path absent = dir.resolve("absent");
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--output", p(absent.resolve("r.json")),
                "--evidence", p(absent));
        Path empty = Files.createDirectory(dir.resolve("empty"));
        before = snapshot();
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--output", p(empty.resolve("r.json")),
                "--evidence", p(empty));
        assertFalse(Files.exists(absent));
    }

    @Test
    void outputThatIsNeitherFileNorDirectoryIsAUsageError() throws IOException {
        Path fifo = dir.resolve("fifo");
        Process mkfifo = new ProcessBuilder("mkfifo", fifo.toString()).start();
        try {
            assertEquals(0, mkfifo.waitFor());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
        before = snapshot();
        Outcome outcome = expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--output", p(fifo));
        assertTrue(outcome.err().contains("is not a regular file"), outcome.err());
    }

    /**
     * An input under a directory that may not be searched cannot be inspected; the start compares
     * it by its path only and goes on to the command's availability, so the run is refused as not
     * implemented, not as an I/O error at the start.
     */
    @Test
    void uninspectableInputIsNoFailureAtTheStart() throws IOException {
        Path locked = Files.createDirectory(dir.resolve("locked"));
        Path hidden = Files.writeString(locked.resolve("h.ctm"), "dtg H { }\n");
        before = snapshot();
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        Outcome outcome;
        try {
            Assumptions.assumeFalse(Files.isReadable(hidden), "the file system lets this user search anyway");
            outcome = run("check", p(hidden), p(property), "--output", p(dir.resolve("r.json")), "--evidence",
                    p(dir.resolve("evidence")));
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        assertEquals(ExitCode.TOOL_ERROR, outcome.code(), outcome.err());
        assertEquals("ctphi: the command 'check' is not implemented in this build\n", outcome.err());
        assertEquals(before.keySet(), snapshot().keySet());
    }

    /** An output path that cannot be inspected is an I/O error at the start: exit 6, nothing changes. */
    @Test
    void uninspectableOutputIsAFailureAtTheStart() throws IOException {
        Path locked = Files.createDirectory(dir.resolve("locked"));
        before = snapshot();
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        Outcome outcome;
        try {
            Assumptions.assumeFalse(Files.isExecutable(locked), "the file system lets this user search anyway");
            outcome = run("check", p(model), p(property), "--output", p(locked.resolve("r.json")));
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        assertEquals(ExitCode.TOOL_ERROR, outcome.code(), outcome.err());
        assertTrue(outcome.err().startsWith("ctphi: I/O error: cannot inspect the output paths of the run: "),
                outcome.err());
        assertEquals(before.keySet(), snapshot().keySet());
    }

    /**
     * An output inside the evidence directory is refused also when one of the two is reached
     * through a symbolic link to the other's directory: the paths are compared as real paths.
     */
    @Test
    void outputInsideALinkedEvidenceDirectoryIsAUsageError() throws IOException {
        Path evidence = Files.createDirectory(dir.resolve("evidence"));
        Path link = Files.createSymbolicLink(dir.resolve("evidence-link"), evidence);
        before = snapshot();
        Outcome outcome = expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--output",
                p(link.resolve("r.json")), "--evidence", p(evidence));
        assertTrue(outcome.err().contains("lies inside the --evidence directory"), outcome.err());
        expect(ExitCode.USAGE_ERROR, "check", p(model), p(property), "--output", p(evidence.resolve("r.json")),
                "--evidence", p(link));
    }

    /** An output path through a loop of symbolic links cannot be inspected: exit 6, nothing changes. */
    @Test
    void outputThroughALinkLoopIsAFailureAtTheStart() throws IOException {
        Path loop = Files.createSymbolicLink(dir.resolve("loop"), dir.resolve("loop"));
        before = snapshot();
        Outcome outcome = expect(ExitCode.TOOL_ERROR, "check", p(model), p(property), "--output",
                p(loop.resolve("r.json")));
        assertTrue(outcome.err().startsWith("ctphi: I/O error: cannot inspect the output paths of the run: "),
                outcome.err());
    }

    /**
     * An input whose name is too long for the file system cannot be inspected; it is compared by
     * its path only, and the run goes on to the command's availability instead of failing at the
     * start.
     */
    @Test
    void inputWithANameTooLongIsNoFailureAtTheStart() throws IOException {
        Path tooLong = dir.resolve("z".repeat(300) + ".ctp");
        Outcome outcome = expect(ExitCode.TOOL_ERROR, "check", p(model), p(tooLong), "--output",
                p(dir.resolve("r.json")));
        assertEquals("ctphi: the command 'check' is not implemented in this build\n", outcome.err());
    }

    /** Every regular file below the temporary directory with its bytes, and every directory. */
    private Map<Path, byte[]> snapshot() throws IOException {
        Map<Path, byte[]> files = new LinkedHashMap<>();
        List<Path> paths = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted().forEach(paths::add);
        }
        for (Path path : paths) {
            files.put(path, Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    ? Files.readAllBytes(path) : new byte[0]);
        }
        return files;
    }
}
