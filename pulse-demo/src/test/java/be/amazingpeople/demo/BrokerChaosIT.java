package be.amazingpeople.demo;

import static be.amazingpeople.demo.DemoCluster.INVOICE_FLOW;
import static be.amazingpeople.demo.DemoCluster.ORDER_FLOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import be.amazingpeople.core.api.Depth;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.api.Status;
import be.amazingpeople.rabbitmq.RabbitBroker;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Broker-level chaos experiments (SPEC scenarios 2, 3, NFR-4). Each experiment states a
 * hypothesis, injects a fault into the real broker, and checks that pulse tells the truth and
 * heals without restarting anything that is not broken.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BrokerChaosIT {
  static final Duration HEAL = Duration.ofSeconds(45);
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
    RabbitBroker.ctl("set_vm_memory_high_watermark", "0.6"); // never leave an alarm behind
    if (cluster != null) {
      cluster.close();
    }
  }

  @BeforeEach
  void steadyState() {
    assertUp("orders", ORDER_FLOW);
    assertUp("payments", INVOICE_FLOW);
  }

  void assertUp(String service, RouteId route) {
    RouteHealth h = cluster.awaitStatus(service, route, Status.UP, HEAL);
    if (h.status() != Status.UP) {
      h = cluster.check(service, route);
    }
    assertThat(h.status()).as(service + " " + route + ": " + h.detail()).isEqualTo(Status.UP);
  }

  /** Hypothesis: a dead consumer service is detected within two checks and localised to its hop. */
  @Test
  @Order(1)
  void aDeadServiceIsLocalisedAndItsReturnHeals() {
    cluster.stop("shipping");
    cluster.check("orders", ORDER_FLOW);
    RouteHealth h = cluster.check("orders", ORDER_FLOW);
    assertThat(h.status()).isEqualTo(Status.DOWN);
    assertThat(h.detail())
        .contains("hop 1 (" + cluster.endpoint("shipping.s") + " -> shipping)")
        .contains("last receipt: hop 0 (" + cluster.endpoint("payments.q") + " -> payments)");
    cluster.start("shipping");
  }

  /** Hypothesis: the broker dropping every connection is survived by client recovery alone. */
  @Test
  @Order(2)
  void droppedConnectionsRecoverWithoutRestart() {
    RabbitBroker.ctl("close_all_connections", "pulse chaos experiment");
    assertUp("orders", ORDER_FLOW);
    assertUp("payments", INVOICE_FLOW);
  }

  /** Hypothesis: a memory alarm (publishers blocked) turns routes non-UP; clearing it heals. */
  @Test
  @Order(3)
  void memoryAlarmBlocksPublishersAndPulseNotices() {
    try {
      RabbitBroker.ctl("set_vm_memory_high_watermark", "absolute", "1000000");
      // F-36: a blocked publish used to hang this on-demand check for good
      RouteHealth h = assertTimeoutPreemptively(
          Duration.ofSeconds(30), () -> cluster.check("orders", ORDER_FLOW));
      assertThat(h.status()).as(h.detail()).isNotEqualTo(Status.UP);
    } finally {
      RabbitBroker.ctl("set_vm_memory_high_watermark", "0.6");
    }
    assertUp("orders", ORDER_FLOW);
  }

  /**
   * Hypothesis: deleting an in-band business queue breaks the route immediately (unroutable
   * publish) and the consumer's LOCAL check names the queue. The route stays broken until the
   * business consumer is back — pulse proves the consumer, not just the queue.
   */
  @Test
  @Order(4)
  void deletedBusinessQueueIsDetectedAndNamed() {
    cluster.management().queueDelete(cluster.endpoint("invoices.q"));
    cluster.check("payments", INVOICE_FLOW);
    RouteHealth h = cluster.check("payments", INVOICE_FLOW);
    assertThat(h.status()).isEqualTo(Status.DOWN);
    assertThat(h.detail()).contains("publish to hop 0");
    RouteHealth local = cluster.pulse("shipping").check(Depth.LOCAL)
        .route(new RouteId("pulse.local." + cluster.endpoint("invoices.q"))).orElseThrow();
    assertThat(local.detail()).contains("not found");

    cluster.stop("shipping");
    cluster.start("shipping"); // re-declares the queue and re-attaches the guarded consumer
  }

  /** Hypothesis: a full broker node restart is survived by every service without restart. */
  @Test
  @Order(5)
  void brokerNodeRestartIsSurvived() {
    RabbitBroker.ctl("stop_app");
    RabbitBroker.ctl("start_app");
    RabbitBroker.ctl("await_startup");
    assertUp("orders", ORDER_FLOW);
    assertUp("payments", INVOICE_FLOW);
  }
}
