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

import io.github.joulook.ctphi.cli.internal.report.Args;
import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.cli.internal.report.Report;
import io.github.joulook.ctphi.cli.internal.report.ReportFormat;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;

/**
 * What a report command produces and where it goes.
 *
 * @param kind the kind of report
 * @param format the report format
 * @param inputs every input file, in command-line order, without digests
 * @param output the report file, or {@code null} for standard output
 * @param evidence the evidence directory, or {@code null} when none is given
 * @param toolVersion the version of ctphi
 * @param standardOutput the raw standard output stream, which reports its errors
 * @param standardError the stream for messages; its errors are ignored
 * @param control the run's flags and budget
 * @param files the file operations by which the report file is published
 */
public record OutputSpec(Report.Kind kind, ReportFormat format, List<InputFile> inputs, Path output, Path evidence,
        String toolVersion, OutputStream standardOutput, PrintStream standardError, RunControl control,
        FileOps files) {

    /**
     * Checks the components and copies the list.
     *
     * @param kind the kind of report
     * @param format the report format
     * @param inputs every input file, in command-line order, without digests
     * @param output the report file, or {@code null} for standard output
     * @param evidence the evidence directory, or {@code null} when none is given
     * @param toolVersion the version of ctphi
     * @param standardOutput the raw standard output stream, which reports its errors
     * @param standardError the stream for messages; its errors are ignored
     * @param control the run's flags and budget
     * @param files the file operations by which the report file is published
     * @throws NullPointerException if a component other than {@code output} and {@code evidence}
     *     is null, or {@code inputs} holds a null element
     * @throws IllegalArgumentException if an input has a digest
     */
    public OutputSpec {
        Args.nonNull(kind, "kind");
        Args.nonNull(format, "format");
        inputs = Args.copy(inputs, "inputs");
        Args.nonNull(toolVersion, "toolVersion");
        Args.nonNull(standardOutput, "standardOutput");
        Args.nonNull(standardError, "standardError");
        Args.nonNull(control, "control");
        Args.nonNull(files, "files");
        for (InputFile input : inputs) {
            if (input.sha256() != null) {
                throw new IllegalArgumentException("an input's digest is known only once the run has read it");
            }
        }
    }
}
