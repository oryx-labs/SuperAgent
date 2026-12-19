package com.superagent.worker.hub;

import com.superagent.core.worker.Worker;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** A worker node of the cluster is trusted by the deployment's cluster secret, with no registration token. */
class ClusterWorkerTest {

    @Test
    void theClusterSecretTrustsAWorkerNodeAndNothingElse() {
        InMemoryWorkerStore store = new InMemoryWorkerStore();
        try (WorkerRegistry registry = new WorkerRegistry()) {
            WorkerService service = new WorkerService(store, registry);
            assertThat(service.authenticate("cluster:w1:s3cret")).as("no cluster secret configured").isEmpty();

            service.clusterSecret("s3cret");
            var caller = service.authenticate("cluster:w1:s3cret");
            assertThat(caller).get().satisfies(c -> {
                assertThat(c.registering()).isFalse();
                assertThat(c.known().id()).isEqualTo("node-w1");
                assertThat(c.known().kind()).isEqualTo(Worker.Kind.SHARED);
            });
            // The same node again is the same record; another node is its own.
            assertThat(service.authenticate("cluster:w1:s3cret")).map(c -> c.known().id()).contains("node-w1");
            assertThat(service.authenticate("cluster:w2:s3cret")).map(c -> c.known().id()).contains("node-w2");
            assertThat(store.list()).hasSize(2);

            assertThat(service.authenticate("cluster:w1:wrong")).isEmpty();
            assertThat(service.authenticate("cluster:w1:")).isEmpty();
            assertThat(service.authenticate("cluster::s3cret")).isEmpty();
            assertThat(service.authenticate("cluster:../x:s3cret")).as("a node id is a plain name").isEmpty();

            store.setState("node-w1", Worker.State.REVOKED);
            assertThat(service.authenticate("cluster:w1:s3cret")).as("revoked on the Workers page").isEmpty();
        }
    }

    @Test
    void eachRouterWorkerNodeHasAnEmbeddedWorkerOfItsOwn() {
        assertThat(WorkerService.embeddedIdFor(null)).isEqualTo(WorkerService.EMBEDDED);
        assertThat(WorkerService.embeddedIdFor(" ")).isEqualTo(WorkerService.EMBEDDED);
        assertThat(WorkerService.embeddedIdFor("r1")).isEqualTo("embedded-r1");
        assertThat(WorkerService.embeddedName("embedded")).isEqualTo("内置 Worker");
        assertThat(WorkerService.embeddedName("embedded-r1")).isEqualTo("内置 Worker（r1）");
    }
}
