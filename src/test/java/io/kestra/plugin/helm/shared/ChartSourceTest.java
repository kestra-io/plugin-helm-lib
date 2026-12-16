package io.kestra.plugin.helm.shared;

import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContext;
import io.kestra.core.runners.RunContextFactory;

import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

@KestraTest
class ChartSourceTest {
    @Inject
    private RunContextFactory runContextFactory;

    private RunContext runContext() {
        return runContextFactory.of();
    }

    @Test
    void shouldUseALocalPathAsTheChartReference() throws Exception {
        ChartSource.ResolvedChart resolved = ChartSource.builder()
            .path(Property.ofValue("charts/hello"))
            .build()
            .resolve(runContext());

        assertThat(resolved.ref(), is("charts/hello"));
        assertThat(resolved.repository(), is(nullValue()));
        assertThat(resolved.reference(), is("charts/hello"));
    }

    @Test
    void shouldKeepRepositorySeparateFromTheChartName() throws Exception {
        // A Helm repository is passed through --repo, so the name stays the ref.
        ChartSource.ResolvedChart resolved = ChartSource.builder()
            .repository(Property.ofValue("https://helm.github.io/examples"))
            .name(Property.ofValue("hello-world"))
            .version(Property.ofValue("0.1.0"))
            .build()
            .resolve(runContext());

        assertThat(resolved.ref(), is("hello-world"));
        assertThat(resolved.repository(), is("https://helm.github.io/examples"));
        assertThat(resolved.version(), is("0.1.0"));
        assertThat(resolved.reference(), is("https://helm.github.io/examples/hello-world:0.1.0"));
    }

    @Test
    void shouldLeaveTheUserInfoOutOfTheReferenceAndKeepItWhereHelmNeedsIt() throws Exception {
        var https = resolveRepository("https://ci:s3cr3t@charts.example.com");
        assertThat(https.reference(), is("https://charts.example.com/app:1.0.0"));
        assertThat(https.ref(), is("app"));
        assertThat(https.repository(), is("https://ci:s3cr3t@charts.example.com"));

        var oci = resolveRepository("oci://ci:s3cr3t@registry.example.com/charts");
        assertThat(oci.reference(), is("oci://registry.example.com/charts/app:1.0.0"));
        assertThat(oci.ref(), is("oci://ci:s3cr3t@registry.example.com/charts/app"));

        assertThat(resolveRepository("https://ci:p@ss@charts.example.com").reference(), is("https://charts.example.com/app:1.0.0"));
    }

    @Test
    void shouldNotPrintTheRepositoryWhenTheChartSourceIsPrinted() {
        var chart = ChartSource.builder().repository(Property.ofValue("https://ci:s3cr3t@charts.example.com")).name(Property.ofValue("app")).build();

        assertThat(chart.toString(), not(containsString("s3cr3t")));
    }

    @Test
    void shouldNotPrintTheRepositoryOrTheRefWhenTheResolvedChartIsPrinted() throws Exception {
        var https = resolveRepository("https://ci:s3cr3t@charts.example.com").toString();
        var oci = resolveRepository("oci://ci:s3cr3t@registry.example.com/charts").toString();

        assertThat(https, containsString("https://charts.example.com/app:1.0.0"));
        assertThat(https, not(containsString("s3cr3t")));
        assertThat(oci, containsString("oci://registry.example.com/charts/app:1.0.0"));
        assertThat(oci, not(containsString("s3cr3t")));
        assertThat(oci, not(containsString("ci:s")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"chart", "./charts/app.tgz", "a/../chart"})
    void shouldKeepALocalPathInsideTheWorkingDirectoryAsGiven(String path) throws Exception {
        var resolved = ChartSource.builder().path(Property.ofValue(path)).build().resolve(runContext());

        assertThat(resolved.ref(), is(path));
        assertThat(resolved.reference(), is(path));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/charts/app", "../chart", "a/../../chart", ".."})
    void shouldRefuseALocalPathThatIsAbsoluteOrLeadsOutOfTheWorkingDirectory(String path) {
        var thrown = assertThrows(IllegalArgumentException.class,
            () -> ChartSource.builder().path(Property.ofValue(path)).build().resolve(runContext()));

        assertThat(thrown.getMessage(),
            is("The chart `path` must be a path inside the working directory, such as `chart`, not absolute and with no `..` leading out of it."));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/abs/chart", "../../etc/chart", ".."})
    void shouldRefuseANameWithoutARepositoryThatIsAbsoluteOrLeadsOutOfTheWorkingDirectory(String name) {
        var thrown = assertThrows(IllegalArgumentException.class,
            () -> ChartSource.builder().name(Property.ofValue(name)).build().resolve(runContext()));

        assertThat(thrown.getMessage(),
            is("The chart `name` given without a `repository` must not be an absolute path or lead out of the working directory, such as `../chart`."));
    }

    @ParameterizedTest
    @ValueSource(strings = {"nginx", "stable/nginx", "./local"})
    void shouldKeepANameWithoutARepositoryAsGivenWhenItStaysInsideTheWorkingDirectory(String name) throws Exception {
        var resolved = ChartSource.builder().name(Property.ofValue(name)).build().resolve(runContext());

        assertThat(resolved.ref(), is(name));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "\u00a0"})
    void shouldTreatAnEmptyOrBlankRepositoryAsNoRepositoryForTheNameRule(String repository) {
        var thrown = assertThrows(IllegalArgumentException.class, () -> ChartSource.builder()
            .repository(Property.ofValue(repository)).name(Property.ofValue("/etc/chart")).build().resolve(runContext()));

        assertThat(thrown.getMessage(), containsString("The chart `name` given without a `repository`"));
    }

    @Test
    void shouldSendNoRepositoryWhenItIsBlankAndTheNameIsFine() throws Exception {
        var resolved = ChartSource.builder().repository(Property.ofValue("  ")).name(Property.ofValue("nginx")).build().resolve(runContext());

        assertThat(resolved.ref(), is("nginx"));
        assertThat(resolved.repository(), is(nullValue()));
    }

    @ParameterizedTest
    @ValueSource(strings = {" /etc/chart", "\t../chart", "\u00a0../chart", " ../chart", "\u0085../chart", "a/../.. ", "a/../..\u0085"})
    void shouldReadTheTextTheWayHelmTrimsItBeforeCheckingAPath(String path) {
        var thrown = assertThrows(IllegalArgumentException.class,
            () -> ChartSource.builder().path(Property.ofValue(path)).build().resolve(runContext()));

        assertThat(thrown.getMessage(), containsString("The chart `path` must be a path inside the working directory"));
    }

    @ParameterizedTest
    @ValueSource(strings = {" /etc/chart", "\t../chart", "\u00a0../chart", " ../chart", "\u0085../chart", "a/../.. ", "a/../..\u0085"})
    void shouldReadTheTextTheWayHelmTrimsItBeforeCheckingAName(String name) {
        var thrown = assertThrows(IllegalArgumentException.class,
            () -> ChartSource.builder().name(Property.ofValue(name)).build().resolve(runContext()));

        assertThat(thrown.getMessage(), containsString("The chart `name` given without a `repository`"));
    }

    @Test
    void shouldKeepANameThatLooksLikeAPathWhenARepositoryIsSet() throws Exception {
        var resolved = ChartSource.builder()
            .repository(Property.ofValue("https://charts.example.com"))
            .name(Property.ofValue("../chart"))
            .build()
            .resolve(runContext());

        assertThat(resolved.ref(), is("../chart"));
    }

    @Test
    void shouldKeepAnAtSignThatIsNotUserInfo() throws Exception {
        assertThat(resolveRepository("https://charts.example.com?team=a@b").reference(), is("https://charts.example.com?team=a@b/app:1.0.0"));
        assertThat(resolveRepository("ci:s3cr3t@charts.example.com").reference(), is("ci:s3cr3t@charts.example.com/app:1.0.0"));
    }

    private ChartSource.ResolvedChart resolveRepository(String repository) throws Exception {
        return ChartSource.builder()
            .repository(Property.ofValue(repository))
            .name(Property.ofValue("app"))
            .version(Property.ofValue("1.0.0"))
            .build()
            .resolve(runContext());
    }

    @Test
    void shouldFoldRepositoryAndNameIntoASingleOciReference() throws Exception {
        // OCI has no --repo flag: the ref is the full registry path.
        ChartSource.ResolvedChart resolved = ChartSource.builder()
            .repository(Property.ofValue("oci://ghcr.io/stefanprodan/charts"))
            .name(Property.ofValue("podinfo"))
            .version(Property.ofValue("6.15.0"))
            .build()
            .resolve(runContext());

        assertThat(resolved.ref(), is("oci://ghcr.io/stefanprodan/charts/podinfo"));
        assertThat(resolved.repository(), is(nullValue()));
        assertThat(resolved.version(), is("6.15.0"));
    }

    @Test
    void shouldNotDoubleUpSlashesOnATrailingSlashRepository() throws Exception {
        ChartSource.ResolvedChart oci = ChartSource.builder()
            .repository(Property.ofValue("oci://ghcr.io/stefanprodan/charts/"))
            .name(Property.ofValue("podinfo"))
            .build()
            .resolve(runContext());

        ChartSource.ResolvedChart repo = ChartSource.builder()
            .repository(Property.ofValue("https://helm.github.io/examples/"))
            .name(Property.ofValue("hello-world"))
            .build()
            .resolve(runContext());

        assertThat(oci.ref(), is("oci://ghcr.io/stefanprodan/charts/podinfo"));
        assertThat(repo.reference(), is("https://helm.github.io/examples/hello-world"));
    }

    @Test
    void shouldAcceptABareChartNameForAlreadyAddedRepositories() throws Exception {
        ChartSource.ResolvedChart resolved = ChartSource.builder()
            .name(Property.ofValue("nginx"))
            .build()
            .resolve(runContext());

        assertThat(resolved.ref(), is("nginx"));
        assertThat(resolved.repository(), is(nullValue()));
    }

    @Test
    void shouldAddTheVersionToTheReferenceOfABareChartName() throws Exception {
        var resolved = ChartSource.builder()
            .name(Property.ofValue("nginx"))
            .version(Property.ofValue("1.2.3"))
            .build()
            .resolve(runContext());

        assertThat(resolved.ref(), is("nginx"));
        assertThat(resolved.version(), is("1.2.3"));
        assertThat(resolved.reference(), is("nginx:1.2.3"));
    }

    @Test
    void shouldOmitTheVersionFromTheReferenceWhenUnset() throws Exception {
        ChartSource.ResolvedChart resolved = ChartSource.builder()
            .repository(Property.ofValue("https://helm.github.io/examples"))
            .name(Property.ofValue("hello-world"))
            .build()
            .resolve(runContext());

        assertThat(resolved.version(), is(nullValue()));
        assertThat(resolved.reference(), is("https://helm.github.io/examples/hello-world"));
    }

    @Test
    void shouldRejectAChartWithNoSourceAtAll() {
        IllegalArgumentException thrown = assertThrows(
            IllegalArgumentException.class,
            () -> ChartSource.builder().build().resolve(runContext())
        );

        assertThat(thrown.getMessage(), containsString("A chart source is required"));
    }

    @Test
    void shouldRejectAmbiguousSources() {
        IllegalArgumentException thrown = assertThrows(
            IllegalArgumentException.class,
            () -> ChartSource.builder()
                .repository(Property.ofValue("https://helm.github.io/examples"))
                .name(Property.ofValue("hello-world"))
                .path(Property.ofValue("charts/hello"))
                .build()
                .resolve(runContext())
        );

        assertThat(thrown.getMessage(), containsString("Only one chart source"));
    }

    @Test
    void shouldRejectARepositoryWithoutAChartName() {
        IllegalArgumentException thrown = assertThrows(
            IllegalArgumentException.class,
            () -> ChartSource.builder()
                .repository(Property.ofValue("https://helm.github.io/examples"))
                .build()
                .resolve(runContext())
        );

        assertThat(thrown.getMessage(), containsString("`name` is required"));
    }
}
