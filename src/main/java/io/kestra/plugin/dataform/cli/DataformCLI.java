package io.kestra.plugin.dataform.cli;

import java.util.List;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.models.tasks.runners.TaskRunner;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.scripts.exec.AbstractExecScript;
import io.kestra.plugin.scripts.exec.scripts.models.DockerOptions;
import io.kestra.plugin.scripts.exec.scripts.models.ScriptOutput;
import io.kestra.plugin.scripts.runner.docker.Docker;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.*;
import lombok.experimental.SuperBuilder;

@SuperBuilder
// callSuper = false keeps the inherited env out of toString, it can hold credentials
@ToString(callSuper = false)
@EqualsAndHashCode
@Getter
@NoArgsConstructor
@Schema(
    title = "Run Dataform CLI commands in Kestra",
    description = """
        Executes Dataform CLI commands through the configured task runner. Defaults to a container run with image `dataformco/dataform:latest`; override with taskRunner or containerImage. Supports setup commands, custom env, namespace/input/output files, and `durable` checkpoints on Kestra 2.1+."""
)
@Plugin(
    examples = {
        @Example(
            title = "Compile and run a Dataform project from Git",
            full = true,
            code = {
                """
                    id: dataform
                    namespace: company.team
                    tasks:
                      - id: wdir
                        type: io.kestra.plugin.core.flow.WorkingDirectory
                        tasks:
                          - id: clone_repo
                            type: io.kestra.plugin.git.Clone
                            url: https://github.com/dataform-co/dataform-example-project-bigquery

                          - id: transform
                            type: io.kestra.plugin.dataform.cli.DataformCLI
                            beforeCommands:
                              - npm install @dataform/core
                              - dataform compile
                            env:
                              GOOGLE_APPLICATION_CREDENTIALS: "sa.json"
                            inputFiles:
                              sa.json: "{{ secret('GCP_SERVICE_ACCOUNT_JSON') }}"
                              .df-credentials.json: |
                                {
                                  "projectId": "<gcp-project-id>",
                                  "location": "us"
                                }
                            commands:
                              - dataform run --dry-run
                    """
            }
        )
    }
)
public class DataformCLI extends AbstractExecScript implements RunnableTask<ScriptOutput> {
    private static final String DEFAULT_IMAGE = "dataformco/dataform:latest";

    @Schema(
        title = "Run Dataform CLI commands",
        description = """
            Required Dataform CLI commands, run after `beforeCommands` as one script with `interpreter` (default `/bin/sh -c`)."""
    )
    @NotNull
    @PluginProperty(group = "main")
    protected Property<List<String>> commands;

    @Schema(
        title = "Deprecated Docker runner settings",
        description = "Legacy DockerOptions field; prefer taskRunner. If provided without image or entryPoint, defaults to `dataformco/dataform:latest` and an empty entrypoint."
    )
    @PluginProperty(group = "deprecated")
    @Deprecated
    private DockerOptions docker;

    @Schema(
        title = "Select task runner implementation",
        description = "Defaults to the Docker runner; plugin task runners may expose their own properties."
    )
    @PluginProperty(group = "execution")
    @Builder.Default
    @Valid
    private TaskRunner<?> taskRunner = Docker.instance();

    @Schema(
        title = "Container image for task runner",
        description = "Used only for container-based task runners; defaults to `dataformco/dataform:latest`."
    )
    @Builder.Default
    @PluginProperty(group = "execution")
    private Property<String> containerImage = Property.ofValue(DEFAULT_IMAGE);

    @Schema(
        title = "Stop at the first failing command",
        description = """
            Runs `beforeCommands` and `commands` with `set -e` when true. Defaults to `false`, so a failing line before the last one does not fail the task, as in earlier versions."""
    )
    @Builder.Default
    @PluginProperty(group = "reliability")
    private Property<Boolean> failFast = Property.ofValue(false);

    @Override
    public ScriptOutput run(RunContext runContext) throws Exception {
        return this.commands(runContext)
            .withInterpreter(this.getInterpreter())
            .withBeforeCommands(this.getBeforeCommands())
            .withBeforeCommandsWithOptions(true)
            .withCommands(this.commands)
            .run();
    }

    @Override
    protected DockerOptions injectDefaults(RunContext runContext, DockerOptions original) {
        var builder = original.toBuilder();
        if (original.getImage() == null) {
            builder.image(DEFAULT_IMAGE);
        }
        if (original.getEntryPoint() == null || original.getEntryPoint().isEmpty()) {
            builder.entryPoint(List.of(""));
        }

        return builder.build();
    }
}
