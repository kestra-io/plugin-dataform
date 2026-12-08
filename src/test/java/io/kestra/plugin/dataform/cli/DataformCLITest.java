package io.kestra.plugin.dataform.cli;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTaskException;
import io.kestra.core.models.validations.ModelValidator;
import io.kestra.core.runners.RunContext;
import io.kestra.core.runners.RunContextFactory;
import io.kestra.core.serializers.JacksonMapper;
import io.kestra.core.utils.IdUtils;
import io.kestra.core.utils.TestsUtils;
import io.kestra.plugin.core.runner.Process;
import io.kestra.plugin.scripts.exec.scripts.models.DockerOptions;
import io.kestra.plugin.scripts.exec.scripts.models.ScriptOutput;
import io.kestra.plugin.scripts.runner.docker.Docker;

import jakarta.inject.Inject;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

@KestraTest
class DataformCLITest {

    @Inject
    private RunContextFactory runContextFactory;

    @Inject
    private ModelValidator modelValidator;

    @Test
    @SuppressWarnings("unchecked")
    void run() throws Exception {
        String environmentKey = "MY_KEY";
        String environmentValue = "MY_VALUE";

        DataformCLI.DataformCLIBuilder<?, ?> dataformBuilder = DataformCLI.builder()
            .id(IdUtils.create())
            .type(DataformCLI.class.getName())
            .docker(DockerOptions.builder().image("dataformco/dataform:latest").entryPoint(Collections.emptyList()).build())
            .commands(Property.ofValue(List.of("dataform --version")));

        DataformCLI runner = dataformBuilder.build();

        RunContext runContext = TestsUtils.mockRunContext(runContextFactory, runner, Map.of("environmentKey", environmentKey, "environmentValue", environmentValue));

        ScriptOutput scriptOutput = runner.run(runContext);
        assertThat(scriptOutput.getExitCode(), is(0));

        runner = dataformBuilder
            .env(Property.ofValue(Map.of("{{ inputs.environmentKey }}", "{{ inputs.environmentValue }}")))
            .beforeCommands(
                Property.ofValue(
                    List.of(
                        "dataform init postgres new_project",
                        "cd new_project"
                    )
                )
            )
            .commands(
                Property.ofValue(
                    List.of(
                        "echo \"::{\\\"outputs\\\":{" +
                            "\\\"customEnv\\\":\\\"$" + environmentKey + "\\\"" +
                            "}}::\"",
                        "dataform compile | tr -d ' \n' | xargs -0 -I {} echo '::{\"outputs\":{}}::'"
                    )
                )
            )
            .build();

        scriptOutput = runner.run(runContext);
        assertThat(scriptOutput.getExitCode(), is(0));
        assertThat(scriptOutput.getVars().get("customEnv"), is(environmentValue));
    }

    @Test
    void existingYamlStillBinds() throws Exception {
        var task = JacksonMapper.ofYaml().readValue("""
            id: %s
            type: io.kestra.plugin.dataform.cli.DataformCLI
            beforeCommands:
              - dataform compile
            commands:
              - dataform run --dry-run
            env:
              "{{ inputs.key }}": "{{ inputs.value }}"
            docker:
              image: custom:1
            containerImage: custom:2
            inputFiles:
              sa.json: "{}"
            namespaceFiles:
              enabled: true
            outputFiles:
              - out.json
            """.formatted(IdUtils.create()), DataformCLI.class);
        var runContext = TestsUtils.mockRunContext(runContextFactory, task, Map.of("key", "MY_KEY", "value", "MY_VALUE"));

        assertThat(modelValidator.isValid(task).isEmpty(), is(true));
        assertThat(task.getTaskRunner(), instanceOf(Docker.class));
        assertThat(task.getDocker().getImage(), is("custom:1"));
        assertThat(runContext.render(task.getContainerImage()).as(String.class).orElseThrow(() -> new IllegalStateException("`containerImage` did not bind")), is("custom:2"));
        assertThat(runContext.render(task.getEnv()).asMap(String.class, String.class), is(Map.of("MY_KEY", "MY_VALUE")));
        assertThat(runContext.render(task.getOutputFiles()).asList(String.class), is(List.of("out.json")));
    }

    @Test
    void failingBeforeCommandIsIgnoredByDefault() throws Exception {
        var task = processTask().build();
        var runContext = TestsUtils.mockRunContext(runContextFactory, task, Map.of());

        assertThat(task.run(runContext).getExitCode(), is(0));
    }

    @Test
    void failFastStopsAtTheFailingBeforeCommand() throws Exception {
        var task = processTask().failFast(Property.ofValue(true)).build();
        var runContext = TestsUtils.mockRunContext(runContextFactory, task, Map.of());

        var error = assertThrows(RunnableTaskException.class, () -> task.run(runContext));

        assertThat(((ScriptOutput) error.getOutput()).getExitCode(), is(1));
    }

    @Test
    void toStringDoesNotExposeEnv() {
        var task = DataformCLI.builder()
            .id(IdUtils.create())
            .type(DataformCLI.class.getName())
            .commands(Property.ofValue(List.of("dataform --version")))
            .env(Property.ofValue(Map.of("DATAFORM_TOKEN", "env-secret")))
            .build();

        assertThat(task.toString(), not(containsString("env-secret")));
    }

    private static DataformCLI.DataformCLIBuilder<?, ?> processTask() {
        return DataformCLI.builder()
            .id(IdUtils.create())
            .type(DataformCLI.class.getName())
            .taskRunner(Process.instance())
            .beforeCommands(Property.ofValue(List.of("false")))
            .commands(Property.ofValue(List.of("echo done")));
    }
}
