# plugin-helm-lib

## What

- Shared library for the Kestra Helm plugins: `plugin-helm` (OSS) and `plugin-ee-helm` (EE).
- Holds the code both plugins use under `io.kestra.plugin.helm.shared`: the Kubernetes object address, the manifest
  parser, the chart source, the Helm command arguments and the cluster access.
- Published as a plain `java-library` jar, `io.kestra.plugin:plugin-helm-lib`. `plugin-kubernetes-lib` is exposed as `api`,
  so consumers inherit the Kubernetes `Connection` and the fabric8 client transitively.

## Why

- The asset id convention and the Helm command-line handling live in one place instead of two.
- One place to patch shared behavior.

## How

### Architecture

Single Gradle module. No task, trigger or plugin is registered here (`LibraryJarTest` checks it), only classes the two
plugin repos call.

Source under `io.kestra.plugin.helm.shared`:

- `KubernetesObject`, `GroupKind`: an object's type and its asset address, `4.apps:10.Deployment:3.web:3.api`. The address
  leaves the API version out, so an object keeps its id when its apiVersion moves.
- `ManifestService`: the objects of a rendered manifest (`parse`, `documents` with their annotations) and the cluster-scoped
  kinds, a built-in list (`WELL_KNOWN_CLUSTER_SCOPED`) or read from `kubectl api-resources` (`clusterScoped`).
- `ChartSource`: the `chart` property model (repository, OCI registry, name, version, path) and its `resolve`.
- `HelmArguments`: the chart and values arguments of a command line. The text is constant and names environment
  variables (`KESTRA_HELM_CHART`, `KESTRA_HELM_REPO`, `KESTRA_HELM_VERSION`, `KESTRA_HELM_VALUES_<i>`); the values travel in
  `env()`. A caller adds `env()` to the command's environment and never puts a user value in the command text. A value
  holding a Pebble opening delimiter (`{{`, `{%`, `{#`) is refused, because the task runner renders the environment again.
- `KubeConfigService`: the kubeconfig a Helm command reads, from a raw kubeconfig or a `connection`.

### Key Plugin Classes

- `io.kestra.plugin.helm.shared.KubernetesObject`: one object's apiVersion, kind, namespace and name; its type and its asset address.
- `io.kestra.plugin.helm.shared.GroupKind`: a kind with its API group, to tell cluster-scoped kinds apart.
- `io.kestra.plugin.helm.shared.ManifestService`: the objects of a rendered manifest and the cluster-scoped kinds.
- `io.kestra.plugin.helm.shared.ChartSource`: the `chart` property model and its resolution to a chart reference.
- `io.kestra.plugin.helm.shared.HelmArguments`: the chart and values arguments of a Helm command line, with their values as environment variables.
- `io.kestra.plugin.helm.shared.KubeConfigService`: the kubeconfig a Helm command reads, from a raw kubeconfig or a `connection`.

### Project Structure

```
src/main/java/io/kestra/plugin/helm/shared/   the six classes above
src/test/java/io/kestra/plugin/helm/shared/   `<Class>Test` per class (KubeConfigServiceResolveTest for `resolve`; GroupKind through ManifestServiceTest), plus LibraryJarTest
src/test/resources/api-resources-cluster-scoped.txt   `kubectl api-resources --namespaced=false --no-headers` on kind (Kubernetes v1.35.0)
```

### Important Commands

- `./gradlew build javadoc` runs the tests and the javadoc check (`build` alone does not run `javadoc`).

## Local rules

- Only code both plugins use belongs here. Release models, task bases, asset id building and default images stay in
  each plugin.
- Keep the shared surface minimal. If only one repo needs a class, it does not belong here.
- `kestraVersion` here must equal the OLDEST core supported by either consumer (currently 1.3.48, `plugin-helm`). Core is
  `compileOnly`, so compiling against the minimum guarantees the lib never calls a core API an older server lacks. Do not
  bump it past a consumer's pin. Java 21 in every workflow.
- A consumer depends on a released version, never a `-SNAPSHOT`.
- The cluster-scoped list is checked against `kubectl api-resources` recorded on kind, Kubernetes v1.35.0 (`src/test/resources/api-resources-cluster-scoped.txt`);
  to add a kind, record the table again, do not edit the list alone.

## References

- https://kestra.io/docs/plugin-developer-guide
- https://kestra.io/docs/plugin-developer-guide/contribution-guidelines

## Agents

This is a Kestra plugin repository (`plugin-` prefix): delegate coding tasks to the `kestra-plugins:developer` agent.
