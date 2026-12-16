package io.kestra.plugin.helm.shared;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ManifestServiceTest {
    private static final String MANIFEST = """
        apiVersion: apps/v1
        kind: Deployment
        metadata:
          name: api
          annotations:
            helm.sh/hook: post-install
            team: web
            replicas: 3
        ---
        apiVersion: rbac.authorization.k8s.io/v1
        kind: ClusterRole
        metadata:
          name: reader
          namespace: ignored
        ---
        apiVersion: apiextensions.k8s.io/v1
        kind: CustomResourceDefinition
        metadata:
          name: widgets.example.com
        ---
        apiVersion: v1
        kind: Service
        metadata:
          name: api
          namespace: other
        ---
        ---
        # only a comment
        ---
        apiVersion: v1
        metadata:
          name: no-kind
        ---
        apiVersion: v1
        kind: Service
        metadata:
          labels:
            a: b
        ---
        kind: Service
        metadata:
          name: no-api-version
        ---
        just-text
        ---
        apiVersion: v1
        kind: List
        metadata:
          name: bundle
        items:
          - apiVersion: v1
            kind: ConfigMap
            metadata:
              name: settings
              namespace: other
          - apiVersion: rbac.authorization.k8s.io/v1
            kind: ClusterRole
            metadata:
              name: viewer
          - apiVersion: v1
            kind: List
            items:
              - apiVersion: v1
                kind: Secret
                metadata:
                  name: token
        ---
        apiVersion: v1
        kind: ConfigMapList
        items:
          - apiVersion: v1
            kind: ConfigMap
            metadata:
              name: flags
        ---
        apiVersion: v1
        kind: ConfigMap
        metadata:
          name: odd
        items: []
        """;

    private static final List<KubernetesObject> OBJECTS = List.of(
        new KubernetesObject("apps/v1", "Deployment", "web", "api"),
        new KubernetesObject("rbac.authorization.k8s.io/v1", "ClusterRole", null, "reader"),
        new KubernetesObject("apiextensions.k8s.io/v1", "CustomResourceDefinition", null, "widgets.example.com"),
        new KubernetesObject("v1", "Service", "other", "api"),
        new KubernetesObject("v1", "ConfigMap", "other", "settings"),
        new KubernetesObject("rbac.authorization.k8s.io/v1", "ClusterRole", null, "viewer"),
        new KubernetesObject("v1", "Secret", "web", "token"),
        new KubernetesObject("v1", "ConfigMap", "web", "flags")
    );

    @Test
    void parseKeepsCompleteDocumentsInOrder() {
        var objects = ManifestService.parse(MANIFEST, "web", ManifestService.WELL_KNOWN_CLUSTER_SCOPED);

        assertThat(objects, is(OBJECTS));
        assertThat(objects.get(1).address(), is("25.rbac.authorization.k8s.io:11.ClusterRole:1.-:6.reader"));
    }

    @Test
    void parseGivesTheReleaseNamespaceToAnyBlankOrNonTextNamespace() {
        var manifest = """
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: a
              namespace: ""
            ---
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: b
              namespace:
            ---
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: c
              namespace: "  "
            ---
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: d
              namespace: 5
            """;

        var objects = ManifestService.parse(manifest, "web", ManifestService.WELL_KNOWN_CLUSTER_SCOPED);

        assertThat(objects.stream().map(KubernetesObject::address).toList(), is(List.of(
            "4.core:9.ConfigMap:3.web:1.a", "4.core:9.ConfigMap:3.web:1.b",
            "4.core:9.ConfigMap:3.web:1.c", "4.core:9.ConfigMap:3.web:1.d"
        )));
    }

    @Test
    void parseGivesNothingForABlankManifest() {
        assertThat(ManifestService.parse(null, "web", Set.of()), is(empty()));
        assertThat(ManifestService.parse("", "web", Set.of()), is(empty()));
        assertThat(ManifestService.parse("  \n ", "web", Set.of()), is(empty()));
    }

    @Test
    void parseFailsOnYamlThatDoesNotParse() {
        var failure = assertThrows(IllegalStateException.class, () -> ManifestService.parse("kind: [unclosed", "web", Set.of()));

        assertThat(failure.getMessage(), startsWith("The rendered Helm manifest is not valid YAML"));
        assertThat(failure.getCause(), is(nullValue()));
    }

    @Test
    void parseFailureDoesNotCarryTheManifestText() {
        var manifest = "kind: Secret\nstringData:\n  password: SUPERSECRET: [\n";

        var failure = assertThrows(IllegalStateException.class, () -> ManifestService.parse(manifest, "web", Set.of()));

        assertThat(failure.getMessage(), not(containsString("SUPERSECRET")));
        assertThat(failure.getCause(), is(nullValue()));
    }

    @Test
    void parseTreatsAKindTheCallerPassesAsClusterScoped() {
        var manifest = """
            apiVersion: example.com/v1
            kind: Widget
            metadata:
              name: w
              namespace: web
            """;

        var objects = ManifestService.parse(manifest, "web", Set.of(new GroupKind("example.com", "Widget")));

        assertThat(objects.getFirst().namespace(), is((String) null));
    }

    @Test
    void parseGivesNoNamespaceToAClusterScopedKindWhateverItDeclares() {
        var manifest = """
            apiVersion: rbac.authorization.k8s.io/v1
            kind: ClusterRole
            metadata:
              name: reader
              namespace: "-"
            ---
            apiVersion: v1
            kind: Namespace
            metadata:
              name: web
              namespace: a/b
            """;

        var objects = ManifestService.parse(manifest, "web", ManifestService.WELL_KNOWN_CLUSTER_SCOPED);

        assertThat(objects, is(List.of(
            new KubernetesObject("rbac.authorization.k8s.io/v1", "ClusterRole", null, "reader"),
            new KubernetesObject("v1", "Namespace", null, "web")
        )));
    }

    @Test
    void aListDoesNotGiveItsOwnNamespaceToItsItems() {
        var manifest = """
            apiVersion: v1
            kind: List
            metadata:
              namespace: other
            items:
              - apiVersion: v1
                kind: ConfigMap
                metadata:
                  name: settings
            """;

        var objects = ManifestService.parse(manifest, "web", ManifestService.WELL_KNOWN_CLUSTER_SCOPED);

        assertThat(objects, is(List.of(new KubernetesObject("v1", "ConfigMap", "web", "settings"))));
    }

    @Test
    void anyDocumentWhoseItemsIsAnArrayGivesItsItemsAndNoObjectOfItsOwn() {
        var manifest = """
            apiVersion: v1
            kind: ConfigMapList
            items:
              - apiVersion: v1
                kind: ConfigMap
                metadata:
                  name: a
              - apiVersion: v1
                kind: ConfigMapList
                items:
                  - apiVersion: v1
                    kind: ConfigMap
                    metadata:
                      name: b
            ---
            apiVersion: example.com/v1
            kind: Widget
            metadata:
              name: w
            items:
              - apiVersion: v1
                kind: ConfigMap
                metadata:
                  name: c
            ---
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: scalar-items
            items: text
            """;

        var objects = ManifestService.parse(manifest, "web", Set.of());

        assertThat(objects, is(List.of(
            new KubernetesObject("v1", "ConfigMap", "web", "a"),
            new KubernetesObject("v1", "ConfigMap", "web", "b"),
            new KubernetesObject("v1", "ConfigMap", "web", "c"),
            new KubernetesObject("v1", "ConfigMap", "web", "scalar-items")
        )));
    }

    @Test
    void aListWithoutAnItemsArrayGivesNothing() {
        var manifest = """
            apiVersion: v1
            kind: List
            items:
              first:
                apiVersion: v1
                kind: ConfigMap
                metadata:
                  name: not-an-array
            """;

        assertThat(ManifestService.parse(manifest, "web", Set.of()), is(empty()));
    }

    @Test
    void theResultsCannotBeChangedByTheCaller() {
        var documents = ManifestService.documents(MANIFEST, "web", Set.of());

        assertThrows(UnsupportedOperationException.class, () -> documents.add(documents.getFirst()));
        assertThrows(UnsupportedOperationException.class, () -> documents.getFirst().annotations().put("a", "b"));
        assertThrows(UnsupportedOperationException.class, () -> ManifestService.clusterScoped("nodes no v1 false Node").add(new GroupKind("a", "B")));
    }

    @Test
    void parseRefusesNoClusterScopedSet() {
        var failure = assertThrows(IllegalArgumentException.class, () -> ManifestService.parse(MANIFEST, "web", null));

        assertThat(failure.getMessage(), is("The cluster-scoped kinds must not be null; pass an empty set for none."));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  ", "-", "a/b"})
    void aReleaseNamespaceThatNamesNoNamespaceIsRefused(String releaseNamespace) {
        var message = "The release namespace must be a Kubernetes namespace name, such as `web`: not blank, not `-` and with no `/`.";

        for (var manifest : new String[]{MANIFEST, ""}) {
            var parse = assertThrows(IllegalArgumentException.class,
                () -> ManifestService.parse(manifest, releaseNamespace, ManifestService.WELL_KNOWN_CLUSTER_SCOPED));
            var documents = assertThrows(IllegalArgumentException.class,
                () -> ManifestService.documents(manifest, releaseNamespace, ManifestService.WELL_KNOWN_CLUSTER_SCOPED));

            assertThat(parse.getMessage(), is(message));
            assertThat(documents.getMessage(), is(message));
        }
    }

    @Test
    void annotationsKeptPerDocument() {
        var documents = ManifestService.documents(MANIFEST, "web", ManifestService.WELL_KNOWN_CLUSTER_SCOPED);

        assertThat(documents.stream().map(ManifestService.Document::object).toList(), is(OBJECTS));
        assertThat(documents.getFirst().annotations(), is(Map.of("helm.sh/hook", "post-install", "team", "web", "replicas", "3")));
        assertThat(documents.stream().skip(1).map(ManifestService.Document::annotations).toList(), is(Collections.nCopies(7, Map.<String, String>of())));
    }

    @Test
    void anAnnotationThatIsNotTextKeepsItsTextForm() {
        var manifest = """
            apiVersion: v1
            kind: Service
            metadata:
              name: api
              annotations:
                limits: {cpu: 2}
                ports: [80, 443]
                empty: ""
            """;

        assertThat(ManifestService.documents(manifest, "web", Set.of()).getFirst().annotations(),
            is(Map.of("limits", "{\"cpu\":2}", "ports", "[80,443]", "empty", "")));
    }

    @Test
    void everyAnnotationKeyIsKeptAndANullOrEmptyValueReadsAsEmptyText() {
        var manifest = """
            apiVersion: v1
            kind: Service
            metadata:
              name: api
              annotations:
                tilde: ~
                nullWord: null
                noValue:
                emptyText: ""
                team: web
            """;

        assertThat(ManifestService.documents(manifest, "web", Set.of()).getFirst().annotations(),
            is(Map.of("tilde", "", "nullWord", "", "noValue", "", "emptyText", "", "team", "web")));
    }

    @Test
    void clusterScopedFromApiResources() throws IOException {
        var expected = Set.of(
            new GroupKind("core", "ComponentStatus"), new GroupKind("core", "Namespace"), new GroupKind("core", "Node"),
            new GroupKind("core", "PersistentVolume"),
            new GroupKind("admissionregistration.k8s.io", "MutatingWebhookConfiguration"),
            new GroupKind("admissionregistration.k8s.io", "ValidatingAdmissionPolicy"),
            new GroupKind("admissionregistration.k8s.io", "ValidatingAdmissionPolicyBinding"),
            new GroupKind("admissionregistration.k8s.io", "ValidatingWebhookConfiguration"),
            new GroupKind("apiextensions.k8s.io", "CustomResourceDefinition"),
            new GroupKind("apiregistration.k8s.io", "APIService"),
            new GroupKind("authentication.k8s.io", "SelfSubjectReview"), new GroupKind("authentication.k8s.io", "TokenReview"),
            new GroupKind("authorization.k8s.io", "SelfSubjectAccessReview"),
            new GroupKind("authorization.k8s.io", "SelfSubjectRulesReview"),
            new GroupKind("authorization.k8s.io", "SubjectAccessReview"),
            new GroupKind("certificates.k8s.io", "CertificateSigningRequest"),
            new GroupKind("flowcontrol.apiserver.k8s.io", "FlowSchema"),
            new GroupKind("flowcontrol.apiserver.k8s.io", "PriorityLevelConfiguration"),
            new GroupKind("networking.k8s.io", "IngressClass"), new GroupKind("networking.k8s.io", "IPAddress"),
            new GroupKind("networking.k8s.io", "ServiceCIDR"),
            new GroupKind("node.k8s.io", "RuntimeClass"),
            new GroupKind("rbac.authorization.k8s.io", "ClusterRoleBinding"), new GroupKind("rbac.authorization.k8s.io", "ClusterRole"),
            new GroupKind("resource.k8s.io", "DeviceClass"), new GroupKind("resource.k8s.io", "ResourceSlice"),
            new GroupKind("scheduling.k8s.io", "PriorityClass"),
            new GroupKind("storage.k8s.io", "CSIDriver"), new GroupKind("storage.k8s.io", "CSINode"),
            new GroupKind("storage.k8s.io", "StorageClass"), new GroupKind("storage.k8s.io", "VolumeAttachment"),
            new GroupKind("storage.k8s.io", "VolumeAttributesClass")
        );

        assertThat(expected.size(), is(32));
        assertThat(ManifestService.clusterScoped(apiResources()), is(expected));
        assertThat(ManifestService.clusterScoped("  \n"), is(empty()));
        assertThat(ManifestService.clusterScoped(null), is(empty()));
        assertThat(ManifestService.clusterScoped("nodes v1 false"), is(empty()));
        assertThat(ManifestService.clusterScoped("too short"), is(empty()));
    }

    @Test
    void wellKnownMatchesApiResources() throws IOException {
        // Kinds a chart never stores: the five review kinds (create-only requests) and the one with no `create` verb in `-o wide`.
        var neverCreated = Set.of("ComponentStatus", "SelfSubjectReview", "TokenReview",
            "SelfSubjectAccessReview", "SelfSubjectRulesReview", "SubjectAccessReview");

        var fromCluster = ManifestService.clusterScoped(apiResources()).stream()
            .filter(groupKind -> !neverCreated.contains(groupKind.kind()))
            .collect(Collectors.toSet());

        assertThat(ManifestService.WELL_KNOWN_CLUSTER_SCOPED.size(), is(26));
        assertThat(ManifestService.WELL_KNOWN_CLUSTER_SCOPED, containsInAnyOrder(fromCluster.toArray()));
    }

    private static String apiResources() throws IOException {
        try (var stream = ManifestServiceTest.class.getResourceAsStream("/api-resources-cluster-scoped.txt")) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
