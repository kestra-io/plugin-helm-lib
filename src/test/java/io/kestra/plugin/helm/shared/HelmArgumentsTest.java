package io.kestra.plugin.helm.shared;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContextFactory;

import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertThrows;

@KestraTest
class HelmArgumentsTest {
    private static final String REPOSITORY = "https://charts.example.com/a'b;$(id)";

    @Inject
    private RunContextFactory runContextFactory;

    private ChartSource.ResolvedChart resolve(ChartSource source) throws Exception {
        return source.resolve(runContextFactory.of());
    }

    @Test
    void chartCarriesEachValueInAVariable() throws Exception {
        var chart = resolve(ChartSource.builder()
            .repository(Property.ofValue(REPOSITORY))
            .name(Property.ofValue("shop"))
            .version(Property.ofValue("1.2.3"))
            .build());

        var arguments = HelmArguments.chart(chart);

        assertThat(arguments.text(), is("\"$KESTRA_HELM_CHART\" --repo=\"$KESTRA_HELM_REPO\" --version=\"$KESTRA_HELM_VERSION\""));
        assertThat(arguments.env(), is(Map.of(
            "KESTRA_HELM_CHART", "shop",
            "KESTRA_HELM_REPO", REPOSITORY,
            "KESTRA_HELM_VERSION", "1.2.3"
        )));
        assertThat(arguments.text(), not(containsString("charts.example.com")));
    }

    @Test
    void chartLeavesOutARepositoryAndAVersionNobodyGave() throws Exception {
        var arguments = HelmArguments.chart(resolve(ChartSource.builder().path(Property.ofValue("./charts/shop")).build()));

        assertThat(arguments.text(), is("\"$KESTRA_HELM_CHART\""));
        assertThat(arguments.env(), is(Map.of("KESTRA_HELM_CHART", "./charts/shop")));
    }

    @Test
    void chartPassesABlankRepositoryAndVersionAsTheyAre() {
        var arguments = HelmArguments.chart(new ChartSource.ResolvedChart("shop", "", " ", "shop"));

        assertThat(arguments.text(), is("\"$KESTRA_HELM_CHART\" --repo=\"$KESTRA_HELM_REPO\" --version=\"$KESTRA_HELM_VERSION\""));
        assertThat(arguments.env(), is(Map.of(
            "KESTRA_HELM_CHART", "shop",
            "KESTRA_HELM_REPO", "",
            "KESTRA_HELM_VERSION", " "
        )));
    }

    @Test
    void chartRefusesAReferenceThatHelmWouldReadAsAFlag() throws Exception {
        var chart = resolve(ChartSource.builder().path(Property.ofValue("--post-renderer")).build());

        var failure = assertThrows(IllegalArgumentException.class, () -> HelmArguments.chart(chart));

        assertThat(failure.getMessage(), containsString("./<path>"));
    }

    @Test
    void chartRefusesANullChart() {
        var failure = assertThrows(IllegalArgumentException.class, () -> HelmArguments.chart(null));

        assertThat(failure.getMessage(), is("The chart must be resolved to a reference before its Helm arguments are built."));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    void chartRefusesAReferenceThatIsNullOrBlank(String ref) {
        var chart = new ChartSource.ResolvedChart(ref, null, null, null);

        var failure = assertThrows(IllegalArgumentException.class, () -> HelmArguments.chart(chart));

        assertThat(failure.getMessage(), is("The chart must be resolved to a reference before its Helm arguments are built."));
    }

    @Test
    void everyInstanceComesFromChartOrValues() {
        assertThat(HelmArguments.class.getConstructors().length, is(0));
        assertThat(Arrays.stream(HelmArguments.class.getDeclaredConstructors())
            .anyMatch(constructor -> Modifier.isProtected(constructor.getModifiers())), is(false));
    }

    @Test
    void theVariablesCannotBeChangedByTheCaller() {
        var values = HelmArguments.values(List.of("base.yaml"));

        assertThrows(UnsupportedOperationException.class, () -> values.env().put("KESTRA_HELM_VALUES_1", "other.yaml"));
    }

    @Test
    void valuesCarryEachFileInAVariableInOrder() {
        var files = List.of("base.yaml", "it's prod.yaml", ".kestra-values.yaml");

        var arguments = HelmArguments.values(files);

        assertThat(arguments.text(), is(" --values=\"$KESTRA_HELM_VALUES_0\" --values=\"$KESTRA_HELM_VALUES_1\" --values=\"$KESTRA_HELM_VALUES_2\""));
        assertThat(arguments.env(), is(Map.of(
            "KESTRA_HELM_VALUES_0", "base.yaml",
            "KESTRA_HELM_VALUES_1", "it's prod.yaml",
            "KESTRA_HELM_VALUES_2", ".kestra-values.yaml"
        )));
        assertThat(arguments.text(), not(containsString("prod")));
    }

    @Test
    void valuesNameTheirVariablesWithAsciiDigitsWhateverTheDefaultLocaleIs() {
        var previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("fa-IR"));

            var arguments = HelmArguments.values(List.of("base.yaml", "prod.yaml"));

            assertThat(arguments.text(), is(" --values=\"$KESTRA_HELM_VALUES_0\" --values=\"$KESTRA_HELM_VALUES_1\""));
            assertThat(arguments.env().keySet(), is(Set.of("KESTRA_HELM_VALUES_0", "KESTRA_HELM_VALUES_1")));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void valuesGiveNothingForNoFile() {
        var arguments = HelmArguments.values(List.of());

        assertThat(arguments.text(), is(""));
        assertThat(arguments.env(), is(Map.of()));
    }

    @Test
    void valuesRefuseANullListAndABlankEntry() {
        assertThrows(IllegalArgumentException.class, () -> HelmArguments.values(null));
        assertThrows(IllegalArgumentException.class, () -> HelmArguments.values(List.of("base.yaml", " ")));
        assertThrows(IllegalArgumentException.class, () -> HelmArguments.values(Arrays.asList("base.yaml", null)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/etc/app.yaml", "../prod.yaml", "a/../../prod.yaml", ".."})
    void valuesRefuseAFileThatIsAbsoluteOrLeadsOutOfTheWorkingDirectory(String file) {
        var thrown = assertThrows(IllegalArgumentException.class, () -> HelmArguments.values(List.of("base.yaml", file)));

        assertThat(thrown.getMessage(), is("The values file at position 1 must be a path inside the working directory, not absolute and with no `..` leading out of it."));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a/../base.yaml", "./base.yaml"})
    void valuesPassAFileInsideTheWorkingDirectoryAsGiven(String file) {
        var arguments = HelmArguments.values(List.of(file));

        assertThat(arguments.env(), is(Map.of("KESTRA_HELM_VALUES_0", file)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{{ 'x' }}", "{% if true %}x{% endif %}", "{# note #}"})
    void chartRefusesAReferenceHoldingAPebbleDelimiter(String delimited) {
        var chart = new ChartSource.ResolvedChart("./charts/%s".formatted(delimited), null, null, "shop");

        var failure = assertThrows(IllegalArgumentException.class, () -> HelmArguments.chart(chart));

        assertThat(failure.getMessage(), startsWith("The chart cannot hold a Pebble delimiter"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{{ 'x' }}", "{% if true %}x{% endif %}", "{# note #}"})
    void chartRefusesARepositoryHoldingAPebbleDelimiter(String delimited) {
        var chart = new ChartSource.ResolvedChart("shop", "https://charts.example.com/%s".formatted(delimited), null, "shop");

        var failure = assertThrows(IllegalArgumentException.class, () -> HelmArguments.chart(chart));

        assertThat(failure.getMessage(), startsWith("The chart repository cannot hold a Pebble delimiter"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{{ 'x' }}", "{% if true %}x{% endif %}", "{# note #}"})
    void chartRefusesAVersionHoldingAPebbleDelimiter(String delimited) {
        var chart = new ChartSource.ResolvedChart("shop", null, "1.2.3%s".formatted(delimited), "shop");

        var failure = assertThrows(IllegalArgumentException.class, () -> HelmArguments.chart(chart));

        assertThat(failure.getMessage(), startsWith("The chart version cannot hold a Pebble delimiter"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{{ 'x' }}.yaml", "{% if true %}x{% endif %}.yaml", "{# note #}.yaml"})
    void valuesRefuseAFileHoldingAPebbleDelimiter(String delimited) {
        var failure = assertThrows(IllegalArgumentException.class, () -> HelmArguments.values(List.of("base.yaml", delimited)));

        assertThat(failure.getMessage(), startsWith("The values file at position 1 cannot hold a Pebble delimiter"));
    }
}
