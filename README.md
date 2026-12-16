<p align="center">
  <a href="https://www.kestra.io">
    <img src="https://kestra.io/banner.png"  alt="Kestra workflow orchestrator" />
  </a>
</p>

<h1 align="center" style="border-bottom: none">
    Event-Driven Declarative Orchestrator
</h1>

<div align="center">
 <a href="https://github.com/kestra-io/kestra/releases"><img src="https://img.shields.io/github/tag-pre/kestra-io/kestra.svg?color=blueviolet" alt="Last Version" /></a>
  <a href="https://github.com/kestra-io/kestra/blob/develop/LICENSE"><img src="https://img.shields.io/github/license/kestra-io/kestra?color=blueviolet" alt="License" /></a>
  <a href="https://github.com/kestra-io/kestra/stargazers"><img src="https://img.shields.io/github/stars/kestra-io/kestra?color=blueviolet&logo=github" alt="Github star" /></a> <br>
<a href="https://kestra.io"><img src="https://img.shields.io/badge/Website-kestra.io-192A4E?color=blueviolet" alt="Kestra infinitely scalable orchestration and scheduling platform"></a>
<a href="https://kestra.io/slack"><img src="https://img.shields.io/badge/Slack-Join%20Community-blueviolet?logo=slack" alt="Slack"></a>
</div>

<br />

<p align="center">
  <a href="https://twitter.com/kestra_io" style="margin: 0 10px;">
        <img src="https://kestra.io/twitter.svg" alt="twitter" width="35" height="25" /></a>
  <a href="https://www.linkedin.com/company/kestra/" style="margin: 0 10px;">
        <img src="https://kestra.io/linkedin.svg" alt="linkedin" width="35" height="25" /></a>
  <a href="https://www.youtube.com/@kestra-io" style="margin: 0 10px;">
        <img src="https://kestra.io/youtube.svg" alt="youtube" width="35" height="25" /></a>
</p>

<br />
<p align="center">
    <a href="https://go.kestra.io/video/product-overview" target="_blank">
        <img src="https://kestra.io/startvideo.png" alt="Get started in 3 minutes with Kestra" width="640px" />
    </a>
</p>
<p align="center" style="color:grey;"><i>Get started with Kestra in 3 minutes.</i></p>

# Kestra Helm Shared Library

Shared library for the Kestra Helm plugins. Holds code common to [plugin-helm](https://github.com/kestra-io/plugin-helm) (OSS) and plugin-ee-helm (EE) under `io.kestra.plugin.helm.shared`.

## What

- `KubernetesObject`, `GroupKind` — the type and the asset address of a Kubernetes object
- `ManifestService` — the objects of a rendered Helm manifest and the cluster-scoped kinds
- `ChartSource` — the `chart` property model and its resolution
- `HelmArguments` — the chart and values arguments of a Helm command line, with their values as environment variables
- `KubeConfigService` — the kubeconfig a Helm command reads

Published as a plain `java-library` jar. `plugin-kubernetes-lib` is exposed as `api`, so consumers inherit the Kubernetes connection model and client transitively.

## Why

- The asset id convention and the Helm command-line handling live in one place instead of two.
- Gives one place to patch shared behavior instead of two.

## Requirements

- Kestra 1.3.12 or newer at runtime: `HelmArguments` calls core's `PebbleUtil`, first shipped in 1.3.12. The lib is compiled against Kestra 1.3.48.

## Contributing

- Only code shared by both plugin repos belongs here. Plugin-specific tasks, triggers, and models stay in their own repo.
- `kestraVersion` must equal the oldest Kestra version either plugin supports.

## Build

```
./gradlew build
```

## Documentation
* Full documentation can be found under: [kestra.io/docs](https://kestra.io/docs)
* Documentation for developing a plugin is included in the [Plugin Developer Guide](https://kestra.io/docs/plugin-developer-guide/)


## License
Apache 2.0 © [Kestra Technologies](https://kestra.io)


## Stay up to date

We release new versions every month. Give the [main repository](https://github.com/kestra-io/kestra) a star to stay up to date with the latest releases and get notified about future updates.

![Star the repo](https://kestra.io/star.gif)
