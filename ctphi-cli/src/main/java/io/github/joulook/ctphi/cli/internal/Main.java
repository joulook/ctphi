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

import io.github.joulook.ctphi.cli.api.ExitCode;
import java.io.PrintStream;
import java.util.List;

/**
 * The process entry point of the {@code ctphi} command. It is the only place in ctphi that exits
 * the JVM.
 */
public final class Main {

    /**
     * The exit status of an internal error, equal to {@link ExitCode#TOOL_ERROR}. It is a constant
     * of this class so that an internal error can be reported even when other classes of ctphi
     * cannot be loaded.
     */
    static final int INTERNAL_ERROR_STATUS = 6;

    private Main() {
    }

    /**
     * Runs ctphi on the given arguments and exits the JVM with the resulting exit status.
     *
     * @param args the command-line arguments
     * @see #run(String[], PrintStream, PrintStream)
     */
    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    /**
     * Runs ctphi on the given arguments and returns its exit status, without exiting the JVM.
     *
     * <p>Anything thrown while the command runs, including an {@link Error} such as
     * {@link OutOfMemoryError} or {@link NoClassDefFoundError}, is reported as an internal error:
     * one line on {@code err}, no stack trace, and the status {@link #INTERNAL_ERROR_STATUS}. The
     * protected region starts with the first action of this method; nothing is created or linked
     * before it.
     *
     * @param args the command-line arguments
     * @param out the standard output stream
     * @param err the standard error stream
     * @return the exit status of the run, one of the codes of {@link ExitCode}
     */
    static int run(String[] args, PrintStream out, PrintStream err) {
        try {
            return Cli.run(List.of(args), out, err).code();
        } catch (Throwable failure) {
            reportInternalError(failure, err);
            return INTERNAL_ERROR_STATUS;
        }
    }

    /**
     * Prints the one-line internal-error message for {@code failure}, ignoring any failure to do so.
     * The line is built with a {@link StringBuilder} rather than string concatenation, which would
     * need a call site to be linked, so that it can still be printed when little memory is left.
     */
    private static void reportInternalError(Throwable failure, PrintStream err) {
        try {
            StringBuilder line = new StringBuilder("ctphi: internal error: ").append(failure.getClass().getName());
            String message = failure.getMessage();
            if (message != null) {
                try {
                    String quoted = Diagnostics.quote(message);
                    line.append(": ").append(quoted);
                } catch (Throwable unprintable) {
                    // Keep the class name alone if the message cannot be made printable.
                }
            }
            line.append('\n');
            err.print(line.toString());
            err.flush();
        } catch (Throwable ignored) {
            // The exit status already reports the failure; nothing more can be done.
        }
    }
}
