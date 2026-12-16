package io.kestra.plugin.helm.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.kestra.core.utils.PebbleUtil;

/**
 * The chart and values arguments of a Helm command line: {@link #text()} only names environment variables, so no user
 * value is ever parsed by the shell, and {@link #env()} holds the values. Built only by {@link #chart} and {@link #values}.
 */
public final class HelmArguments {
    private static final String CHART = "KESTRA_HELM_CHART";
    private static final String REPOSITORY = "KESTRA_HELM_REPO";
    private static final String VERSION = "KESTRA_HELM_VERSION";
    private static final String VALUES = "KESTRA_HELM_VALUES_";

    private final String text;
    private final Map<String, String> env;

    private HelmArguments(String text, Map<String, String> env) {
        this.text = text;
        this.env = Collections.unmodifiableMap(env);
    }

    public String text() {
        return text;
    }

    /**
     * The variables {@link #text()} reads, in order, to add to the command's environment.
     */
    public Map<String, String> env() {
        return env;
    }

    public static HelmArguments chart(ChartSource.ResolvedChart chart) {
        if (chart == null || chart.ref() == null || chart.ref().isBlank()) {
            throw new IllegalArgumentException("The chart must be resolved to a reference before its Helm arguments are built.");
        }
        refusePebble("The chart", chart.ref());
        refusePebble("The chart repository", chart.repository());
        refusePebble("The chart version", chart.version());
        if (chart.ref().startsWith("-")) {
            throw new IllegalArgumentException("The chart '%s' would be read by Helm as a flag; write a local path as './<path>'.".formatted(chart.ref()));
        }

        var text = new StringBuilder("\"$%s\"".formatted(CHART));
        var env = new LinkedHashMap<String, String>();
        env.put(CHART, chart.ref());
        if (chart.repository() != null) {
            text.append(" --repo=\"$%s\"".formatted(REPOSITORY));
            env.put(REPOSITORY, chart.repository());
        }
        if (chart.version() != null) {
            text.append(" --version=\"$%s\"".formatted(VERSION));
            env.put(VERSION, chart.version());
        }
        return new HelmArguments(text.toString(), env);
    }

    /**
     * Each file's {@code --values} argument starts with a space, so the text goes right after the caller's other arguments.
     */
    public static HelmArguments values(List<String> files) {
        if (files == null) {
            throw new IllegalArgumentException("The values files must be a list, empty when there are none.");
        }

        var text = new StringBuilder();
        var env = new LinkedHashMap<String, String>();
        for (var i = 0; i < files.size(); i++) {
            var file = files.get(i);
            if (file == null || file.isBlank()) {
                throw new IllegalArgumentException("The values file at position %s must not be blank.".formatted(i));
            }
            refusePebble("The values file at position %s".formatted(i), file);
            if (!ChartSource.insideWorkingDirectory(file)) {
                throw new IllegalArgumentException("The values file at position %s must be a path inside the working directory, not absolute and with no `..` leading out of it.".formatted(i));
            }
            text.append(" --values=\"$%s%s\"".formatted(VALUES, i));
            env.put(VALUES + i, file);
        }
        return new HelmArguments(text.toString(), env);
    }

    // The task runner renders every environment value again, so a delimiter left in a rendered value would be evaluated.
    private static void refusePebble(String role, String value) {
        // Core's check has no comment opener, and a rendered "{#" comment would strip text from the value.
        if (value != null && (PebbleUtil.containsOpeningBlockDelimiter(value) || value.contains("{#"))) {
            throw new IllegalArgumentException(
                "%s cannot hold a Pebble delimiter ({{, {%% or {#), because the task runner renders its environment again; remove the delimiter from the text.".formatted(role)
            );
        }
    }
}
