package dev.a2a.agent.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class AgentPropertiesBindingTest {

    @Configuration
    @EnableConfigurationProperties(AgentProperties.class)
    static class BindingConfig {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(BindingConfig.class);

    @Test
    void bindsAllSevenFieldsViaCanonicalConstructor() {
        runner.withPropertyValues(
                        "app.agent.name=Custom Agent",
                        "app.agent.description=Custom Desc",
                        "app.agent.max-steps=8",
                        "app.agent.max-tool-calls=12",
                        "app.agent.run-timeout=45s",
                        "app.agent.max-peer-calls=3",
                        "app.agent.include-memory-context=true"
                )
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    AgentProperties props = ctx.getBean(AgentProperties.class);
                    assertThat(props.name()).isEqualTo("Custom Agent");
                    assertThat(props.description()).isEqualTo("Custom Desc");
                    assertThat(props.maxSteps()).isEqualTo(8);
                    assertThat(props.maxToolCalls()).isEqualTo(12);
                    assertThat(props.runTimeout()).isEqualTo(Duration.ofSeconds(45));
                    assertThat(props.maxPeerCalls()).isEqualTo(3);
                    assertThat(props.includeMemoryContext()).isTrue();
                });
    }

    @Test
    void appliesDefaultsWhenOptionalAndNegativePropertiesAreProvided() {
        runner.withPropertyValues(
                        "app.agent.name=   ",
                        "app.agent.max-steps=-1",
                        "app.agent.max-tool-calls=0",
                        "app.agent.run-timeout=0s",
                        "app.agent.max-peer-calls=-5"
                )
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    AgentProperties props = ctx.getBean(AgentProperties.class);
                    assertThat(props.name()).isEqualTo("Personal A2A Orchestrator");
                    assertThat(props.maxSteps()).isEqualTo(6);
                    assertThat(props.maxToolCalls()).isEqualTo(10);
                    assertThat(props.runTimeout()).isEqualTo(Duration.ofSeconds(60));
                    assertThat(props.maxPeerCalls()).isEqualTo(4);
                    assertThat(props.includeMemoryContext()).isFalse();
                });
    }

    @Test
    void failsBindingOnInvalidPropertyType() {
        runner.withPropertyValues("app.agent.max-steps=not-a-number")
                .run(ctx -> assertThat(ctx).hasFailed());
    }
}
