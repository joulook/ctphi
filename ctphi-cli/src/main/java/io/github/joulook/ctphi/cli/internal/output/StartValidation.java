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

import io.github.joulook.ctphi.cli.api.ExitCode;
import io.github.joulook.ctphi.cli.internal.Diagnostics;
import io.github.joulook.ctphi.cli.internal.report.Args;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The first step of a run's start: checks the output paths against each other and against every
 * input, and the certificate arguments against each other, from paths and file metadata only. It
 * creates, removes and reads nothing.
 *
 * <p>Paths are compared in a canonical form: the real path of the longest existing ancestor,
 * followed by the remaining names, normalised. Two existing files are also compared with
 * {@link Files#isSameFile}, which detects hard links. A path that does not exist is never the same
 * file as another path, except by its canonical form. On a file system that ignores the case of
 * names, two spellings of one existing file are found to be the same by {@link Files#isSameFile},
 * the file system's own identity check; two spellings of a path that does not exist yet are compared
 * as they are written.
 */
public final class StartValidation {

    /**
     * Why a run is refused at its start.
     *
     * @param code {@link ExitCode#USAGE_ERROR} for a usage error, {@link ExitCode#TOOL_ERROR} when an
     *     output path or the evidence directory could not be inspected
     * @param message the message for standard error, one line without the program name
     */
    public record Refusal(ExitCode code, String message) {

        /**
         * Checks the components.
         *
         * @param code {@link ExitCode#USAGE_ERROR} for a usage error, {@link ExitCode#TOOL_ERROR}
         *     when an output path or the evidence directory could not be inspected
         * @param message the message for standard error, one line without the program name
         * @throws NullPointerException if {@code code} or {@code message} is null
         */
        public Refusal {
            if (code == null) {
                throw new NullPointerException("code");
            }
            if (message == null) {
                throw new NullPointerException("message");
            }
        }
    }

    private StartValidation() {
    }

    /**
     * Validates the output paths of a run.
     *
     * <p>Each of these is a usage error: an {@code output} that exists and is a directory, or
     * exists and is not a regular file; an {@code output} or {@code evidence} that is an input, by
     * canonical path or as the same file through a link; an {@code evidence} that exists and is not
     * a directory, or is a directory that is not empty; and an {@code output} inside
     * {@code evidence}; and, for {@code replay}, two certificate arguments that are the same file,
     * although two different files with equal content are two inputs. Whether two certificates are
     * the same file is decided by the canonical form; then by equal file keys within one file
     * system, which decide even where a comparison of the two would fail; then, where at least one
     * of two existing certificates has no key, by the file system's comparison among existing
     * certificates of equal size and modification time, a comparison that fails counting as
     * different files unless the normalised absolute paths are equal. An output path or the
     * evidence directory that cannot be inspected is an output failure: no alias can then be ruled
     * out. An input that cannot be inspected, for example because a directory on its path may not
     * be searched, is compared by its normalised absolute path only, and an input that does not
     * exist is no refusal either: reading such an input fails later, as a rejected input.
     *
     * @param inputs the input paths, in command-line order
     * @param certificates the paths of the certificate arguments among {@code inputs}, in
     *     command-line order; empty for a command other than {@code replay}
     * @param output the output file, or {@code null} for standard output
     * @param evidence the evidence directory, or {@code null} when none is given
     * @return the refusal, or empty if the paths are valid
     * @throws NullPointerException if {@code inputs} or {@code certificates} is null, or holds a
     *     null path
     */
    public static Optional<Refusal> validate(List<Path> inputs, List<Path> certificates, Path output,
            Path evidence) {
        Args.copy(inputs, "inputs");
        Optional<Refusal> repeated = repeatedCertificate(Args.copy(certificates, "certificates"));
        if (repeated.isPresent()) {
            return repeated;
        }
        try {
            if (output != null) {
                BasicFileAttributes attributes = attributes(output);
                if (attributes != null && attributes.isDirectory()) {
                    return usage("--output " + quote(output) + " is a directory");
                }
                if (attributes != null && !attributes.isRegularFile()) {
                    return usage("--output " + quote(output) + " exists and is not a regular file");
                }
                Optional<Refusal> alias = aliasOfInput("--output", output, inputs);
                if (alias.isPresent()) {
                    return alias;
                }
            }
            if (evidence != null) {
                BasicFileAttributes attributes = attributes(evidence);
                if (attributes != null && !attributes.isDirectory()) {
                    return usage("--evidence " + quote(evidence) + " exists and is not a directory");
                }
                Optional<Refusal> alias = aliasOfInput("--evidence", evidence, inputs);
                if (alias.isPresent()) {
                    return alias;
                }
                if (attributes != null && !isEmptyDirectory(evidence)) {
                    return usage("--evidence " + quote(evidence) + " is a directory that is not empty");
                }
                if (output != null && canonical(output).startsWith(canonical(evidence))) {
                    return usage("--output " + quote(output) + " lies inside the --evidence directory "
                            + quote(evidence));
                }
            }
            return Optional.empty();
        } catch (IOException e) {
            return Optional.of(new Refusal(ExitCode.TOOL_ERROR,
                    "I/O error: cannot inspect the output paths of the run: "
                    + Diagnostics.describe(e)
                    + "; nothing was created or removed"));
        }
    }

    private static Optional<Refusal> aliasOfInput(String option, Path path, List<Path> inputs) throws IOException {
        Path canonical = canonical(path);
        boolean exists = attributes(path) != null;
        for (Path input : inputs) {
            if (sameInput(canonical, exists, path, input)) {
                return usage(option + " " + quote(path) + " is the input " + quote(input));
            }
        }
        return Optional.empty();
    }

    /**
     * Whether the output path {@code path}, with its canonical form and existence, is
     * {@code input}. An input that cannot be inspected is compared by its normalised absolute path.
     */
    private static boolean sameInput(Path canonical, boolean exists, Path path, Path input) {
        try {
            return canonical.equals(canonical(input))
                    || exists && attributes(input) != null && Files.isSameFile(path, input);
        } catch (IOException e) {
            return canonical.equals(input.toAbsolutePath().normalize());
        }
    }

    /**
     * How an existing certificate is identified beyond its canonical form. {@link #SYSTEM} asks the
     * file system; a test may give file systems without file keys, or with equal keys in two file
     * systems, which the platform of the test does not have.
     */
    interface Identification {

        /** Identifies files by their file system's own attributes and {@link Files#isSameFile}. */
        Identification SYSTEM = new SystemIdentification();

        /**
         * Returns the identity of the existing file at {@code path}.
         *
         * @param path the path, as given
         * @param attributes its attributes, read through links
         * @return the identity
         */
        Identity identity(Path path, BasicFileAttributes attributes);

        /**
         * Tells whether two existing paths name the same file.
         *
         * @param first a path
         * @param second another path
         * @return whether they are the same file
         * @throws IOException if that cannot be decided
         */
        boolean isSameFile(Path first, Path second) throws IOException;
    }

    /** Identifies files by their file system's own attributes and {@link Files#isSameFile}. */
    private static final class SystemIdentification implements Identification {

        /** Creates the identification. */
        SystemIdentification() {
        }

        @Override
        public Identity identity(Path path, BasicFileAttributes attributes) {
            return new Identity(path.getFileSystem(), attributes.fileKey(), attributes.size(),
                    attributes.lastModifiedTime());
        }

        @Override
        public boolean isSameFile(Path first, Path second) throws IOException {
            return Files.isSameFile(first, second);
        }
    }

    /**
     * The identity of an existing file.
     *
     * @param fileSystem the file system of its path, within which the key identifies the file
     * @param key the file key, or {@code null} when the file system gives none
     * @param size the size in bytes
     * @param modified the time of the last modification
     */
    record Identity(Object fileSystem, Object key, long size, FileTime modified) {
    }

    /** A file key within its file system. */
    private record ScopedKey(Object fileSystem, Object key) {
    }

    /** The size and modification time that every name of one file shares. */
    private record Alike(long size, FileTime modified) {
    }

    /** The earlier existing certificates of one size and modification time. */
    private static final class Candidates {
        private final List<Integer> all = new ArrayList<>();
        private final List<Integer> keyless = new ArrayList<>();
    }

    /**
     * Finds the first certificate that is an earlier one, and names both, with the file system's
     * own identification.
     */
    private static Optional<Refusal> repeatedCertificate(List<Path> certificates) {
        return repeatedCertificate(certificates, Identification.SYSTEM);
    }

    /**
     * Finds the first certificate that is the same file as an earlier one, and names both. The
     * evidence is taken in this order. A certificate that cannot be inspected is the same file as
     * another exactly when their normalised absolute paths are equal. Otherwise two certificates
     * are the same file when their canonical forms are equal. Two existing certificates with equal
     * file keys in one file system are the same file, whatever a comparison of the two would
     * return. Where at least one of two existing certificates has no file key, the file system's
     * comparison decides among certificates of equal size and modification time, and a comparison
     * that fails counts as different files unless the normalised absolute paths are equal.
     *
     * <p>Each certificate is inspected in one pass: its canonical form and, if it exists, its
     * identity. Hash maps keep the earliest certificate for each canonical form, each file key
     * within its file system and each normalised path, and the existing certificates by size and
     * modification time, which every name of one file shares. With file keys the work is
     * linear in the number of certificates; a certificate without a key is compared with every
     * earlier existing certificate of its size and modification time, and a certificate with a
     * key with every earlier one without a key, so only certificates without keys can make the
     * work grow faster than linearly. Per certificate, at most four map entries and two list
     * elements are kept, which hold its canonical form, its normalised path, its file key and its
     * size and modification time.
     *
     * @param certificates the certificate paths, in command-line order
     * @param identification how existing files are identified
     * @return the refusal, or empty if no certificate repeats
     */
    static Optional<Refusal> repeatedCertificate(List<Path> certificates, Identification identification) {
        Map<Path, Integer> byPath = new HashMap<>();
        Map<Path, Integer> uninspectableByPath = new HashMap<>();
        Map<Path, Integer> byCanonical = new HashMap<>();
        Map<ScopedKey, Integer> byKey = new HashMap<>();
        Map<Alike, Candidates> alike = new HashMap<>();
        for (int i = 0; i < certificates.size(); i++) {
            Path certificate = certificates.get(i);
            Path normalised = certificate.toAbsolutePath().normalize();
            int earlier = Integer.MAX_VALUE;
            Path canonical;
            BasicFileAttributes attributes;
            try {
                canonical = canonical(certificate);
                attributes = attributes(certificate);
            } catch (IOException e) {
                canonical = null;
                attributes = null;
            }
            if (canonical == null) {
                earlier = byPath.getOrDefault(normalised, earlier);
                uninspectableByPath.putIfAbsent(normalised, i);
            } else {
                earlier = Math.min(earlier, uninspectableByPath.getOrDefault(normalised, Integer.MAX_VALUE));
                earlier = Math.min(earlier, byCanonical.getOrDefault(canonical, Integer.MAX_VALUE));
                byCanonical.putIfAbsent(canonical, i);
                if (attributes != null) {
                    Identity identity = identification.identity(certificate, attributes);
                    Candidates candidates = alike.computeIfAbsent(new Alike(identity.size(), identity.modified()),
                            key -> new Candidates());
                    if (identity.key() != null) {
                        ScopedKey key = new ScopedKey(identity.fileSystem(), identity.key());
                        earlier = Math.min(earlier, byKey.getOrDefault(key, Integer.MAX_VALUE));
                        byKey.putIfAbsent(key, i);
                        earlier = Math.min(earlier, sameFileAmong(certificates, candidates.keyless, certificate,
                                normalised, identification));
                    } else {
                        earlier = Math.min(earlier, sameFileAmong(certificates, candidates.all, certificate,
                                normalised, identification));
                        candidates.keyless.add(i);
                    }
                    candidates.all.add(i);
                }
            }
            byPath.putIfAbsent(normalised, i);
            if (earlier != Integer.MAX_VALUE) {
                return usage("the certificate " + quote(certificate) + " is the certificate "
                        + quote(certificates.get(earlier)) + ", given before");
            }
        }
        return Optional.empty();
    }

    /**
     * Returns the earliest of {@code candidates} that is the same file as {@code certificate}, or
     * {@link Integer#MAX_VALUE} if there is none. A comparison that fails counts as the same file
     * only when the normalised absolute paths are equal.
     */
    private static int sameFileAmong(List<Path> certificates, List<Integer> candidates, Path certificate,
            Path normalised, Identification identification) {
        for (int candidate : candidates) {
            Path other = certificates.get(candidate);
            try {
                if (identification.isSameFile(other, certificate)) {
                    return candidate;
                }
            } catch (IOException e) {
                if (other.toAbsolutePath().normalize().equals(normalised)) {
                    return candidate;
                }
            }
        }
        return Integer.MAX_VALUE;
    }

    /**
     * Returns the attributes of {@code path}, following links, or {@code null} if nothing exists
     * there (including a link to nothing).
     */
    private static BasicFileAttributes attributes(Path path) throws IOException {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class);
        } catch (NoSuchFileException e) {
            return null;
        }
    }

    private static boolean isEmptyDirectory(Path directory) throws IOException {
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
            return !entries.iterator().hasNext();
        }
    }

    /**
     * Returns the canonical form of {@code path}: the real path of its longest existing ancestor,
     * followed by the remaining names, normalised.
     *
     * @param path a path
     * @return its canonical form
     * @throws IOException if an ancestor cannot be inspected
     */
    static Path canonical(Path path) throws IOException {
        Path absolute = path.toAbsolutePath();
        Path existing = absolute;
        while (existing != null && attributes(existing) == null) {
            existing = existing.getParent();
        }
        if (existing == null) {
            return absolute.normalize();
        }
        return existing.toRealPath().resolve(existing.relativize(absolute)).normalize();
    }

    private static Optional<Refusal> usage(String message) {
        return Optional.of(new Refusal(ExitCode.USAGE_ERROR, message));
    }

    private static String quote(Path path) {
        return Diagnostics.quotePath(path.toString());
    }
}
