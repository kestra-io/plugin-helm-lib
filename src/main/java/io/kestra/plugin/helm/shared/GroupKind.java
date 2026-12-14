package io.kestra.plugin.helm.shared;

public record GroupKind(String group, String kind) {
    public static GroupKind of(KubernetesObject object) {
        return new GroupKind(object.group(), object.kind());
    }
}
