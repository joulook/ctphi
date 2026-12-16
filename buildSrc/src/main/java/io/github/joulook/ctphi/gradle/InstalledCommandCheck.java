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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.SetProperty;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

/**
 * Checks the installed {@code ctphi} command. Its {@code lib} directory must hold exactly the jars
 * of the ctphi modules, and its start script, run with {@code --version} and thus on the module
 * path, must exit with 0 and print the expected version on standard output. This catches
 * module-layer problems, such as a package in two modules, that tests on the class path cannot see.
 *
 * <p>The command runs with the Java installation of the build and without the variables that
 * change how a JVM starts ({@code JAVA_TOOL_OPTIONS}, {@code _JAVA_OPTIONS}, {@code
 * JDK_JAVA_OPTIONS}, {@code JAVA_OPTS} and {@code CTPHI_OPTS}). The task has no outputs, so it
 * always runs.
 */
public abstract class InstalledCommandCheck extends DefaultTask {

    private static final int TIMEOUT_SECONDS = 120;
    private static final Set<String> LAUNCH_VARIABLES =
            Set.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "JAVA_OPTS", "CTPHI_OPTS");

    /** Creates the task. */
    public InstalledCommandCheck() {
    }

    /**
     * Returns the installation directory, which holds {@code bin} and {@code lib}.
     *
     * @return the installation directory
     */
    @InputDirectory
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract DirectoryProperty getInstallation();

    /**
     * Returns the home directory of the Java installation that runs the command.
     *
     * @return the Java home directory
     */
    @Input
    public abstract Property<String> getJavaHome();

    /**
     * Returns the names of the jars that {@code lib} must hold: those of the ctphi modules.
     *
     * @return the expected jar names
     */
    @Input
    public abstract SetProperty<String> getExpectedJars();

    /**
     * Returns the version that the command must print.
     *
     * @return the expected version
     */
    @Input
    public abstract Property<String> getExpectedVersion();

    /** Checks the installed jars, then runs the installed command and checks its output and status. */
    @TaskAction
    public void check() {
        File installation = getInstallation().get().getAsFile();
        Set<String> jars = new TreeSet<>();
        File[] files = new File(installation, "lib").listFiles();
        for (File file : files == null ? new File[0] : files) {
            jars.add(file.getName());
        }
        Set<String> expected = new TreeSet<>(getExpectedJars().get());
        if (!jars.equals(expected)) {
            Set<String> missing = new TreeSet<>(expected);
            missing.removeAll(jars);
            Set<String> unexpected = new TreeSet<>(jars);
            unexpected.removeAll(expected);
            throw new GradleException("The lib directory of the installed command must hold exactly the jars "
                    + "of the ctphi modules; missing: " + missing + ", unexpected: " + unexpected
                    + ". If the installation is stale, run ./gradlew clean installDist.");
        }

        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
        File script = new File(new File(installation, "bin"), windows ? "ctphi.bat" : "ctphi");
        File temporary = getTemporaryDir();
        BoundedProcess.Result result = BoundedProcess.run(List.of(script.getPath(), "--version"), temporary,
                Map.of("JAVA_HOME", getJavaHome().get()), LAUNCH_VARIABLES,
                BoundedProcess.freshFile(temporary.toPath().resolve("stdout.txt")),
                BoundedProcess.freshFile(temporary.toPath().resolve("stderr.txt")),
                TIMEOUT_SECONDS, "The installed command '" + script + "'");
        String expectedOutput = "ctphi " + getExpectedVersion().get();
        if (result.exitStatus() != 0 || !result.output().strip().equals(expectedOutput)) {
            throw new GradleException("The installed command '" + script + " --version' exited with "
                    + result.exitStatus() + " and printed '" + result.output().strip() + "' instead of '"
                    + expectedOutput + "'. Its standard error was:\n" + result.errors());
        }
    }
}
