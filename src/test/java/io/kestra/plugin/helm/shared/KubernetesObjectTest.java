package io.kestra.plugin.helm.shared;

import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

// Kubernetes rules the address relies on: https://kubernetes.io/docs/concepts/overview/working-with-objects/names/, https://kubernetes.io/docs/reference/using-api/#api-groups
class KubernetesObjectTest {
    static Stream<KubernetesObject> objects() {
        return Stream.of(
            new KubernetesObject("apps/v1", "Deployment", "web", "api"),
            new KubernetesObject("networking.k8s.io/v1", "Ingress", "web", "api"),
            new KubernetesObject("apps/v1", "Deployment", "deployment", "api"),
            new KubernetesObject("v1", "ConfigMap", "kube-system", "settings.v2"),
            new KubernetesObject("v1", "ConfigMap", "web", "a:b"),
            new KubernetesObject("v1", "ConfigMap", "w:e.b", "3.web"),
            new KubernetesObject("v1", "Namespace", null, "web"),
            new KubernetesObject("apiextensions.k8s.io/v1", "CustomResourceDefinition", null, "crontabs.stable.example.com")
        );
    }

    @ParameterizedTest
    @MethodSource("objects")
    void shouldReadBackEveryAddressWhenParsed(KubernetesObject object) {
        assertThat(KubernetesObject.parse(object.address())).isEqualTo(object.key());
    }

    @Test
    void threadExamples() {
        assertThat(new KubernetesObject("apps/v1", "Deployment", "web", "api").address()).isEqualTo("4.apps:10.Deployment:3.web:3.api");
        assertThat(new KubernetesObject("v1", "Service", "web", "api").address()).isEqualTo("4.core:7.Service:3.web:3.api");
        assertThat(new KubernetesObject("networking.istio.io/v1", "Gateway", "web", "public").address())
            .isEqualTo("19.networking.istio.io:7.Gateway:3.web:6.public");
        assertThat(new KubernetesObject("gateway.networking.k8s.io/v1", "Gateway", "web", "public").address())
            .isEqualTo("25.gateway.networking.k8s.io:7.Gateway:3.web:6.public");
        assertThat(new KubernetesObject("rbac.authorization.k8s.io/v1", "ClusterRole", null, "reader").address())
            .isEqualTo("25.rbac.authorization.k8s.io:11.ClusterRole:1.-:6.reader");

        var beta = new KubernetesObject("autoscaling/v2beta2", "HorizontalPodAutoscaler", "web", "api");
        var current = new KubernetesObject("autoscaling/v2", "HorizontalPodAutoscaler", "web", "api");
        assertThat(beta.address()).isEqualTo("11.autoscaling:23.HorizontalPodAutoscaler:3.web:3.api").isEqualTo(current.address());
        assertThat(beta.type()).isEqualTo("autoscaling/v2beta2/HorizontalPodAutoscaler");
        assertThat(current.type()).isEqualTo("autoscaling/v2/HorizontalPodAutoscaler");
    }

    @Test
    void shouldNameANamespacedObjectWithItsNamespaceWhenDisplayed() {
        var deployment = new KubernetesObject("apps/v1", "Deployment", "web", "api");

        assertThat(deployment.displayName()).isEqualTo("Deployment web/api");
        assertThat(KubernetesObject.parse(deployment.address()).displayName()).isEqualTo("Deployment web/api");
    }

    @Test
    void shouldUseADashAsTheNamespaceWhenTheObjectIsClusterScoped() {
        var namespace = new KubernetesObject("v1", "Namespace", null, "web");
        var crd = new KubernetesObject("apiextensions.k8s.io/v1", "CustomResourceDefinition", null, "crontabs.stable.example.com");

        assertThat(namespace.address()).isEqualTo("4.core:9.Namespace:1.-:3.web");
        assertThat(KubernetesObject.parse(namespace.address()).displayName()).isEqualTo("Namespace web");
        assertThat(KubernetesObject.parse(crd.address()).displayName()).isEqualTo("CustomResourceDefinition crontabs.stable.example.com");
        assertThat(crd.address()).isEqualTo("20.apiextensions.k8s.io:24.CustomResourceDefinition:1.-:27.crontabs.stable.example.com");
        assertThat(namespace.module()).isNull();
        assertThat(crd.module()).isNull();
        assertThat(KubernetesObject.parse(namespace.address()).module()).isNull();
    }

    @Test
    void shouldAcceptAnyLetterCaseWhenBuilt() {
        var crd = new KubernetesObject("stable.example.com/v1", "crontab", "web", "nightly");
        var upperCaseNamespace = new KubernetesObject("apps/v1", "Deployment", "Web", "api");

        assertThat(KubernetesObject.parse(crd.address())).isEqualTo(crd.key());
        assertThat(KubernetesObject.parse(upperCaseNamespace.address())).isEqualTo(upperCaseNamespace.key());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void shouldStoreABlankNamespaceAsNullWhenBuilt(String namespace) {
        assertThat(new KubernetesObject("v1", "Namespace", namespace, "web").namespace()).isNull();
        assertThat(new KubernetesObject.Key("core", "Namespace", namespace, "web").namespace()).isNull();
    }

    static Stream<Arguments> invalidComponents() {
        return Stream.of(
            arguments(" ", "Deployment", "web", "api"),
            arguments(null, "Deployment", "web", "api"),
            arguments("apps/v1", "", "web", "api"),
            arguments("apps/v1", "Deployment", "web", " "),
            arguments("apps/v1", "Deploy/ment", "web", "api"),
            arguments("a/b/v1", "Deployment", "web", "api"),
            arguments("apps/", "Deployment", "web", "api"),
            arguments("apps/v1", "Deployment", "web", "a/pi"),
            arguments("apps/v1", "Deployment", "w/eb", "api"),
            arguments("apps/v1", "Deployment", "-", "api")
        );
    }

    @ParameterizedTest
    @MethodSource("invalidComponents")
    void shouldRefuseAComponentWhenItIsInvalid(String apiVersion, String kind, String namespace, String name) {
        assertThatThrownBy(() -> new KubernetesObject(apiVersion, kind, namespace, name))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageEndingWith(".");
    }

    static Stream<Arguments> invalidKeys() {
        return Stream.of(
            arguments(" ", "Deployment", "web", "api"),
            arguments(null, "Deployment", "web", "api"),
            arguments("a/b", "Deployment", "web", "api"),
            arguments("apps", "", "web", "api"),
            arguments("apps", "Deployment", "web", " "),
            arguments("apps", "Deploy/ment", "web", "api"),
            arguments("apps", "Deployment", "web", "a/pi"),
            arguments("apps", "Deployment", "w/eb", "api"),
            arguments("apps", "Deployment", "-", "api")
        );
    }

    @ParameterizedTest
    @MethodSource("invalidKeys")
    void shouldRefuseAKeyWhenAPartIsInvalid(String group, String kind, String namespace, String name) {
        assertThatThrownBy(() -> new KubernetesObject.Key(group, kind, namespace, name))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageEndingWith(".");
    }

    static Stream<Arguments> malformedAddresses() {
        return Stream.of(
            arguments("4.apps:10.Deployment:3.web", false),
            arguments("4.apps:10.Deployment:3.web:3.api:1.x", false),
            arguments("", false),
            arguments("apps/v1/Deployment/web/api", false),
            arguments("04.apps:10.Deployment:3.web:3.api", false),
            arguments("+4.apps:10.Deployment:3.web:3.api", false),
            arguments("-4.apps:10.Deployment:3.web:3.api", false),
            arguments("0.:10.Deployment:3.web:3.api", false),
            arguments("4.apps:10.Deployment:3.web:2147483648.api", false),
            arguments("4.apps:10.Deployment:3.web:9.api", false),
            arguments("4.apps:10.Deployment:2.web:3.api", false),
            arguments("4.apps:10.Deployment:3.web:3.api:", false),
            arguments("4apps:10.Deployment:3.web:3.api", false),
            arguments("4.appsX10.Deployment:3.web:3.api", false),
            arguments("4.apps:10.DeploymentX3.web:3.api", false),
            arguments("4.apps:10.Deployment:1. :3.api", false),
            arguments("4.apps:10.Deployment:3.   :3.api", false),
            arguments("4.apps:3.A/b:3.web:3.api", true),
            arguments("3.a/b:10.Deployment:3.web:3.api", true),
            arguments("4.apps:10.Deployment:4.w/eb:3.api", true)
        );
    }

    @ParameterizedTest
    @MethodSource("malformedAddresses")
    void shouldRefuseAnAddressWhenItIsMalformed(String address, boolean refusedByTheKey) {
        var refused = assertThatThrownBy(() -> KubernetesObject.parse(address))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("'%s'".formatted(address))
            .hasMessageEndingWith(".");
        if (refusedByTheKey) {
            refused.cause().isInstanceOf(IllegalArgumentException.class);
        } else {
            refused.hasNoCause();
        }
        assertThatThrownBy(() -> KubernetesObject.parse(address).displayName()).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldReturnTheValueWhenItIsANamespaceName() {
        assertThat(KubernetesObject.requireNamespaceName("release namespace", "web")).isEqualTo("web");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  ", "-", "a/b"})
    void shouldRefuseAValueWhenItNamesNoNamespace(String value) {
        assertThatThrownBy(() -> KubernetesObject.requireNamespaceName("`namespace` property", value))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("The `namespace` property must be a Kubernetes namespace name, such as `web`: not blank, not `-` and with no `/`.");
    }

    @Test
    void shouldRefuseANullAddressWhenParsed() {
        assertThatThrownBy(() -> KubernetesObject.parse(null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("'null'");
    }

    @Test
    void shouldWriteAsciiDigitsWhateverTheDefaultLocaleIs() {
        var previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("fa-IR"));

            var object = new KubernetesObject("apps/v1", "Deployment", "web", "api");

            assertThat(object.address()).isEqualTo("4.apps:10.Deployment:3.web:3.api");
            assertThat(KubernetesObject.parse(object.address())).isEqualTo(object.key());
        } finally {
            Locale.setDefault(previous);
        }
    }
}
