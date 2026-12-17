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

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests how a repeated certificate is found on file systems that the test platform does not have:
 * without file keys, with keys for some names only, with equal keys in two file systems, and with
 * an identity check that fails. The paths are real files; only their identification is replaced.
 */
class RepeatedCertificateIdentityTest {

    @TempDir
    Path dir;

    private Path first;
    private Path hardLink;
    private Path twin;

    /** An identification that drops keys, replaces file systems or keys, and counts its comparisons. */
    private static final class Fake implements StartValidation.Identification {

        private final Predicate<Path> keyless;
        private final Function<Path, Object> fileSystem;
        private final Function<Path, Object> key;
        private final boolean failing;
        private int comparisons;

        Fake(Predicate<Path> keyless, Function<Path, Object> fileSystem, Function<Path, Object> key, boolean failing) {
            this.keyless = keyless;
            this.fileSystem = fileSystem;
            this.key = key;
            this.failing = failing;
        }

        /** Drops the keys of the paths {@code keyless} selects; everything else as the system does. */
        static Fake withoutKeysFor(Predicate<Path> keyless) {
            return new Fake(keyless, Path::getFileSystem, null, false);
        }

        @Override
        public StartValidation.Identity identity(Path path, BasicFileAttributes attributes) {
            Object fileKey = keyless.test(path) ? null : key == null ? attributes.fileKey() : key.apply(path);
            return new StartValidation.Identity(fileSystem.apply(path), fileKey, attributes.size(),
                    attributes.lastModifiedTime());
        }

        @Override
        public boolean isSameFile(Path one, Path other) throws IOException {
            comparisons++;
            if (failing) {
                throw new IOException("injected: the identity cannot be read");
            }
            return Files.isSameFile(one, other);
        }
    }

    @BeforeEach
    void createFiles() throws IOException {
        FileTime time = FileTime.fromMillis(1_700_000_000_000L);
        first = Files.writeString(dir.resolve("first.ctc"), "same size\n");
        hardLink = Files.createLink(dir.resolve("hard.ctc"), first);
        twin = Files.writeString(dir.resolve("twin.ctc"), "same size\n");
        Files.setLastModifiedTime(first, time);
        Files.setLastModifiedTime(twin, time);
    }

    private static Optional<String> refusal(List<Path> certificates, StartValidation.Identification identification) {
        return StartValidation.repeatedCertificate(certificates, identification).map(StartValidation.Refusal::message);
    }

    private static String named(Path later, Path earlier) {
        return "the certificate '" + later + "' is the certificate '" + earlier + "', given before";
    }

    /** Two names of one file without keys are found by the identity check. */
    @Test
    void linkedNamesWithoutKeysAreOneFile() {
        Fake fake = Fake.withoutKeysFor(path -> true);
        assertEquals(Optional.of(named(hardLink, first)), refusal(List.of(first, hardLink), fake));
        assertEquals(1, fake.comparisons);
    }

    /**
     * Distinct files of equal size and time without keys are compared and found distinct; files
     * of another size are not compared at all.
     */
    @Test
    void distinctFilesWithoutKeysAreComparedOnlyWhenAlike() throws IOException {
        Fake fake = Fake.withoutKeysFor(path -> true);
        assertEquals(Optional.empty(), refusal(List.of(first, twin), fake));
        assertEquals(1, fake.comparisons);
        Path other = Files.writeString(dir.resolve("other.ctc"), "another size\n");
        Fake unalike = Fake.withoutKeysFor(path -> true);
        assertEquals(Optional.empty(), refusal(List.of(first, other), unalike));
        assertEquals(0, unalike.comparisons);
    }

    /** A name with a key and a name without one, of one file, are found in either order. */
    @Test
    void keyedAndKeylessNamesOfOneFileAreOneFile() {
        Fake hardLinkKeyless = Fake.withoutKeysFor(path -> path.equals(hardLink));
        assertEquals(Optional.of(named(hardLink, first)), refusal(List.of(first, hardLink), hardLinkKeyless));
        Fake firstKeyless = Fake.withoutKeysFor(path -> path.equals(first));
        assertEquals(Optional.of(named(hardLink, first)), refusal(List.of(first, hardLink), firstKeyless));
        Fake keyed = Fake.withoutKeysFor(path -> false);
        assertEquals(Optional.of(named(hardLink, first)), refusal(List.of(first, hardLink), keyed));
        assertEquals(0, keyed.comparisons);
    }

    /** An equal key identifies one file only within one file system. */
    @Test
    void equalKeysInTwoFileSystemsAreDistinctFiles() {
        Fake twoSystems = new Fake(path -> false, path -> path.equals(first) ? "one" : "two", path -> "k", false);
        assertEquals(Optional.empty(), refusal(List.of(first, twin), twoSystems));
        Fake oneSystem = new Fake(path -> false, path -> "one", path -> "k", false);
        assertEquals(Optional.of(named(twin, first)), refusal(List.of(first, twin), oneSystem));
    }

    /**
     * An identity check that fails counts as different files unless the normalised paths are
     * equal; two names that differ are then distinct.
     */
    @Test
    void failedIdentityCheckCountsAsDifferentFiles() {
        Fake failing = new Fake(path -> true, Path::getFileSystem, null, true);
        assertEquals(Optional.empty(), refusal(List.of(first, hardLink), failing));
        assertEquals(1, failing.comparisons);
    }

    /**
     * Two certificates whose normalised absolute paths are equal but whose canonical forms differ,
     * through a directory link followed by {@code ..}, name two files of equal size and time
     * without keys; the comparison fails, and the equal normalised paths alone refuse them.
     */
    @Test
    void failedIdentityCheckWithEqualNormalisedPathsIsOneFile() throws IOException {
        Path real = Files.createDirectories(dir.resolve("real").resolve("sub"));
        Path link = Files.createSymbolicLink(dir.resolve("link"), real);
        Path throughLink = link.resolve("..").resolve("first.ctc");
        Path elsewhere = Files.writeString(dir.resolve("real").resolve("first.ctc"), "same size\n");
        Files.setLastModifiedTime(elsewhere, Files.getLastModifiedTime(first));
        assertEquals(first, throughLink.toAbsolutePath().normalize());
        assertEquals(elsewhere.toRealPath(), throughLink.toRealPath());
        Fake failing = new Fake(path -> true, Path::getFileSystem, null, true);
        assertEquals(Optional.of(named(first, throughLink)), refusal(List.of(throughLink, first), failing));
        assertEquals(1, failing.comparisons);
    }

    /**
     * Equal file keys in one file system are one file, whatever the comparison would say: the
     * comparison is not made, so its failure cannot make them distinct.
     */
    @Test
    void equalKeysDecideWithoutTheComparison() {
        Fake failing = new Fake(path -> false, Path::getFileSystem, null, true);
        assertEquals(Optional.of(named(hardLink, first)), refusal(List.of(first, hardLink), failing));
        assertEquals(0, failing.comparisons);
    }
}
