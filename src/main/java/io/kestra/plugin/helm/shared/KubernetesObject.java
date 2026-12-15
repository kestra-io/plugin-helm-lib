package io.kestra.plugin.helm.shared;

import java.util.Arrays;
import java.util.regex.Pattern;

/**
 * One Kubernetes object, named the way its asset is: type {@code apps/v1/Deployment}, address
 * {@code 4.apps:10.Deployment:3.web:3.api}, each part prefixed by its length so a {@code :} in a value is safe,
 * {@code core} as the group of {@code v1} objects and {@code -} as the namespace of cluster-scoped ones. The address
 * leaves the version out, so an object keeps its id when its apiVersion moves; {@link #parse} reads it back as a
 * {@link Key}.
 */
public record KubernetesObject(String apiVersion, String kind, String namespace, String name) {
    private static final String CLUSTER_SCOPED = "-";
    private static final int PARTS = 4;
    private static final Pattern CANONICAL_LENGTH = Pattern.compile("[1-9][0-9]*");

    public KubernetesObject {
        if (!isApiVersion(apiVersion)) {
            throw new IllegalArgumentException("The apiVersion '%s' must be one or two non-empty segments separated by '/', such as 'v1' or 'apps/v1'.".formatted(apiVersion));
        }
        checkKindAndName(kind, name);
        namespace = checkedNamespace(namespace);
    }

    /**
     * What an address holds: the object without its version.
     */
    public record Key(String group, String kind, String namespace, String name) {
        public Key {
            if (isBlank(group) || group.contains("/")) {
                throw new IllegalArgumentException("The group '%s' must not be blank and must hold no '/', such as 'apps' or 'core'.".formatted(group));
            }
            checkKindAndName(kind, name);
            namespace = checkedNamespace(namespace);
        }

        public String module() {
            return namespace;
        }

        public String displayName() {
            return KubernetesObject.displayName(kind, namespace, name);
        }
    }

    /**
     * Reads back an address {@link #address()} produced; only that exact form is accepted.
     *
     * @throws IllegalArgumentException when the address is not one
     */
    public static Key parse(String address) {
        var parts = readParts(address);
        if (parts[2].isBlank()) {
            throw malformed(address);
        }
        try {
            return new Key(parts[0], parts[1], CLUSTER_SCOPED.equals(parts[2]) ? null : parts[2], parts[3]);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("The address '%s' is not a Kubernetes object address: %s".formatted(address, e.getMessage()), e);
        }
    }

    /**
     * The one check that a value names a namespace, shared by both plugins so they refuse the same values.
     *
     * @param role the caller's name for the value, in the message
     * @param value the namespace to check
     * @return {@code value}, unchanged
     * @throws IllegalArgumentException when the value is null, blank, {@code -} or holds {@code /}
     */
    public static String requireNamespaceName(String role, String value) {
        if (isBlank(value) || namesNoNamespace(value)) {
            throw new IllegalArgumentException("The %s must be a Kubernetes namespace name, such as `web`: not blank, not `-` and with no `/`.".formatted(role));
        }
        return value;
    }

    public String group() {
        var slash = apiVersion.indexOf('/');
        return slash < 0 ? "core" : apiVersion.substring(0, slash);
    }

    public String type() {
        return "%s/%s".formatted(apiVersion, kind);
    }

    public String address() {
        return String.join(":", lengthPrefixed(group()), lengthPrefixed(kind), lengthPrefixed(namespace == null ? CLUSTER_SCOPED : namespace), lengthPrefixed(name));
    }

    public Key key() {
        return new Key(group(), kind, namespace, name);
    }

    public String module() {
        return namespace;
    }

    public String displayName() {
        return displayName(kind, namespace, name);
    }

    private static String[] readParts(String address) {
        if (address == null) {
            throw malformed(address);
        }
        var parts = new String[PARTS];
        var position = 0;
        for (var i = 0; i < PARTS; i++) {
            var dot = address.indexOf('.', position);
            if (dot < 0) {
                throw malformed(address);
            }
            var length = canonicalLength(address.substring(position, dot));
            if (length < 0 || length > address.length() - dot - 1) {
                throw malformed(address);
            }
            var end = dot + 1 + length;
            parts[i] = address.substring(dot + 1, end);
            var last = i == PARTS - 1;
            if (last ? end != address.length() : end >= address.length() || address.charAt(end) != ':') {
                throw malformed(address);
            }
            position = end + 1;
        }
        return parts;
    }

    private static int canonicalLength(String digits) {
        if (!CANONICAL_LENGTH.matcher(digits).matches()) {
            return -1;
        }
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static IllegalArgumentException malformed(String address) {
        return new IllegalArgumentException("The address '%s' is not a Kubernetes object address, such as '4.apps:10.Deployment:3.web:3.api'.".formatted(address));
    }

    private static String lengthPrefixed(String value) {
        return "%d.%s".formatted(value.length(), value);
    }

    private static String displayName(String kind, String namespace, String name) {
        return namespace == null ? "%s %s".formatted(kind, name) : "%s %s/%s".formatted(kind, namespace, name);
    }

    private static void checkKindAndName(String kind, String name) {
        if (isBlank(kind) || kind.contains("/")) {
            throw new IllegalArgumentException("The kind '%s' must not be blank and must hold no '/', such as 'Deployment'.".formatted(kind));
        }
        if (isBlank(name) || name.contains("/")) {
            throw new IllegalArgumentException("The name '%s' must not be blank and must hold no '/', as Kubernetes object names never do.".formatted(name));
        }
    }

    private static String checkedNamespace(String namespace) {
        if (isBlank(namespace)) {
            return null;
        }
        if (namesNoNamespace(namespace)) {
            throw new IllegalArgumentException("The namespace '%s' must hold no '/' and must not be '-', which marks a cluster-scoped object; use 'web', for example.".formatted(namespace));
        }
        return namespace;
    }

    private static boolean namesNoNamespace(String value) {
        return value.contains("/") || CLUSTER_SCOPED.equals(value);
    }

    private static boolean isApiVersion(String value) {
        if (isBlank(value)) {
            return false;
        }
        var segments = value.split("/", -1);
        return segments.length <= 2 && Arrays.stream(segments).noneMatch(String::isBlank);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
