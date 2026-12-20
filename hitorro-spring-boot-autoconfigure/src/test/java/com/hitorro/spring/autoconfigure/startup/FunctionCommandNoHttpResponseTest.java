package com.hitorro.spring.autoconfigure.startup;

import com.hitorro.util.commandandcontrol.FunctionCommand;
import com.hitorro.util.commandandcontrol.Response;
import com.hitorro.util.commandandcontrol.ano.CommandDef;
import com.hitorro.util.commandandcontrol.DebugCommandArg;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * HITORRO-108: a command that fails when run from a startup script (no HTTP response, as in a Spring Boot app) must
 * report the error to the log/output; FunctionCommand.writeJsonError must never throw a NullPointerException.
 */
class FunctionCommandNoHttpResponseTest {
    public static class Failing {
        @CommandDef(command = "failing", description = "always fails")
        public String fail() {
            throw new IllegalStateException("no command line");
        }
    }

    @Test
    void failingCommandWithNoHttpResponseDoesNotNpe() throws Exception {
        Method m = Failing.class.getMethod("fail");
        CommandDef def = m.getAnnotation(CommandDef.class);
        FunctionCommand cmd = new FunctionCommand(new Failing(), m, def, new DebugCommandArg[0]);
        Response response = mock(Response.class);
        when(response.getHttpResponse()).thenReturn(null);
        assertThatCode(() -> cmd.execute("failing", null, response, null, com.hitorro.util.commandandcontrol.RestOperations.Get))
                .as("executing a failing command with no HTTP response")
                .doesNotThrowAnyException();
    }
}
