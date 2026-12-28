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
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;

/**
 * What a run of {@code compose} reads and writes.
 *
 * @param inputs the model files, at least one, all of one kind, in command-line order, without digests
 * @param model the name of the network to compose, or null if none is given; not used for component files
 * @param modelName the name of the graph to write, or null for that of the network. Component files form a network of
 *     this name, or {@value ReadStep#NETWORK_NAME} if it is null
 * @param warningsAsErrors whether a warning rejects the inputs
 * @param output the model file to write
 * @param standardError the stream for messages; its errors are ignored
 * @param control the run's flags and budget
 * @param files the file operations by which the model file is published
 */
public record ComposeSpec(List<InputFile> inputs, String model, String modelName, boolean warningsAsErrors,
        Path output, PrintStream standardError, RunControl control, FileOps files) {

    /**
     * Checks the components and copies the list.
     *
     * @param inputs the model files
     * @param model the name of the network to compose, or null
     * @param modelName the name of the graph to write, or null
     * @param warningsAsErrors whether a warning rejects the inputs
     * @param output the model file to write
     * @param standardError the stream for messages
     * @param control the run's flags and budget
     * @param files the file operations by which the model file is published
     * @throws NullPointerException if a component other than {@code model} and {@code modelName} is null, or
     *     {@code inputs} holds a null element
     * @throws IllegalArgumentException if there is no input
     */
    public ComposeSpec {
        inputs = Args.copy(inputs, "inputs");
        Args.nonNull(output, "output");
        Args.nonNull(standardError, "standardError");
        Args.nonNull(control, "control");
        Args.nonNull(files, "files");
        if (inputs.isEmpty()) {
            throw new IllegalArgumentException("no model file");
        }
    }
}
