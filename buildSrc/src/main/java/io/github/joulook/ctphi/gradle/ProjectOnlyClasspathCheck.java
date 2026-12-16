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

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.artifacts.component.ComponentIdentifier;
import org.gradle.api.artifacts.component.ProjectComponentIdentifier;
import org.gradle.api.artifacts.result.ResolvedArtifactResult;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.SetProperty;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;

/**
 * Checks that a runtime class path consists of ctphi's own project modules only: every artifact
 * must come from one of the given projects of this build, so that no third-party library, file
 * dependency, external module or project of another build is on the runtime class path. The task
 * has no outputs, so it always runs.
 */
public abstract class ProjectOnlyClasspathCheck extends DefaultTask {

    /** Creates the task. */
    public ProjectOnlyClasspathCheck() {
    }

    /**
     * Returns the files of the class path, so that the task runs after they are built.
     *
     * @return the class-path files
     */
    @Classpath
    public abstract ConfigurableFileCollection getClasspathFiles();

    /**
     * Returns the resolved artifacts of the class path, which tell where each file comes from.
     *
     * @return the resolved artifacts
     */
    @Internal
    public abstract SetProperty<ResolvedArtifactResult> getArtifacts();

    /**
     * Returns the paths of the projects of this build whose artifacts are allowed.
     *
     * @return the allowed project paths
     */
    @Input
    public abstract SetProperty<String> getAllowedProjects();

    /**
     * Returns the name of the checked project, used in the failure message.
     *
     * @return the project name
     */
    @Input
    public abstract Property<String> getProjectName();

    /** Checks the class path. */
    @TaskAction
    public void check() {
        Set<String> allowed = getAllowedProjects().get();
        List<String> foreign = new ArrayList<>();
        for (ResolvedArtifactResult artifact : getArtifacts().get()) {
            ComponentIdentifier component = artifact.getId().getComponentIdentifier();
            boolean own = component instanceof ProjectComponentIdentifier project
                    && project.getBuild().getBuildPath().equals(":")
                    && allowed.contains(project.getProjectPath());
            if (!own) {
                foreign.add(artifact.getFile().getName() + " (" + component.getDisplayName() + ")");
            }
        }
        if (!foreign.isEmpty()) {
            foreign.sort(null);
            throw new GradleException("The runtime class path of " + getProjectName().get()
                    + " must hold ctphi modules only, but it also holds: " + String.join(", ", foreign));
        }
    }
}
