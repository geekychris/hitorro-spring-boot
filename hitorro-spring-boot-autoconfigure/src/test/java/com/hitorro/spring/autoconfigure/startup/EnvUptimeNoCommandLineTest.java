package com.hitorro.spring.autoconfigure.startup;

import com.hitorro.util.commandandcontrol.basiccommands.BasicCommands;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HITORRO-108: basicservice.scr runs {@code env.uptime} at startup. A Spring Boot app has no command-line
 * object, so uptime() must fall back to the JVM start time instead of throwing (the NPE that
 * FunctionCommand.writeJsonError then compounds).
 */
class EnvUptimeNoCommandLineTest {
    @Test
    void uptimeWithoutCommandLineFallsBackToJvmStartTime() {
        assertThat(BasicCommands.uptime()).as("env.uptime rows with no command line").isNotEmpty();
    }
}
