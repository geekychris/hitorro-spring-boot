package com.hitorro.spring.autoconfigure.startup;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.core.io.support.SpringFactoriesLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HITORRO-107: starting an application context with the Hitorro auto-configurations (including the command
 * scanning and the REST endpoint discovery that run at startup) must not log anything at ERROR.
 */
class StartupNoErrorLogTest {
    /** the auto-configurations that scan, register and list commands at startup (the others need a database) */
    private static final List<String> COMMAND_STARTUP = List.of(".commands.CommandAutoConfiguration",
            ".web.CommandEndpointAutoConfiguration", ".cli.HitorroCliAutoConfiguration",
            ".rest.HitorroRestAutoConfiguration");

    @Test
    void startupLogsNoErrors() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        try {
            List<String> names;
            try (var in = getClass().getClassLoader()
                    .getResourceAsStream("META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports")) {
                names = new String(in.readAllBytes()).lines().map(String::trim)
                        .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                        .filter(l -> COMMAND_STARTUP.stream().anyMatch(l::contains)).distinct().collect(Collectors.toList());
            }
            Path dir = Files.createTempDirectory("hitorro-startup");
            new WebApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(
                            names.stream().map(n -> {
                                try {
                                    return Class.forName(n);
                                } catch (ClassNotFoundException e) {
                                    throw new IllegalStateException(e);
                                }
                            }).toArray(Class<?>[]::new)))
                    .withPropertyValues("hitorro.home=" + dir)
                    .run(ctx -> {
                        // publishing the ready event runs the REST endpoint discovery that lists the commands
                        ctx.publishEvent(new org.springframework.boot.context.event.ApplicationReadyEvent(
                                new org.springframework.boot.SpringApplication(), new String[0], ctx, java.time.Duration.ZERO));
                    });
            List<String> errors = appender.list.stream().filter(e -> e.getLevel().isGreaterOrEqual(Level.ERROR))
                    .map(e -> e.getLoggerName() + ": " + e.getFormattedMessage()
                            + (e.getThrowableProxy() != null ? " [" + e.getThrowableProxy().getClassName() + "]" : ""))
                    .collect(Collectors.toList());
            assertThat(errors).as("ERROR-level log lines during startup").isEmpty();
        } finally {
            root.detachAppender(appender);
        }
    }
}
