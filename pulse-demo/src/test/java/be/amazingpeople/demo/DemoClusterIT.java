package be.amazingpeople.demo;

import static be.amazingpeople.demo.DemoCluster.INVOICE_FLOW;
import static be.amazingpeople.demo.DemoCluster.ORDER_FLOW;
import static org.assertj.core.api.Assertions.assertThat;

import be.amazingpeople.core.api.Depth;
import be.amazingpeople.core.api.Status;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/** SPEC acceptance scenario 1 and FR-2/3/5 on three real Spring Boot services and RabbitMQ 4. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DemoClusterIT {
  DemoCluster cluster;

  @BeforeAll
  void start() {
    cluster = new DemoCluster();
    cluster.start("shipping");
    cluster.start("payments");
    cluster.start("orders");
  }

  @AfterAll
  void stop() {
    if (cluster != null) {
      cluster.close();
    }
  }

  @Test
  void everyServicePassedItsStartupCheck() {
    for (String s : cluster.services.keySet()) {
      assertThat(cluster.pulse(s).check(Depth.LOCAL).status()).as(s).isEqualTo(Status.UP);
    }
  }

  @Test
  void routesAreUpOnDemandAndBusinessCodeNeverSeesAProbe() {
    assertThat(cluster.check("orders", ORDER_FLOW).status()).isEqualTo(Status.UP);
    assertThat(cluster.check("payments", INVOICE_FLOW).status()).isEqualTo(Status.UP);

    cluster.bean("orders", Business.Orders.class).place("order-1");
    Business.Shipping shipping = cluster.bean("shipping", Business.Shipping.class);
    DemoCluster.await(() -> shipping.shipped().contains("order-1")
        && shipping.invoiced().contains("order-1"), Duration.ofSeconds(10));
    assertThat(shipping.shipped()).contains("order-1");
    assertThat(shipping.invoiced()).contains("order-1");

    for (int i = 0; i < 3; i++) { // more probes through the in-band lanes
      cluster.check("orders", ORDER_FLOW);
      cluster.check("payments", INVOICE_FLOW);
    }
    for (String s : cluster.services.keySet()) {
      assertThat(cluster.bean(s, GroundTruth.class).probesSeenByBusiness()).as(s).isZero();
    }
  }

  @Test
  void theSchedulerKeepsVerdictsFresh() {
    assertThat(cluster.awaitStatus("orders", ORDER_FLOW, Status.UP, Duration.ofSeconds(10))
        .status()).isEqualTo(Status.UP);
  }

  @Test
  void actuatorEndpointsAndHealthGroups() {
    var post = cluster.http("orders", "POST", "/actuator/pulse");
    assertThat(post.statusCode()).isEqualTo(200);
    assertThat(post.body()).contains("\"route\":\"order-flow\"").contains("\"status\":\"UP\"");

    var one = cluster.http("payments", "POST", "/actuator/pulse/invoice-flow");
    assertThat(one.body()).contains("\"status\":\"UP\"");

    var group = cluster.http("orders", "GET", "/actuator/health/heartbeat");
    assertThat(group.statusCode()).isEqualTo(200);
    assertThat(group.body()).contains("order-flow");

    var topology = cluster.http("orders", "GET", "/actuator/pulsetopology/mermaid");
    assertThat(topology.statusCode()).isEqualTo(200);
    assertThat(topology.body()).startsWith("flowchart LR").contains("order-flow #0");

    // supply chain: every service can say exactly what it is made of (CycloneDX)
    var sbom = cluster.http("orders", "GET", "/actuator/sbom/application");
    assertThat(sbom.statusCode()).isEqualTo(200);
    assertThat(sbom.body()).contains("\"bomFormat\"").contains("CycloneDX").contains("amqp-client");

    // ADR-0005: liveness never depends on downstream health
    var liveness = cluster.http("orders", "GET", "/actuator/health/liveness");
    assertThat(liveness.body()).doesNotContain("order-flow");
  }
}
