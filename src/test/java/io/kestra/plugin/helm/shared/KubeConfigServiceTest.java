package io.kestra.plugin.helm.shared;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.ConfigBuilder;

import io.kestra.core.serializers.JacksonMapper;

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasEntry;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KubeConfigServiceTest {
    // Config.empty() rather than a bare ConfigBuilder: fabric8 auto-configures from the ambient
    // kubeconfig, which would leak the developer's own cluster CA into these assertions.

    private static final String PEM = "-----BEGIN CERTIFICATE-----\nMIIBkTCB+w==\n-----END CERTIFICATE-----";
    private static final String BASE64 = Base64.getEncoder().encodeToString("some-cert-bytes".getBytes(StandardCharsets.UTF_8));

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cluster(Map<String, Object> kubeConfig) {
        return (Map<String, Object>) ((Map<String, Object>) ((List<Object>) kubeConfig.get("clusters")).getFirst()).get("cluster");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> user(Map<String, Object> kubeConfig) {
        return (Map<String, Object>) ((Map<String, Object>) ((List<Object>) kubeConfig.get("users")).getFirst()).get("user");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> context(Map<String, Object> kubeConfig) {
        return (Map<String, Object>) ((Map<String, Object>) ((List<Object>) kubeConfig.get("contexts")).getFirst()).get("context");
    }

    @Test
    void kubeconfigFromEachAccess() throws Exception {
        var config = new ConfigBuilder(Config.empty()).withMasterUrl("https://10.0.0.1:6443").withOauthToken("a-token").build();
        var raw = "apiVersion: v1\nkind: Config\n";

        assertThat(KubeConfigService.kubeconfig(new KubeConfigService.ClusterAccess(raw, null, null), "web"), is(raw));
        assertThat(
            KubeConfigService.kubeconfig(new KubeConfigService.ClusterAccess(null, config, "10.0.0.1"), "web"),
            is(JacksonMapper.ofJson().writeValueAsString(KubeConfigService.toKubeConfig(config, "web")))
        );
        assertThat(KubeConfigService.kubeconfig(new KubeConfigService.ClusterAccess(null, null, null), "web"), is((String) null));
        assertThat(KubeConfigService.kubeconfig(new KubeConfigService.ClusterAccess(raw, config, "10.0.0.1"), "web"), is(raw));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldKeepNumberLookingValuesAsStringsWhenTheKubeconfigIsWritten() throws Exception {
        var config = new ConfigBuilder(Config.empty()).withMasterUrl("https://10.0.0.1:6443").withUsername("1e3").withPassword("123456").build();

        var written = KubeConfigService.kubeconfig(new KubeConfigService.ClusterAccess(null, config, "10.0.0.1"), "2024");
        var read = JacksonMapper.ofYaml().readValue(written, Map.class);

        var user = (Map<String, Object>) ((Map<String, Object>) ((List<Object>) read.get("users")).getFirst()).get("user");
        var context = (Map<String, Object>) ((Map<String, Object>) ((List<Object>) read.get("contexts")).getFirst()).get("context");
        assertThat(context.get("namespace"), is("2024"));
        assertThat(user.get("password"), is("123456"));
        assertThat(user.get("username"), is("1e3"));
    }

    @Test
    void kubeconfigRefusesNoAccess() {
        var failure = assertThrows(IllegalArgumentException.class, () -> KubeConfigService.kubeconfig(null, "web"));

        assertThat(failure.getMessage(), is("The cluster access is required to build the kubeconfig; resolve it from `kubeconfig` or `connection` first."));
    }

    @Test
    void theAccessDoesNotPrintItsCredentials() {
        var config = new ConfigBuilder(Config.empty()).withMasterUrl("https://10.0.0.1:6443").withOauthToken("a-token").build();
        var printed = new KubeConfigService.ClusterAccess("token: a-secret-kubeconfig", config, "prod").toString();

        assertThat(printed, is("ClusterAccess[cluster=prod, kubeconfig=true, connection=true]"));
        assertThat(printed, not(containsString("a-secret-kubeconfig")));
        assertThat(printed, not(containsString("a-token")));
        assertThat(new KubeConfigService.ClusterAccess(null, null, null).toString(), is("ClusterAccess[cluster=null, kubeconfig=false, connection=false]"));
    }

    @Test
    void shouldRenderAUsableKubeConfigSkeleton() {
        Config config = new ConfigBuilder(Config.empty()).withMasterUrl("https://cluster.example.com:6443").build();

        Map<String, Object> kubeConfig = KubeConfigService.toKubeConfig(config, "web");

        assertThat(kubeConfig, hasEntry("apiVersion", "v1"));
        assertThat(kubeConfig, hasEntry("kind", "Config"));
        assertThat(kubeConfig, hasEntry("current-context", "kestra"));
        assertThat(cluster(kubeConfig), hasEntry("server", "https://cluster.example.com:6443/"));
        assertThat(context(kubeConfig), hasEntry("namespace", "web"));
    }

    @Test
    void shouldVerifyAgainstTheCertificateAuthorityWhenOneIsSupplied() {
        Config config = new ConfigBuilder(Config.empty())
            .withMasterUrl("https://cluster.example.com:6443")
            .withCaCertData(BASE64)
            .withTrustCerts(true)
            .build();

        Map<String, Object> cluster = cluster(KubeConfigService.toKubeConfig(config, null));

        // A CA must win over trustCerts: silently skipping verification would be a downgrade.
        assertThat(cluster, hasEntry("certificate-authority-data", BASE64));
        assertThat(cluster, not(hasKey("insecure-skip-tls-verify")));
    }

    @Test
    void shouldSkipVerificationOnlyWhenNoCertificateAuthorityIsAvailable() {
        Config config = new ConfigBuilder(Config.empty())
            .withMasterUrl("https://cluster.example.com:6443")
            .withTrustCerts(true)
            .build();

        assertThat(cluster(KubeConfigService.toKubeConfig(config, null)), hasEntry("insecure-skip-tls-verify", true));
    }

    @Test
    void shouldBase64EncodePemMaterialAndPassBase64Through() {
        Config config = new ConfigBuilder(Config.empty())
            .withMasterUrl("https://cluster.example.com:6443")
            .withCaCertData(PEM)
            .withClientCertData(BASE64)
            .build();

        Map<String, Object> kubeConfig = KubeConfigService.toKubeConfig(config, null);

        assertThat(
            cluster(kubeConfig),
            hasEntry("certificate-authority-data", Base64.getEncoder().encodeToString(PEM.getBytes(StandardCharsets.UTF_8)))
        );
        assertThat(user(kubeConfig), hasEntry("client-certificate-data", BASE64));
    }

    @Test
    void shouldStripWhitespaceFromWrappedBase64() {
        String wrapped = BASE64.substring(0, 4) + "\n  " + BASE64.substring(4);

        Config config = new ConfigBuilder(Config.empty())
            .withMasterUrl("https://cluster.example.com:6443")
            .withCaCertData(wrapped)
            .build();

        assertThat(cluster(KubeConfigService.toKubeConfig(config, null)), hasEntry("certificate-authority-data", BASE64));
    }

    @Test
    void shouldFailLoudlyOnCertificateDataThatIsNeitherPemNorBase64() {
        Config config = new ConfigBuilder(Config.empty())
            .withMasterUrl("https://cluster.example.com:6443")
            .withCaCertData("not valid base64 !!!")
            .build();

        IllegalArgumentException thrown = assertThrows(
            IllegalArgumentException.class,
            () -> KubeConfigService.toKubeConfig(config, null)
        );

        assertThat(thrown.getMessage().contains("caCertData"), is(true));
    }

    @Test
    void shouldCarryBearerTokenAndBasicCredentials() {
        Config config = new ConfigBuilder(Config.empty())
            .withMasterUrl("https://cluster.example.com:6443")
            .withOauthToken("a-token")
            .withUsername("alice")
            .withPassword("secret")
            .build();

        assertThat(user(KubeConfigService.toKubeConfig(config, null)), hasEntry("token", "a-token"));
        assertThat(user(KubeConfigService.toKubeConfig(config, null)), hasEntry("username", "alice"));
        assertThat(user(KubeConfigService.toKubeConfig(config, null)), hasEntry("password", "secret"));
    }

    @Test
    void shouldLeaveTheUserEmptyWhenNoCredentialsExist() {
        Config config = new ConfigBuilder(Config.empty()).withMasterUrl("https://cluster.example.com:6443").build();

        assertThat(user(KubeConfigService.toKubeConfig(config, null)), is(aMapWithSize(0)));
    }

    @Test
    void shouldDeriveTheClusterNameFromTheApiServerHost() {
        assertThat(
            KubeConfigService.clusterName(new ConfigBuilder(Config.empty()).withMasterUrl("https://prod-eu.k8s.example.com:6443/").build()),
            is("prod-eu.k8s.example.com")
        );
        assertThat(
            KubeConfigService.clusterName(new ConfigBuilder(Config.empty()).withMasterUrl("https://kestra-helm-control-plane:6443").build()),
            is("kestra-helm-control-plane")
        );
    }

    @Test
    void shouldLeaveTheUserInfoOutOfTheClusterName() {
        assertThat(clusterName("https://ci:s3cr3t@kube.example.com:6443/base"), is("kube.example.com"));
        assertThat(clusterName("https://ci:p@ss@kube.example.com:6443"), is("kube.example.com"));
        assertThat(clusterName("https://[::1]:6443"), is("[::1]"));
    }

    private static String clusterName(String masterUrl) {
        return KubeConfigService.clusterName(new ConfigBuilder(Config.empty()).withMasterUrl(masterUrl).build());
    }

    @Test
    void shouldCarryClientCertificateAndKeyDataAndAProviderToken() {
        var config = new ConfigBuilder(Config.empty())
            .withMasterUrl("https://cluster.example.com:6443")
            .withClientCertData(BASE64)
            .withClientKeyData(BASE64)
            .withOauthTokenProvider(() -> "provider-token")
            .build();

        var user = user(KubeConfigService.toKubeConfig(config, null));

        assertThat(user, hasEntry("client-certificate-data", BASE64));
        assertThat(user, hasEntry("client-key-data", BASE64));
        assertThat(user, hasEntry("token", "provider-token"));
    }

    @Test
    void shouldLeaveBlankCredentialsOutAndTakeTheNamespaceOfTheConfigWhenNoneIsGiven() {
        var config = new ConfigBuilder(Config.empty())
            .withMasterUrl("https://cluster.example.com:6443")
            .withOauthToken(" ")
            .withClientCertData(" ")
            .withUsername(" ")
            .withPassword(" ")
            .withNamespace("from-config")
            .build();

        var kubeConfig = KubeConfigService.toKubeConfig(config, null);

        assertThat(user(kubeConfig), is(aMapWithSize(0)));
        assertThat(context(kubeConfig), hasEntry("namespace", "from-config"));
        assertThat(context(KubeConfigService.toKubeConfig(new ConfigBuilder(Config.empty()).build(), " ")), not(hasKey("namespace")));
    }

    @Test
    void shouldAcceptAKubeconfigWithNoUsersNoClustersAndAUserWithNoCredentials() {
        assertDoesNotThrow(() -> KubeConfigService.requireInlineCredentials("apiVersion: v1\nkind: Config\n"));
        assertDoesNotThrow(() -> KubeConfigService.requireInlineCredentials("apiVersion: v1\nkind: Config\nusers:\n"));
        assertDoesNotThrow(() -> KubeConfigService.requireInlineCredentials("apiVersion: v1\nkind: Config\nclusters: null\n"));
        assertDoesNotThrow(() -> KubeConfigService.requireInlineCredentials("apiVersion: v1\nkind: Config\nusers:\n  - name: u\n"));
        assertDoesNotThrow(() -> KubeConfigService.requireInlineCredentials("apiVersion: v1\nkind: Config\nclusters:\n  - name: c\n"));
    }

    private static String kubeconfig(String clusterFields, String userFields) {
        return """
            apiVersion: v1
            kind: Config
            clusters:
              - name: c
                cluster:
                  server: https://cluster.example.com:6443
            %s
            users:
              - name: u
                user:
            %s
            contexts:
              - name: ctx
                context:
                  cluster: c
                  user: u
            current-context: ctx
            """.formatted(clusterFields.indent(6).stripTrailing(), userFields.indent(6).stripTrailing());
    }

    @Test
    void shouldAcceptInlineCredentials() {
        KubeConfigService.requireInlineCredentials(kubeconfig(
            "certificate-authority-data: " + BASE64,
            "token: a-token\nclient-certificate-data: " + BASE64 + "\nclient-key-data: " + BASE64
        ));
    }

    @Test
    void shouldRejectCredentialsThatRunACommandOrReadAFile() {
        for (String user : List.of(
            "exec:\n  apiVersion: client.authentication.k8s.io/v1\n  command: aws\n  args: [eks, get-token]",
            "auth-provider:\n  name: gcp",
            "tokenFile: /var/run/secrets/kubernetes.io/serviceaccount/token",
            "client-certificate: /etc/client.crt",
            "client-key: /etc/client.key"
        )) {
            IllegalArgumentException e = assertThrows(
                IllegalArgumentException.class,
                () -> KubeConfigService.requireInlineCredentials(kubeconfig("", user))
            );
            assertThat(e.getMessage(), containsString("users[u].user."));
        }

        IllegalArgumentException e = assertThrows(
            IllegalArgumentException.class,
            () -> KubeConfigService.requireInlineCredentials(kubeconfig("certificate-authority: /etc/ca.crt", "token: a-token"))
        );
        assertThat(e.getMessage(), containsString("clusters[c].cluster.certificate-authority"));
    }

    @Test
    void requireInlineCredentialsDoesNotCarryTheKubeconfigText() {
        var kubeconfig = "apiVersion: v1\nusers:\n- name: u\n  user:\n    token: SUPERSECRETTOKEN: [\n";

        var thrown = assertThrows(IllegalArgumentException.class, () -> KubeConfigService.requireInlineCredentials(kubeconfig));

        assertThat(thrown.getMessage(), is("The kubeconfig is not valid YAML; check its structure and indentation."));
        assertThat(thrown.getCause(), is(nullValue()));
    }
}
