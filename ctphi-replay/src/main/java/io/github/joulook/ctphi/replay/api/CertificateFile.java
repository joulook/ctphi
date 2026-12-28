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

package io.github.joulook.ctphi.replay.api;

import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.replay.internal.Certificate;
import java.util.List;

/**
 * What the reading of one certificate file gives. Its diagnostic, if it has one, went to the sink of
 * the read; the file was then not parsed and has a name and a digest only.
 *
 * <p>The result holds the accounted memory of its content; its holder closes it.
 */
public final class CertificateFile implements Accounted {

    private final String file;
    private final Certificate certificate;
    private final Reservation storage;
    private final String sha256;

    /**
     * Creates the result, which takes over the reservation.
     *
     * @param file the path of the file, as given on the command line
     * @param certificate the content, or null if the file has an error
     * @param storage the reservation that accounts the result and the content
     * @param sha256 the digest of all bytes of the file
     */
    CertificateFile(String file, Certificate certificate, Reservation storage, String sha256) {
        this.file = file;
        this.certificate = certificate;
        this.storage = storage;
        this.sha256 = sha256;
    }

    /**
     * Returns the path of the file, as given on the command line.
     *
     * @return the path
     */
    public String file() {
        return file;
    }

    /**
     * Tells whether the file was parsed without an error.
     *
     * @return whether it was parsed
     */
    public boolean parsed() {
        return certificate != null;
    }

    /**
     * Returns the SHA-256 digest of all bytes of the file, which the reader read to the end also
     * when the parsing ended early.
     *
     * @return 64 lower-case hexadecimal digits
     */
    public String sha256() {
        return sha256;
    }

    /**
     * Returns the digests that the certificate gives for the model files.
     *
     * @return the digests, at least one, in file order
     * @throws IllegalStateException if the file was not parsed
     */
    public List<String> modelDigests() {
        return certificate().modelDigests();
    }

    /**
     * Returns the digest that the certificate gives for the property file.
     *
     * @return 64 lower-case hexadecimal digits
     * @throws IllegalStateException if the file was not parsed
     */
    public String propertyDigest() {
        return certificate().propertyDigest();
    }

    /**
     * Returns the id of the check that the certificate is for.
     *
     * @return the id
     * @throws IllegalStateException if the file was not parsed
     */
    public String check() {
        return certificate().check();
    }

    /**
     * Returns the name of the job that made the certificate. It is information; nothing is compared
     * with it.
     *
     * @return the name
     * @throws IllegalStateException if the file was not parsed
     */
    public String job() {
        return certificate().job();
    }

    /**
     * Returns the witness kind.
     *
     * @return the kind
     * @throws IllegalStateException if the file was not parsed
     */
    public WitnessKind witness() {
        return certificate().witness();
    }

    /**
     * Returns the whole content.
     *
     * @return the content
     * @throws IllegalStateException if the file was not parsed
     */
    Certificate certificate() {
        if (certificate == null) {
            throw new IllegalStateException("the certificate file was not parsed");
        }
        return certificate;
    }

    @Override
    public long accountedBytes() {
        return storage.accountedBytes();
    }

    @Override
    public boolean isClosed() {
        return storage.isClosed();
    }

    /** Gives back the accounting of the result and its content. */
    @Override
    public void close() {
        storage.close();
    }
}
