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
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.gradle.api.GradleException;

/**
 * Runs an external process with a time limit. Gradle's own process execution has no time limit
 * per process, so a hanging process would block the build.
 *
 * <p>The process writes its output to files, never to a pipe, so it cannot block on a full pipe,
 * and only the last {@value #TAIL_BYTES} bytes of each file are read back. When the time limit is
 * reached, the waiting thread is interrupted, or the JVM shuts down (for example when the build is
 * stopped), the process and the descendants it has at that moment are killed. This is best effort:
 * a descendant that has detached itself from the process (for example with {@code setsid}), or
 * that is still running after the process exits normally, is not followed.
 */
final class BoundedProcess {

    /** The number of bytes read back from the end of each output file. */
    static final int TAIL_BYTES = 64 * 1024;

    /**
     * The exit status of a finished process and the ends of its outputs.
     *
     * @param exitStatus the exit status
     * @param output the end of standard output, or of the merged output
     * @param errors the end of standard error, or the empty string if it was merged into the output
     */
    record Result(int exitStatus, String output, String errors) {
    }

    private BoundedProcess() {
    }

    /**
     * Runs {@code command} in {@code directory} with standard input closed, and waits for it.
     *
     * @param command the command and its arguments
     * @param directory the working directory
     * @param set variables to set in the inherited environment
     * @param removed variables to remove from the inherited environment
     * @param outputFile the file that receives standard output
     * @param errorFile the file that receives standard error, or {@code null} to merge standard
     *     error into {@code outputFile}
     * @param timeoutSeconds the time limit in seconds
     * @param what a description of the process for messages
     * @return the exit status and the ends of the outputs of the process
     * @throws GradleException if the process cannot start or does not finish in time
     */
    static Result run(List<String> command, File directory, Map<String, String> set, Set<String> removed,
            File outputFile, File errorFile, int timeoutSeconds, String what) {
        ProcessBuilder builder = new ProcessBuilder(command).directory(directory).redirectOutput(outputFile);
        if (errorFile == null) {
            builder.redirectErrorStream(true);
        } else {
            builder.redirectError(errorFile);
        }
        builder.environment().keySet().removeAll(removed);
        builder.environment().putAll(set);
        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            throw new GradleException(what + " could not be started: " + e.getMessage(), e);
        }
        Thread killer = new Thread(() -> kill(process, false));
        Runtime.getRuntime().addShutdownHook(killer);
        try {
            process.getOutputStream().close();
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                kill(process, true);
                throw new GradleException(what + " did not finish within " + timeoutSeconds
                        + " seconds; its output is in " + outputFile + ".");
            }
            return new Result(process.exitValue(), tail(outputFile), errorFile == null ? "" : tail(errorFile));
        } catch (InterruptedException e) {
            kill(process, true);
            Thread.currentThread().interrupt();
            throw new GradleException(what + " was interrupted.", e);
        } catch (IOException e) {
            kill(process, true);
            throw new GradleException(what + " failed: " + e.getMessage(), e);
        } finally {
            try {
                Runtime.getRuntime().removeShutdownHook(killer);
            } catch (IllegalStateException shuttingDown) {
                // The hook is running or has run; it kills the process.
            }
        }
    }

    /**
     * Kills {@code process} and the descendants it has now, and if {@code wait} is set, waits
     * briefly for the process to end.
     */
    private static void kill(Process process, boolean wait) {
        List<ProcessHandle> descendants = process.descendants().toList();
        process.destroyForcibly();
        descendants.forEach(ProcessHandle::destroyForcibly);
        if (wait) {
            try {
                process.waitFor(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Returns the last {@link #TAIL_BYTES} bytes of {@code file} as text, with bytes that are not
     * UTF-8 replaced. If bytes are left out and the tail starts in the middle of a line, that partial
     * line is dropped as well; a tail that starts at the beginning of a line keeps it. The text then
     * starts with a line that says how many bytes are left out and names the file.
     */
    private static String tail(File file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long length = in.length();
            if (length <= TAIL_BYTES) {
                byte[] bytes = new byte[(int) length];
                in.readFully(bytes);
                return new String(bytes, StandardCharsets.UTF_8);
            }
            // One byte more than the tail: the byte before the tail tells whether a line starts there.
            byte[] bytes = new byte[TAIL_BYTES + 1];
            in.seek(length - bytes.length);
            in.readFully(bytes);
            int start = 1;
            if (bytes[0] != '\n') {
                while (start < bytes.length && bytes[start] != '\n') {
                    start++;
                }
                start = Math.min(start + 1, bytes.length);
            }
            return "[" + (length - bytes.length + start) + " earlier bytes are left out; see " + file + "]\n"
                    + new String(bytes, start, bytes.length - start, StandardCharsets.UTF_8);
        }
    }

    /**
     * Returns {@code path} as a file in a fresh state: its parent exists and the file itself is
     * removed.
     *
     * @param path the file
     * @return the file
     * @throws GradleException if the file cannot be prepared
     */
    static File freshFile(Path path) {
        try {
            Files.createDirectories(path.getParent());
            Files.deleteIfExists(path);
        } catch (IOException e) {
            throw new GradleException("cannot prepare " + path + ": " + e.getMessage(), e);
        }
        return path.toFile();
    }
}
