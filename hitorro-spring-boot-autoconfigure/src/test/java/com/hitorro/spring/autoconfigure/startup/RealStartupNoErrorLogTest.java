package com.hitorro.spring.autoconfigure.startup;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.hitorro.spring.autoconfigure.HitorroProperties;
import com.hitorro.spring.autoconfigure.service.ServiceContextManager;
import com.hitorro.spring.autoconfigure.service.SpringDatabaseConfigProvider;
import com.hitorro.util.cmdline.BaseCommandLine;
import com.hitorro.util.commandandcontrol.CommandSession;
import org.apache.log4j.AppenderSkeleton;
import org.apache.log4j.spi.LoggingEvent;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * HITORRO-108: the real startup (ServiceContextManager, then the startup command script basicservice.scr that a
 * Spring Boot app runs with no command line and no HTTP response) must log nothing at ERROR and print no stack
 * trace. HiTorro logs through log4j 1.x while Spring Boot logs through logback, so both are captured, and so are
 * System.out/err (a printStackTrace never reaches either logger).
 *
 * <p>The script is read from the hitorro-all checkout next to this repository (or -Dhitorro.all.dir) so a
 * misspelt command re-added to it is caught; without a checkout the commands it runs are used.
 */
class RealStartupNoErrorLogTest {
    /** what basicservice.scr runs today (after HITORRO-108) */
    private static final String FALLBACK_SCRIPT = "env.uptime;\n";

    private static Path startupScript() {
        List<Path> dirs = new ArrayList<>();
        if (System.getProperty("hitorro.all.dir") != null) {
            dirs.add(Path.of(System.getProperty("hitorro.all.dir")));
        }
        Path p = Path.of("").toAbsolutePath();
        for (int i = 0; i < 4 && p != null; i++, p = p.getParent()) {
            dirs.add(p.resolveSibling("hitorro-all"));
        }
        return dirs.stream().map(d -> d.resolve("data/initdb/commandscripts/basicservice.scr"))
                .filter(Files::isRegularFile).findFirst().orElse(null);
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    @Test
    void realStartupLogsNoErrorsAndNoStackTraces() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> logback = new ListAppender<>();
        logback.start();
        root.addAppender(logback);

        List<String> log4jErrors = Collections.synchronizedList(new ArrayList<>());
        AppenderSkeleton log4j = new AppenderSkeleton() {
            @Override
            protected void append(LoggingEvent e) {
                if (e.getLevel().isGreaterOrEqual(org.apache.log4j.Level.ERROR)) {
                    log4jErrors.add(e.getLoggerName() + ": " + e.getRenderedMessage());
                }
            }

            @Override
            public void close() {
            }

            @Override
            public boolean requiresLayout() {
                return false;
            }
        };
        org.apache.log4j.Logger.getRootLogger().addAppender(log4j);

        PrintStream oldOut = System.out, oldErr = System.err;
        ByteArrayOutputStream console = new ByteArrayOutputStream();
        PrintStream tee = new PrintStream(console, true, StandardCharsets.UTF_8);
        String oldHome = System.getProperty("HT_HOME"), oldBin = System.getProperty("HT_BIN");
        ByteArrayOutputStream scriptOutput = new ByteArrayOutputStream();
        BaseCommandLine oldCommandLine = BaseCommandLine.getCommandLine();
        System.setOut(tee);
        System.setErr(tee);
        try {
            // a Spring Boot app has no command-line object
            BaseCommandLine.setCommandLine(null);

            // what HitorroEnvironmentPostProcessor sets up in a real app
            Path home = Files.createTempDirectory("hitorro-startup");
            Files.createDirectories(home.resolve("config"));
            System.setProperty("HT_HOME", home.toString());
            System.setProperty("HT_BIN", home.toString());
            HitorroProperties props = new HitorroProperties();
            props.setHtHome(home.toString());
            DataSource dataSource = mock(DataSource.class);
            Connection connection = mock(Connection.class);
            when(dataSource.getConnection()).thenReturn(connection);
            when(connection.getMetaData()).thenReturn(mock(DatabaseMetaData.class));
            ServiceContextManager manager = new ServiceContextManager(props,
                    new SpringDatabaseConfigProvider(dataSource, new DataSourceProperties()));
            manager.afterPropertiesSet();

            Path script = startupScript();
            Path run = script != null ? script : Files.writeString(Files.createTempFile("basicservice", ".scr"), FALLBACK_SCRIPT);
            // a script session writing to a buffer (no terminal, no HTTP response behind it)
            CommandSession session = new CommandSession() {
                {
                    m_os = scriptOutput;
                }
            };
            session.executeScript(session, run.toFile());
            manager.destroy();
        } finally {
            System.setOut(oldOut);
            System.setErr(oldErr);
            BaseCommandLine.setCommandLine(oldCommandLine);
            restore("HT_HOME", oldHome);
            restore("HT_BIN", oldBin);
            root.detachAppender(logback);
            org.apache.log4j.Logger.getRootLogger().removeAppender(log4j);
        }

        List<String> errors = new ArrayList<>(log4jErrors);
        errors.addAll(logback.list.stream().filter(e -> e.getLevel().isGreaterOrEqual(Level.ERROR))
                .map(e -> e.getLoggerName() + ": " + e.getFormattedMessage()
                        + (e.getThrowableProxy() != null ? " [" + e.getThrowableProxy().getClassName() + "]" : ""))
                .collect(Collectors.toList()));
        String out = console.toString(StandardCharsets.UTF_8);
        // a printStackTrace (CommandRegistry did one for the NPE) reaches neither logger
        if (java.util.regex.Pattern.compile("(?m)^\\s+at \\S+\\(.*\\)$").matcher(out).find()
                || out.contains("NullPointerException") || out.contains(" ERROR ")) {
            errors.add("console output: " + out);
        }
        assertThat(errors).as("ERROR lines / stack traces during the real startup").isEmpty();
        assertThat(scriptOutput.toString(StandardCharsets.UTF_8)).as("a script command that does not exist")
                .doesNotContain("Unknown command").doesNotContain("listing commands");
        assertThat(out).as("no command list printed for a script command").doesNotContain("listing commands");
    }
}
