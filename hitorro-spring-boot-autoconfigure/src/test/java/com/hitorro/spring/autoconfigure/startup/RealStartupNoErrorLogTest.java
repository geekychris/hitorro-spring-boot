package com.hitorro.spring.autoconfigure.startup;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.hitorro.spring.autoconfigure.HitorroProperties;
import com.hitorro.spring.autoconfigure.service.ServiceContextManager;
import org.apache.log4j.AppenderSkeleton;
import org.apache.log4j.spi.LoggingEvent;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HITORRO-108: runs the real startup (ServiceContextManager, the BasicService startup script with the same
 * commands as hitorro-all's basicservice.scr) and fails on any ERROR line. HiTorro logs through log4j 1.x
 * (reload4j) so that is captured in addition to logback, and so is stderr (printStackTrace) — the startup NPE
 * reached the log only as a bare stack trace there.
 */
class RealStartupNoErrorLogTest {
    /** same commands as hitorro-all data/initdb/commandscripts/basicservice.scr */
    private static final String STARTUP_SCRIPT = "env.uptime;\n";

    private static final String SCRIPT = "data/initdb/commandscripts/basicservice.scr";

    /**
     * The real hitorro-all basicservice.scr when one can be found (-Dhitorro.all.dir, a hitorro-all checkout
     * next to this repository, or this repository checked out inside hitorro-all), so a re-added bad command
     * such as env.time is caught; otherwise the same commands inline.
     */
    private static String startupScript() throws Exception {
        List<String> candidates = new ArrayList<>();
        if (System.getProperty("hitorro.all.dir") != null) {
            candidates.add(System.getProperty("hitorro.all.dir"));
        }
        // the test runs in hitorro-spring-boot/hitorro-spring-boot-autoconfigure
        candidates.add("../../hitorro-all");
        candidates.add("../..");
        for (String dir : candidates) {
            Path real = Path.of(dir).resolve(SCRIPT);
            if (Files.exists(real)) {
                return Files.readString(real);
            }
        }
        return STARTUP_SCRIPT;
    }

    static class Log4jCapture extends AppenderSkeleton {
        final List<String> errors = new CopyOnWriteArrayList<>();
        final List<String> all = new CopyOnWriteArrayList<>();

        @Override
        protected void append(LoggingEvent e) {
            all.add(String.valueOf(e.getRenderedMessage()));
            if (e.getLevel().isGreaterOrEqual(org.apache.log4j.Level.ERROR)) {
                errors.add("log4j " + e.getLoggerName() + ": " + e.getRenderedMessage());
            } else if (String.valueOf(e.getRenderedMessage()).startsWith("Unknown command:")) {
                // a startup script command that does not exist (basicservice.scr's env.time)
                errors.add("log4j " + e.getLoggerName() + ": " + e.getRenderedMessage());
            }
        }

        @Override
        public void close() {
        }

        @Override
        public boolean requiresLayout() {
            return false;
        }
    }

    @Test
    void realStartupLogsNoErrors() throws Exception {
        Path home = Files.createTempDirectory("hitorro-startup");
        Path script = home.resolve("data/initdb/commandscripts/basicservice.scr");
        Files.createDirectories(script.getParent());
        Files.writeString(script, startupScript());

        Files.createDirectories(home.resolve("config"));
        Files.createDirectories(home.resolve("logs"));
        Files.writeString(home.resolve("config/log4j.properties"),
                "log4j.rootLogger=INFO, A\nlog4j.appender.A=org.apache.log4j.ConsoleAppender\n"
                        + "log4j.appender.A.layout=org.apache.log4j.PatternLayout\nlog4j.appender.A.layout.ConversionPattern=%p %c %m%n\n");
        String oldBin = System.getProperty("HT_BIN");
        String oldHome = System.getProperty("HT_HOME");
        System.setProperty("HT_BIN", home.toString());
        System.setProperty("HT_HOME", home.toString());
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> logback = new ListAppender<>();
        logback.start();
        root.addAppender(logback);
        // HiTorro installs its own log4j repository when its Log class initialises: do that first so the
        // appender goes on the root that the startup actually logs to
        com.hitorro.util.core.Log.util.getName();
        Log4jCapture log4j = new Log4jCapture();
        org.apache.log4j.Logger.getRootLogger().addAppender(log4j);
        // a stack trace printed straight to stderr (printStackTrace) is how the startup NPE reached the log
        // before HITORRO-108, without any ERROR line: capture stderr too and fail on an exception in it
        PrintStream oldErr = System.err;
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        System.setErr(new PrintStream(new TeeStream(oldErr, stderr), true, StandardCharsets.UTF_8));
        try {
            HitorroProperties props = new HitorroProperties();
            props.setHtHome(home.toString());
            props.setHtBin(home.toString());
            props.getServices().setLoad(List.of("com.hitorro.base.service.BasicService"));

            // the basic verbs (run, env.uptime, ...) are what the startup script executes
            com.hitorro.util.commandandcontrol.CommandRegistry.getRegistry().registerBasicVerbs();
            ServiceContextManager mgr = new ServiceContextManager(props, null);
            mgr.afterPropertiesSet();
            mgr.destroy();

            System.err.flush();
            List<String> errors = new ArrayList<>(log4j.errors);
            stderr.toString(StandardCharsets.UTF_8).lines()
                    .filter(l -> l.matches("^(Caused by: )?[\\w.$]+(Exception|Error)(: .*)?$"))
                    .forEach(l -> errors.add("stderr: " + l));
            logback.list.stream().filter(e -> e.getLevel().isGreaterOrEqual(Level.ERROR))
                    .forEach(e -> errors.add("logback " + e.getLoggerName() + ": " + e.getFormattedMessage()
                            + (e.getThrowableProxy() != null ? " [" + e.getThrowableProxy().getClassName() + "]" : "")));
            assertThat(errors).as("ERROR-level log lines during real startup").isEmpty();
            // the script's env.uptime must have produced its rows (it threw before the fix)
            assertThat(log4j.all).as("env.uptime output in the startup script log").anyMatch(m -> m.contains("Delta"));
        } finally {
            System.setErr(oldErr);
            restore("HT_BIN", oldBin);
            restore("HT_HOME", oldHome);
            root.detachAppender(logback);
            org.apache.log4j.Logger.getRootLogger().removeAppender(log4j);
        }
    }

    /** Writes to the real stream and a capture. */
    static class TeeStream extends OutputStream {
        private final OutputStream a;
        private final OutputStream b;

        TeeStream(OutputStream a, OutputStream b) {
            this.a = a;
            this.b = b;
        }

        @Override
        public void write(int c) throws java.io.IOException {
            a.write(c);
            b.write(c);
        }

        @Override
        public void write(byte[] buf, int off, int len) throws java.io.IOException {
            a.write(buf, off, len);
            b.write(buf, off, len);
        }

        @Override
        public void flush() throws java.io.IOException {
            a.flush();
            b.flush();
        }
    }

    private static void restore(String key, String old) {
        if (old == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, old);
        }
    }
}
