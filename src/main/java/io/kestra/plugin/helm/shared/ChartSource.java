package io.kestra.plugin.helm.shared;

import java.nio.file.Path;
import java.util.stream.Stream;

import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContext;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.extern.jackson.Jacksonized;

@Builder
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Jacksonized
@ToString
@Schema(
    title = "Where the chart comes from",
    description = "Either `repository` + `name` or `path` must be set, but not both. An OCI registry is a `repository` starting with `oci://`. To deploy a chart held in Git, clone it with `io.kestra.plugin.git.Clone` inside a `WorkingDirectory` and point `path` at the checkout."
)
public class ChartSource {
    @ToString.Exclude
    @Schema(
        title = "Helm repository URL or OCI registry",
        description = "A Helm repository (`https://charts.bitnami.com/bitnami`) or an OCI registry (`oci://registry.example.com/charts`). Requires `name`."
    )
    @PluginProperty(group = "source")
    private Property<String> repository;

    @Schema(
        title = "Chart name",
        description = "Name of the chart within `repository`, e.g. `nginx`."
    )
    @PluginProperty(group = "source")
    private Property<String> name;

    @Schema(
        title = "Chart version",
        description = "Exact chart version to use, e.g. `15.4.2`. Defaults to the latest version the repository offers."
    )
    @PluginProperty(group = "source")
    private Property<String> version;

    @Schema(
        title = "Path to a local chart",
        description = "Path to an unpacked chart directory or a packaged `.tgz`, relative to the task's working directory. Use this with `WorkingDirectory` to deploy a chart produced by an earlier task."
    )
    @PluginProperty(group = "source")
    private Property<String> path;

    public ResolvedChart resolve(RunContext runContext) throws Exception {
        var rRepository = runContext.render(this.repository).as(String.class).filter(value -> !trimmedLikeHelm(value).isEmpty()).orElse(null);
        var rName = runContext.render(this.name).as(String.class).orElse(null);
        var rVersion = runContext.render(this.version).as(String.class).orElse(null);
        var rPath = runContext.render(this.path).as(String.class).orElse(null);

        long set = Stream.of(rRepository != null || rName != null, rPath != null)
            .filter(Boolean::booleanValue)
            .count();

        if (set == 0) {
            throw new IllegalArgumentException("A chart source is required: set either `repository` + `name`, or `path`.");
        }
        if (set > 1) {
            throw new IllegalArgumentException("Only one chart source may be set, but both `repository`/`name` and `path` were provided.");
        }

        if (rPath != null) {
            if (!insideWorkingDirectory(trimmedLikeHelm(rPath))) {
                throw new IllegalArgumentException("The chart `path` must be a path inside the working directory, such as `chart`, not absolute and with no `..` leading out of it.");
            }
            return new ResolvedChart(rPath, null, rVersion, rPath);
        }

        if (rName == null) {
            throw new IllegalArgumentException("`name` is required when `repository` is set.");
        }

        if (rRepository == null) {
            // With no repository Helm reads the name as a local path too, so it follows the `path` rule.
            if (!insideWorkingDirectory(trimmedLikeHelm(rName))) {
                throw new IllegalArgumentException("The chart `name` given without a `repository` must not be an absolute path or lead out of the working directory, such as `../chart`.");
            }
            return new ResolvedChart(rName, null, rVersion, rName + (rVersion == null ? "" : ":" + rVersion));
        }

        // `reference` is shown in outputs and logs, so it never holds the repository's user-info; `ref` and `repository` go to Helm as given.
        String shown = "%s/%s%s".formatted(KubeConfigService.withoutUserInfo(rRepository).replaceAll("/$", ""), rName, rVersion == null ? "" : ":%s".formatted(rVersion));

        if (rRepository.startsWith("oci://")) {
            return new ResolvedChart("%s/%s".formatted(rRepository.replaceAll("/$", ""), rName), null, rVersion, shown);
        }

        return new ResolvedChart(rName, rRepository, rVersion, shown);
    }

    /**
     * The text without the white space Go's {@code strings.TrimSpace} removes, which Helm applies to a chart before it looks for a
     * local file: Java's {@code strip} leaves the no-break space and U+0085 that Go removes.
     */
    private static String trimmedLikeHelm(String text) {
        var start = 0;
        var end = text.length();
        while (start < end && isGoSpace(text.charAt(start))) {
            start++;
        }
        while (end > start && isGoSpace(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(start, end);
    }

    private static boolean isGoSpace(char c) {
        return Character.isWhitespace(c) || c == '\u0085' || c == '\u00a0' || Character.isSpaceChar(c);
    }

    /**
     * Whether a path stays inside the working directory once normalized: not absolute and not starting with {@code ..}.
     * Reads the text only, so it follows no symbolic link and needs no file to exist.
     */
    static boolean insideWorkingDirectory(String path) {
        var normalized = Path.of(path).normalize();
        return !normalized.isAbsolute() && !normalized.startsWith("..");
    }

    public record ResolvedChart(String ref, String repository, String version, String reference) {
        // `ref` and `repository` can hold a URL's user-info, so the generated toString would print a password.
        @Override
        public String toString() {
            return "ResolvedChart[reference=%s, repository=%s]".formatted(reference, repository != null);
        }
    }
}
