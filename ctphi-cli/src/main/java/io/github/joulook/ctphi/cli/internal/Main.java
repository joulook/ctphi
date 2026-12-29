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
import io.github.joulook.ctphi.cli.internal.output.RunControl;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.util.List;

/**
 * The process entry point of the {@code ctphi} command. It is the only place in ctphi that exits
 * the JVM, and it does so only while no shutdown is in progress.
 *
 * <p>The arguments are parsed first; help, version and usage errors end the run there. A command
 * then runs inside a {@code try} block whose {@code finally} block marks the run's output as fixed,
 * so that a handler of an external interrupt can wait for it. After that block the JVM is exited
 * with the run's code, unless an interrupt was signalled to the run, in which case the JVM is
 * already shutting down and the method returns. This build installs no such handler yet.
 */
public final class Main {

    /**
     * The exit status of an internal error, equal to {@link ExitCode#TOOL_ERROR}. It is a constant
     * of this class so that an internal error can be reported even when other classes of ctphi
     * cannot be loaded.
     */
    static final int INTERNAL_ERROR_STATUS = 6;

    /** The flags of the running command, or null before a command starts. */
    private RunControl control;

    private Main() {
    }

    /**
     * Runs ctphi on the given arguments and exits the JVM with the resulting exit status, unless a
     * shutdown is in progress.
     *
     * <p>A report goes to the file descriptor of standard output itself, since {@link System#out} hides
     * failures to write. That stream is never closed.
     *
     * @param args the command-line arguments
     * @see #run(String[], PrintStream, OutputStream, PrintStream)
     */
    public static void main(String[] args) {
        Main main = new Main();
        int status = main.execute(args, System.out, new FileOutputStream(FileDescriptor.out), System.err);
        if (exitsTheJvm(main.control)) {
            System.exit(status);
        }
    }

    /**
     * Returns whether the entry point exits the JVM itself after a run: always, unless an interrupt
     * was signalled to the run, in which case the JVM is already shutting down.
     *
     * @param control the flags of the run, or null if no command started
     * @return whether to call {@link System#exit}
     */
    static boolean exitsTheJvm(RunControl control) {
        return control == null || !control.shutdownInProgress();
    }

    /**
     * Runs ctphi on the given arguments and returns its exit status, without exiting the JVM.
     *
     * <p>Anything thrown while the command runs, including an {@link Error} such as
     * {@link OutOfMemoryError} or {@link NoClassDefFoundError}, is reported as an internal error:
     * one line on {@code err}, no stack trace, and the status {@link #INTERNAL_ERROR_STATUS}. The
     * protected region covers the whole run; only the entry point's own small state object is
     * created before it.
     *
     * @param args the command-line arguments
     * @param out the standard output stream for help and version
     * @param reportOut the standard output stream for a report, which reports its errors by exceptions
     * @param err the standard error stream
     * @return the exit status of the run, one of the codes of {@link ExitCode}
     */
    static int run(String[] args, PrintStream out, OutputStream reportOut, PrintStream err) {
        return new Main().execute(args, out, reportOut, err);
    }

    private int execute(String[] args, PrintStream out, OutputStream reportOut, PrintStream err) {
        try {
            Cli.Invocation invocation = Cli.parse(List.of(args), out, err);
            CommandLine line = invocation.line();
            if (line == null) {
                return invocation.code().code();
            }
            control = Cli.control(line);
            try {
                return Cli.start(line, reportOut, err, control).code();
            } finally {
                control.complete();
            }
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
