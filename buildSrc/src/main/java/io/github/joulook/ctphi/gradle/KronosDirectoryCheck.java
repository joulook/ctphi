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

package io.github.joulook.ctphi.gradle;

import java.io.File;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.TaskAction;

/**
 * Checks the directory of Kronos models given with {@code -Pctphi.kronosDir} before the Kronos
 * tests run: without a value it explains how to run them, and an empty value or a path that is not
 * a directory fails the build.
 */
public abstract class KronosDirectoryCheck extends DefaultTask {

    /** Creates the task. */
    public KronosDirectoryCheck() {
    }

    /**
     * Returns the directory as given, relative to {@link #getBaseDirectory()} unless absolute.
     *
     * @return the directory, if given
     */
    @Input
    @Optional
    public abstract Property<String> getDirectory();

    /**
     * Returns the directory against which a relative directory is resolved.
     *
     * @return the base directory
     */
    @Internal
    public abstract DirectoryProperty getBaseDirectory();

    /** Checks the directory, or reports that the Kronos tests are skipped. */
    @TaskAction
    public void check() {
        if (!getDirectory().isPresent()) {
            getLogger().lifecycle("kronosTest skipped: no model directory given. "
                    + "Pass -Pctphi.kronosDir=<directory of Kronos models> to run it.");
            return;
        }
        String value = getDirectory().get();
        if (value.trim().isEmpty()) {
            throw new GradleException("kronosTest: -Pctphi.kronosDir is empty; give a directory of Kronos models.");
        }
        File directory = getBaseDirectory().get().getAsFile().toPath().resolve(value).toFile();
        if (!directory.isDirectory()) {
            throw new GradleException("kronosTest: '" + value + "' is not a directory.");
        }
    }
}
