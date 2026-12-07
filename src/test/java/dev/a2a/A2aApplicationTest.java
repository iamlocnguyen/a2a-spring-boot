package dev.a2a;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.SpringBootApplication;

class A2aApplicationTest {

    @Test
    void mainClassIsAnnotatedWithSpringBootApplication() {
        assertThat(A2aApplication.class).hasAnnotation(SpringBootApplication.class);
    }
}
