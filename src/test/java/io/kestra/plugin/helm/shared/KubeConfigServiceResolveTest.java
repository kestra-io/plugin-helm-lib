package io.kestra.plugin.helm.shared;

import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContextFactory;
import io.kestra.plugin.kubernetes.shared.models.Connection;

import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

@KestraTest
class KubeConfigServiceResolveTest {
    private static final String KUBECONFIG = "apiVersion: v1\nkind: Config\n";

    @Inject
    private RunContextFactory runContextFactory;

    private Connection connection() {
        return Connection.builder().masterUrl(Property.ofValue("https://10.0.0.1:6443")).build();
    }

    @Test
    void aRawKubeconfigIsKeptWithItsClusterName() throws Exception {
        var access = KubeConfigService.resolve(runContextFactory.of(), null, null, Property.ofValue(KUBECONFIG), Property.ofValue("prod"));

        assertThat(access, is(new KubeConfigService.ClusterAccess(KUBECONFIG, null, "prod")));
    }

    @Test
    void aConnectionGivesItsConfigAndTheHostAsClusterName() throws Exception {
        var access = KubeConfigService.resolve(runContextFactory.of(), connection(), null, null, null);

        assertThat(access.kubeconfig(), is(nullValue()));
        assertThat(access.connectionConfig().getMasterUrl(), is("https://10.0.0.1:6443/"));
        assertThat(access.cluster(), is("10.0.0.1"));
    }

    @Test
    void aConnectionWithUserInfoGivesTheHostAloneAsClusterName() throws Exception {
        var connection = Connection.builder().masterUrl(Property.ofValue("https://ci:s3cr3t@kube.example.com:6443/base")).build();

        var access = KubeConfigService.resolve(runContextFactory.of(), connection, null, null, null);

        assertThat(access.cluster(), is("kube.example.com"));
    }

    @Test
    void theClusterPropertyWinsOverTheHostOfTheConnection() throws Exception {
        var access = KubeConfigService.resolve(runContextFactory.of(), connection(), null, null, Property.ofValue("prod"));

        assertThat(access.cluster(), is("prod"));
    }

    @Test
    void aConnectionAndAKubeconfigTogetherAreRefused() {
        var failure = assertThrows(IllegalArgumentException.class,
            () -> KubeConfigService.resolve(runContextFactory.of(), connection(), null, Property.ofValue(KUBECONFIG), null));

        assertThat(failure.getMessage(), is("Set either `connection` or `kubeconfig`, not both."));
    }

    @Test
    void neitherGivesNothing() throws Exception {
        var access = KubeConfigService.resolve(runContextFactory.of(), null, null, null, null);

        assertThat(access, is(new KubeConfigService.ClusterAccess(null, null, null)));
    }
}
