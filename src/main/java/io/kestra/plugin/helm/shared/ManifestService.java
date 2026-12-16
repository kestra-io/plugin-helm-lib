package io.kestra.plugin.helm.shared;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import io.kestra.core.serializers.JacksonMapper;

public final class ManifestService {
    // The kinds a chart can create that have no namespace; checked against `kubectl api-resources` in ManifestServiceTest.
    public static final Set<GroupKind> WELL_KNOWN_CLUSTER_SCOPED = Set.of(
        new GroupKind("core", "Namespace"), new GroupKind("core", "Node"), new GroupKind("core", "PersistentVolume"),
        new GroupKind("admissionregistration.k8s.io", "MutatingWebhookConfiguration"),
        new GroupKind("admissionregistration.k8s.io", "ValidatingAdmissionPolicy"),
        new GroupKind("admissionregistration.k8s.io", "ValidatingAdmissionPolicyBinding"),
        new GroupKind("admissionregistration.k8s.io", "ValidatingWebhookConfiguration"),
        new GroupKind("apiextensions.k8s.io", "CustomResourceDefinition"),
        new GroupKind("apiregistration.k8s.io", "APIService"),
        new GroupKind("certificates.k8s.io", "CertificateSigningRequest"),
        new GroupKind("flowcontrol.apiserver.k8s.io", "FlowSchema"),
        new GroupKind("flowcontrol.apiserver.k8s.io", "PriorityLevelConfiguration"),
        new GroupKind("networking.k8s.io", "IngressClass"), new GroupKind("networking.k8s.io", "IPAddress"),
        new GroupKind("networking.k8s.io", "ServiceCIDR"),
        new GroupKind("node.k8s.io", "RuntimeClass"),
        new GroupKind("rbac.authorization.k8s.io", "ClusterRole"), new GroupKind("rbac.authorization.k8s.io", "ClusterRoleBinding"),
        new GroupKind("resource.k8s.io", "DeviceClass"), new GroupKind("resource.k8s.io", "ResourceSlice"),
        new GroupKind("scheduling.k8s.io", "PriorityClass"),
        new GroupKind("storage.k8s.io", "CSIDriver"), new GroupKind("storage.k8s.io", "CSINode"),
        new GroupKind("storage.k8s.io", "StorageClass"), new GroupKind("storage.k8s.io", "VolumeAttachment"),
        new GroupKind("storage.k8s.io", "VolumeAttributesClass")
    );

    private ManifestService() {
    }

    public record Document(KubernetesObject object, Map<String, String> annotations) {
    }

    /**
     * @param releaseNamespace the namespace of an object that names none; refused when blank, {@code -} or holding {@code /}
     * @param clusterScoped the kinds that have no namespace, whatever {@code metadata.namespace} says
     */
    public static List<KubernetesObject> parse(String manifest, String releaseNamespace, Set<GroupKind> clusterScoped) {
        return documents(manifest, releaseNamespace, clusterScoped).stream().map(Document::object).toList();
    }

    /**
     * The objects of {@link #parse}, in the same order, with their annotations. A document that is empty, has no kind or
     * name, or that {@link KubernetesObject} refuses is skipped; a document whose {@code items} is a sequence ({@code List}, {@code ConfigMapList}, any kind) gives its items,
     * nested ones included, and no object of its own, as Helm installs them.
     *
     * @throws IllegalArgumentException when the release namespace names none, or the cluster-scoped kinds are null
     * @throws IllegalStateException when the manifest is not YAML
     */
    public static List<Document> documents(String manifest, String releaseNamespace, Set<GroupKind> clusterScoped) {
        if (clusterScoped == null) {
            throw new IllegalArgumentException("The cluster-scoped kinds must not be null; pass an empty set for none.");
        }
        KubernetesObject.requireNamespaceName("release namespace", releaseNamespace);
        if (manifest == null || manifest.isBlank()) {
            return List.of();
        }

        var documents = new ArrayList<Document>();
        try (var nodes = JacksonMapper.ofYaml().readerFor(JsonNode.class).readValues(manifest)) {
            while (nodes.hasNextValue()) {
                collect((JsonNode) nodes.nextValue(), releaseNamespace, clusterScoped, documents);
            }
        } catch (Exception e) {
            var at = e instanceof JsonProcessingException parseFailure && parseFailure.getLocation() != null
                ? " at line %d, column %d".formatted(parseFailure.getLocation().getLineNr(), parseFailure.getLocation().getColumnNr())
                : "";
            // No cause and no parser message: both quote the offending line, which can be a Secret value.
            throw new IllegalStateException("The rendered Helm manifest is not valid YAML%s; check that the chart renders valid YAML with `helm template`.".formatted(at));
        }
        return List.copyOf(documents);
    }

    /**
     * @param apiResourcesTable {@code kubectl api-resources --namespaced=false --no-headers}: the API version and the kind are
     *        the third and the last of its columns, and the short names column may be empty; null or blank gives no kind
     */
    public static Set<GroupKind> clusterScoped(String apiResourcesTable) {
        if (apiResourcesTable == null) {
            return Set.of();
        }
        var kinds = new HashSet<GroupKind>();
        for (var line : apiResourcesTable.lines().toList()) {
            var columns = line.trim().split("\\s+");
            if (columns.length >= 4) {
                var apiVersion = columns[columns.length - 3];
                var slash = apiVersion.indexOf('/');
                kinds.add(new GroupKind(slash < 0 ? "core" : apiVersion.substring(0, slash), columns[columns.length - 1]));
            }
        }
        return Set.copyOf(kinds);
    }

    private static void collect(JsonNode node, String releaseNamespace, Set<GroupKind> clusterScoped, List<Document> documents) {
        var items = node.path("items");
        if (items.isArray()) {
            items.forEach(item -> collect(item, releaseNamespace, clusterScoped, documents));
            return;
        }
        if ("List".equals(node.path("kind").asText(null))) {
            return;
        }
        toDocument(node, releaseNamespace, clusterScoped).ifPresent(documents::add);
    }

    private static Optional<Document> toDocument(JsonNode node, String releaseNamespace, Set<GroupKind> clusterScoped) {
        var metadata = node.path("metadata");
        var apiVersion = node.path("apiVersion").asText(null);
        var kind = node.path("kind").asText(null);
        var name = metadata.path("name").asText(null);
        try {
            var withoutNamespace = new KubernetesObject(apiVersion, kind, null, name);
            var object = clusterScoped.contains(GroupKind.of(withoutNamespace))
                ? withoutNamespace
                : new KubernetesObject(apiVersion, kind, namespace(metadata, releaseNamespace), name);
            return Optional.of(new Document(object, annotations(metadata.path("annotations"))));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static String namespace(JsonNode metadata, String releaseNamespace) {
        var declared = metadata.path("namespace");
        return declared.isTextual() && !declared.asText().isBlank() ? declared.asText() : releaseNamespace;
    }

    private static String text(JsonNode value) {
        if (value.isNull()) {
            return "";
        }
        return value.isValueNode() ? value.asText() : value.toString();
    }

    private static Map<String, String> annotations(JsonNode annotations) {
        var map = new LinkedHashMap<String, String>();
        annotations.fields().forEachRemaining(entry -> {
            map.put(entry.getKey(), text(entry.getValue()));
        });
        return Collections.unmodifiableMap(map);
    }
}
