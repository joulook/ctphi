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
import org.gradle.api.Task;
import org.gradle.api.specs.Spec;
import org.gradle.api.tasks.SourceTask;

/**
 * Holds for a source task whose sources contain a file other than {@code module-info.java} and
 * {@code package-info.java}, that is, a module that declares at least one type. The javadoc tool
 * refuses to run on a module without types.
 */
public final class DeclaresTypes implements Spec<Task> {

    /** Creates the specification. */
    public DeclaresTypes() {
    }

    @Override
    public boolean isSatisfiedBy(Task task) {
        for (File file : ((SourceTask) task).getSource().getFiles()) {
            String name = file.getName();
            if (!name.equals("module-info.java") && !name.equals("package-info.java")) {
                return true;
            }
        }
        return false;
    }
}
