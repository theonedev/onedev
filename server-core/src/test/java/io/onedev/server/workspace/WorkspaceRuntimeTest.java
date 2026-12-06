package io.onedev.server.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import io.onedev.agent.workspace.FileData;
import io.onedev.agent.workspace.GitExecutionResult;
import io.onedev.agent.workspace.WorkspaceUtils;
import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.terminal.Shell;
import io.onedev.server.terminal.Terminal;

public class WorkspaceRuntimeTest {

    @Test
    public void shouldBuildPublishedPortUrlsWithoutTailscale() {
        var runtime = new TestRuntime("workspace.example.com", Map.of(3000, 49152), null);

        assertEquals("http://workspace.example.com:49152", runtime.getPortUrls().get(3000));
    }

    @Test
    public void shouldBuildContainerPortUrlsWithTailscale() {
        var runtime = new TestRuntime("workspace.example.com", Map.of(3000, 49152), "100.64.0.1");

        assertEquals("http://100.64.0.1:3000", runtime.getPortUrls().get(3000));
    }

    @Test
    public void shouldBracketIpv6TailscaleAddress() {
        var runtime = new TestRuntime("workspace.example.com", Map.of(3000, 49152), "fd7a:115c:a1e0::1");

        assertEquals("http://[fd7a:115c:a1e0::1]:3000", runtime.getPortUrls().get(3000));
    }

    @Test
    public void shouldUseTaskPaneExitCode() throws InterruptedException {
        assertEquals(0, runWithPaneState("%7:1:0"));
        assertEquals(23, runWithPaneState("%7:1:23"));
    }

    @Test
    public void shouldRejectMissingStatusOrAnotherPanesExitCode() {
        assertThrows(ExplicitException.class, () -> runWithPaneState("%7:1:"));
        assertThrows(ExplicitException.class, () -> runWithPaneState("%8:1:0"));
    }

    private int runWithPaneState(String state) throws InterruptedException {
        var runtime = new TestRuntime("localhost", Map.of(), null) {
            @Override
            public String executeTmux(String shellId, List<String> args) {
                if (args.get(0).equals("show-options")) {
                    assertEquals(List.of("show-options", "-gv", WorkspaceUtils.TASK_PANE_OPTION), args);
                    return "%7";
                }
                assertEquals("%7", args.get(args.indexOf("-t") + 1));
                return state;
            }
        };
        return runtime.awaitTask("test-shell");
    }

    private static class TestRuntime extends WorkspaceRuntime {

        private final String portHost;

        private final Map<Integer, Integer> portMappings;

        private final String tailscaleIp;

        TestRuntime(String portHost, Map<Integer, Integer> portMappings, @Nullable String tailscaleIp) {
            this.portHost = portHost;
            this.portMappings = new LinkedHashMap<>(portMappings);
            this.tailscaleIp = tailscaleIp;
        }

        @Override
        public String executeTmux(String shellId, List<String> args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public GitExecutionResult executeGitCommand(String[] gitArgs) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileData readFile(String path) {
            throw new UnsupportedOperationException();
        }

        @Override
        protected Shell doOpenShell(String shellId, Terminal terminal, List<String> shellArgs) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void await() {
            throw new UnsupportedOperationException();
        }

        @Override
        public String getPortHost() {
            return portHost;
        }

        @Override
        public Map<Integer, Integer> getPortMappings() {
            return portMappings;
        }

        @Override
        protected String getTailscaleIp() {
            return tailscaleIp;
        }

    }

}
