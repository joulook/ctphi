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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.TaskAction;

/**
 * Runs the Python tests of a directory with {@code unittest}, after checking that the interpreter
 * exists, runs Python code and is Python 3.13 or later. The task fails if the tests fail, if no
 * test actually ran (none found, or all skipped), or if the probe or the test run exceeds the time
 * limit, which applies to each of them separately. The output of the test run is kept in the
 * task's temporary directory; only its end is read and shown. The task has no outputs, so it
 * always runs.
 *
 * <p>The tests may run a Java program from {@link #getAdapterClasspath()}: the task passes the
 * {@code java} command and that class path in the environment variables
 * {@code CTPHI_TESTKIT_JAVA} and {@code CTPHI_TESTKIT_CLASSPATH}.
 */
public abstract class PythonTestTask extends DefaultTask {

    private static final String HINT =
            "Install Python 3.13 or pass -Pctphi.python=<path to a Python 3.13 interpreter>.";
    private static final String NEEDS = "diffTest needs Python 3.13 or later, but ";
    private static final Pattern VERSION = Pattern.compile("python-version (\\d+)\\.(\\d+)");
    private static final Pattern RAN = Pattern.compile("(?m)^Ran (\\d+) tests? in ");
    private static final int MAX_TIMEOUT_SECONDS = 86_400;
    private static final Pattern SUMMARY = Pattern.compile("(?m)^(?:OK|FAILED)(?: \\((.*)\\))?[ \\t\\r]*$");
    private static final Pattern SKIPPED = Pattern.compile("\\bskipped=(\\d+)");

    /** Creates the task. */
    public PythonTestTask() {
    }

    /**
     * Returns the interpreter as given: a value with a path separator is a path, resolved against
     * {@link #getBaseDirectory()}; any other value is a command looked up in {@link #getSearchPath()}.
     *
     * @return the interpreter
     */
    @Input
    public abstract Property<String> getInterpreter();

    /**
     * Returns the directory against which a relative interpreter path is resolved.
     *
     * @return the base directory
     */
    @Internal
    public abstract DirectoryProperty getBaseDirectory();

    /**
     * Returns the value of the {@code PATH} variable used to look up an interpreter command.
     *
     * @return the search path, if set
     */
    @Input
    @Optional
    public abstract Property<String> getSearchPath();

    /**
     * Returns the directory that holds the {@code tests} package; the tests run in it.
     *
     * @return the test directory
     */
    @Internal
    public abstract DirectoryProperty getTestDirectory();

    /**
     * Returns the class path of the Java programs that the tests may run.
     *
     * @return the class path; may be empty
     */
    @Classpath
    public abstract ConfigurableFileCollection getAdapterClasspath();

    /**
     * Returns the {@code java} command that runs the programs on {@link #getAdapterClasspath()}.
     *
     * @return the path of the {@code java} command, if set
     */
    @Input
    @Optional
    public abstract Property<String> getJavaExecutable();

    /**
     * Returns the time limit in seconds, as given, for the probe and for the test run, each. It
     * must be a whole number from 1 to 86400.
     *
     * @return the time limit
     */
    @Input
    public abstract Property<String> getTimeoutSeconds();

    /** Checks the interpreter and runs the tests. */
    @TaskAction
    public void runTests() {
        File python = resolveInterpreter();
        int timeout = timeoutSeconds();
        File temporary = getTemporaryDir();

        BoundedProcess.Result probe = BoundedProcess.run(
                List.of(python.getPath(), "-I", "-c",
                        "import sys; print('python-version %d.%d' % sys.version_info[:2])"),
                temporary, Map.of(), Set.of(), BoundedProcess.freshFile(temporary.toPath().resolve("probe.txt")),
                null, timeout, "The Python interpreter '" + python + "'");
        Matcher version = VERSION.matcher(probe.output());
        if (probe.exitStatus() != 0 || !version.find()) {
            throw new GradleException(NEEDS + "'" + python + "' did not run as a Python interpreter.");
        }
        int major = Integer.parseInt(version.group(1));
        int minor = Integer.parseInt(version.group(2));
        if (major < 3 || (major == 3 && minor < 13)) {
            throw new GradleException(NEEDS + "'" + python + "' is Python " + major + "." + minor + ".");
        }

        Map<String, String> environment = new HashMap<>();
        if (getJavaExecutable().isPresent()) {
            environment.put("CTPHI_TESTKIT_JAVA", getJavaExecutable().get());
            environment.put("CTPHI_TESTKIT_CLASSPATH", getAdapterClasspath().getAsPath());
        }
        BoundedProcess.Result result = BoundedProcess.run(
                List.of(python.getPath(), "-I", "-B", "-m", "unittest", "discover",
                        "--start-directory", "tests", "--top-level-directory", ".", "--verbose"),
                getTestDirectory().get().getAsFile(), environment,
                Set.of("CTPHI_TESTKIT_JAVA", "CTPHI_TESTKIT_CLASSPATH"),
                BoundedProcess.freshFile(temporary.toPath().resolve("tests.txt")), null,
                timeout, "The Python tests");
        getLogger().lifecycle(result.output());
        // unittest ends its output with these lines, so the last of each is the summary.
        Matcher ran = RAN.matcher(result.output());
        int run = 0;
        while (ran.find()) {
            run = Integer.parseInt(ran.group(1));
        }
        Matcher summary = SUMMARY.matcher(result.output());
        String counts = "";
        while (summary.find()) {
            counts = summary.group(1) == null ? "" : summary.group(1);
        }
        Matcher skipped = SKIPPED.matcher(counts);
        int skips = skipped.find() ? Integer.parseInt(skipped.group(1)) : 0;
        if (run - skips <= 0) {
            throw new GradleException("diffTest: no Python test was run (" + run + " found, " + skips
                    + " skipped, exit status " + result.exitStatus() + ").");
        }
        if (result.exitStatus() != 0) {
            throw new GradleException("diffTest: the Python tests failed (exit status " + result.exitStatus() + ").");
        }
    }

    /** Returns the time limit, or fails with a clear message if it is not a valid number of seconds. */
    private int timeoutSeconds() {
        String value = getTimeoutSeconds().get();
        if (value.matches("[0-9]{1,5}")) {
            int seconds = Integer.parseInt(value);
            if (seconds >= 1 && seconds <= MAX_TIMEOUT_SECONDS) {
                return seconds;
            }
        }
        throw new GradleException("-Pctphi.pythonTimeout must be a whole number of seconds from 1 to "
                + MAX_TIMEOUT_SECONDS + ", but is '" + value + "'.");
    }

    /** Resolves the interpreter to an executable regular file, or fails with a clear message. */
    private File resolveInterpreter() {
        String value = getInterpreter().get();
        if (value.trim().isEmpty()) {
            throw new GradleException(NEEDS + "-Pctphi.python is empty. " + HINT);
        }
        if (value.contains("/") || value.contains(File.separator)) {
            File file = getBaseDirectory().get().getAsFile().toPath().resolve(value).normalize().toFile();
            if (!file.exists()) {
                throw new GradleException(NEEDS + "'" + file + "' does not exist. " + HINT);
            }
            if (!file.isFile()) {
                throw new GradleException(NEEDS + "'" + file + "' is not a file. " + HINT);
            }
            if (!file.canExecute()) {
                throw new GradleException(NEEDS + "'" + file + "' is not executable. " + HINT);
            }
            return file;
        }
        for (String directory : getSearchPath().getOrElse("").split(File.pathSeparator)) {
            if (directory.isEmpty()) {
                continue;
            }
            for (String name : List.of(value, value + ".exe")) {
                File candidate = new File(directory, name);
                if (candidate.isFile() && candidate.canExecute()) {
                    return candidate.getAbsoluteFile();
                }
            }
        }
        throw new GradleException(NEEDS + "'" + value + "' was not found on PATH. " + HINT);
    }
}
