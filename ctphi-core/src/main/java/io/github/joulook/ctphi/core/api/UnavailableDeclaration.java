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
package io.github.joulook.ctphi.core.api;

/**
 * A declaration of a kind that this build does not read: its kind and name are kept, its body is
 * not. It holds the accounted bytes of the object and its name, which it gives back when closed.
 */
public final class UnavailableDeclaration implements ModelDeclaration {

    private final Kind kind;
    private final String file;
    private final Name name;
    private final Reservation storage;
    private boolean closed;

    /**
     * Creates the declaration.
     *
     * @param kind the kind
     * @param file the path of the file that declares it, as given on the command line
     * @param name the name, at its position
     * @param storage the reservation of the declaration's bytes, which it takes over and closes
     * @throws NullPointerException if an argument is null
     */
    public UnavailableDeclaration(Kind kind, String file, Name name, Reservation storage) {
        this.kind = PropertyArgs.nonNull(kind, "kind");
        this.file = PropertyArgs.nonNull(file, "file");
        this.name = PropertyArgs.nonNull(name, "name");
        this.storage = PropertyArgs.nonNull(storage, "storage");
    }

    @Override
    public Kind kind() {
        return kind;
    }

    @Override
    public Name name() {
        return name;
    }

    @Override
    public String file() {
        return file;
    }

    @Override
    public long accountedBytes() {
        return storage.accountedBytes();
    }

    @Override
    public boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            storage.close();
        }
    }
}
