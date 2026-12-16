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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

/**
 * Checks that every package of a module has a {@code package-info.java}. The packages are those
 * of the compiled classes, that is, what the compiler actually produced; each must have a
 * {@code package-info.java} in the matching directory of one of the source roots. Only the
 * existence of that file is checked: a missing or empty package description, or a package-info
 * that declares another package, is not detected.
 */
public abstract class PackageInfoCheck extends DefaultTask {

    /** Creates the task. */
    public PackageInfoCheck() {
    }

    /**
     * Returns the directory of the compiled main classes.
     *
     * @return the classes directory
     */
    @InputDirectory
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract DirectoryProperty getClassesDirectory();

    /**
     * Returns the source roots of the main code.
     *
     * @return the source roots
     */
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getSourceRoots();

    /**
     * Returns the name of the checked project, used in the failure message.
     *
     * @return the project name
     */
    @Input
    public abstract Property<String> getProjectName();

    /**
     * Returns the file written when the check passes, so that the task is up to date while its
     * inputs do not change.
     *
     * @return the marker file
     */
    @OutputFile
    public abstract RegularFileProperty getMarkerFile();

    /**
     * Checks the packages.
     *
     * @throws IOException if a directory cannot be read or the marker cannot be written
     */
    @TaskAction
    public void check() throws IOException {
        Path classes = getClassesDirectory().get().getAsFile().toPath();
        Set<Path> packages = new TreeSet<>();
        try (Stream<Path> files = Files.walk(classes)) {
            files.filter(file -> file.toString().endsWith(".class"))
                    .map(file -> classes.relativize(file).getParent())
                    .filter(pkg -> pkg != null)
                    .forEach(packages::add);
        }
        List<String> missing = new ArrayList<>();
        for (Path pkg : packages) {
            boolean documented = false;
            for (File root : getSourceRoots().getFiles()) {
                documented |= Files.isRegularFile(root.toPath().resolve(pkg).resolve("package-info.java"));
            }
            if (!documented) {
                missing.add(pkg.toString().replace(File.separatorChar, '.'));
            }
        }
        if (!missing.isEmpty()) {
            throw new GradleException("Packages of " + getProjectName().get()
                    + " without a package-info.java in their source directory: " + missing);
        }
        Path marker = getMarkerFile().get().getAsFile().toPath();
        Files.createDirectories(marker.getParent());
        Files.writeString(marker, "packages: " + packages.size() + "\n", StandardCharsets.UTF_8);
    }
}
