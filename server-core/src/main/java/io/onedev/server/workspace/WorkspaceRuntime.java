package io.onedev.server.workspace;

import static io.onedev.agent.workspace.WorkspaceUtils.TASK_PANE_OPTION;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.jspecify.annotations.Nullable;

import io.onedev.agent.workspace.FileData;
import io.onedev.agent.workspace.GitExecutionResult;
import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.terminal.Shell;
import io.onedev.server.terminal.Terminal;

public abstract class WorkspaceRuntime {

    private final Map<String, Shell> shells = new HashMap<>();

    private final Map<String, String> labels = new LinkedHashMap<>();

    /**
     * Open a terminal using the workspace's configured shell executable.
     * Each entry in {@code shellArgs} is a separate argument to that executable.
     * An empty list opens an interactive shell.
     */
    public synchronized void openShell(String shellId, Terminal terminal, String label, List<String> shellArgs) {
        var shell = doOpenShell(shellId, new Terminal() {

            @Override
            public void onShellOutput(String base64Data) {
                terminal.onShellOutput(base64Data);
            }

            @Override
            public void onShellExit() {
                synchronized (WorkspaceRuntime.this) {
                    labels.remove(shellId);
                    shells.remove(shellId);
                }
                terminal.onShellExit();
            }

        }, shellArgs);

        shells.put(shellId, shell);
        labels.put(shellId, label);
    }

    public int awaitTask(String shellId) throws InterruptedException {
        var pane = executeTmux(shellId, List.of("show-options", "-gv", TASK_PANE_OPTION));
        var args = List.of("display-message", "-p", "-t", pane, "#{pane_id}:#{pane_dead}:#{pane_dead_status}");
        while (true) {
            var state = executeTmux(shellId, args);
            if (!state.equals(pane + ":0:")) {
                var prefix = pane + ":1:";
                if (state.startsWith(prefix) && state.length() > prefix.length())
                    return Integer.parseInt(state.substring(prefix.length()));
                throw new ExplicitException("Task pane closed without an exit code");
            }
            TimeUnit.SECONDS.sleep(5);
        }
    }

    public abstract String executeTmux(String shellId, List<String> args);

    public abstract GitExecutionResult executeGitCommand(String[] gitArgs);

    /**
     * Read a file inside the workspace work directory. Implementations decide
     * how to access the file (local file system, agent round-trip, kubernetes
     * exec, etc.). Return {@code null} if the file does not exist.
     */
    @Nullable
    public abstract FileData readFile(String path);

    public synchronized Map<String, String> getShellLabels() {
        return new LinkedHashMap<>(labels);
    }

    public void terminateShell(String shellId) {
        Shell shell;
        synchronized (this) {
            shell = shells.remove(shellId);
            labels.remove(shellId);
        }
        if (shell != null)
            shell.terminate();
    }

    public void writeShellStdin(String shellId, String data) {
        Shell shell;
        synchronized (this) {
            shell = shells.get(shellId);
        }
        if (shell != null) 
            shell.writeToStdin(data);
    }

    public void resizeShell(String shellId, int rows, int cols) {
        Shell shell;
        synchronized (this) {
            shell = shells.get(shellId);
        }
        if (shell != null)
            shell.resize(rows, cols);
    }

    protected abstract Shell doOpenShell(String shellId, Terminal terminal, List<String> shellArgs);
    
    public abstract void await();

    public abstract String getPortHost();

    public Map<Integer, Integer> getPortMappings() {
        return Collections.emptyMap();
    }

    @Nullable
    protected String getTailscaleIp() {
        return null;
    }

    public Map<Integer, String> getPortUrls() {
        var tailscaleIp = getTailscaleIp();
        var host = tailscaleIp != null ? tailscaleIp : getPortHost();
        if (host.contains(":"))
            host = "[" + host + "]";

        var urls = new LinkedHashMap<Integer, String>();
        for (var entry : getPortMappings().entrySet()) {
            var port = tailscaleIp != null ? entry.getKey() : entry.getValue();
            urls.put(entry.getKey(), "http://" + host + ":" + port);
        }
        return urls;
    }

}
