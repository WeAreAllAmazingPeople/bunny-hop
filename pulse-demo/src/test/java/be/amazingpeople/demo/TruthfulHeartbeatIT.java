package be.amazingpeople.demo;

import static be.amazingpeople.demo.DemoCluster.ORDER_FLOW;
import static org.assertj.core.api.Assertions.assertThat;

import be.amazingpeople.core.api.Depth;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.api.Status;
import com.rabbitmq.client.amqp.Management;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Breaks the <b>business</b> path on a real broker and asks whether the light changes (F-41 to
 * F-43). Each test first establishes what really happened to an order; pulse is judged by that.
 */
class TruthfulHeartbeatIT {
  static final Duration HEAL = Duration.ofSeconds(30);
  DemoCluster cluster;

  @BeforeEach
  void start() {
    cluster = new DemoCluster();
    cluster.start("shipping");
    cluster.start("payments");
    cluster.start("orders");
    RouteHealth h = cluster.awaitStatus("orders", ORDER_FLOW, Status.UP, HEAL);
    assertThat(h.status()).as(h.detail()).isEqualTo(Status.UP);
  }

  @AfterEach
  void stop() {
    cluster.close();
  }

  boolean arrives(String orderId, Duration within) {
    cluster.bean("orders", Business.Orders.class).place(orderId);
    Business.Shipping shipping = cluster.bean("shipping", Business.Shipping.class);
    DemoCluster.await(() -> shipping.shipped().contains(orderId), within);
    return shipping.shipped().contains(orderId);
  }

  @Test
  void aDeadBusinessConsumerTurnsTheRouteRedAndIsNamed() {
    assertThat(arrives("before", Duration.ofSeconds(10))).isTrue();
    cluster.bean("payments", Business.PaymentListener.class).destroy();
    assertThat(arrives("after", Duration.ofSeconds(2))).isFalse();

    RouteHealth h = cluster.awaitStatus("orders", ORDER_FLOW, Status.DOWN, HEAL);
    assertThat(h.status()).as(h.detail()).isEqualTo(Status.DOWN);
    assertThat(h.detail()).contains("hop 0 (" + cluster.endpoint("payments.q") + " -> payments)");
    RouteHealth local = cluster.pulse("payments").check(Depth.LOCAL)
        .route(new RouteId("pulse.local." + cluster.endpoint("payments.q"))).orElseThrow();
    assertThat(local.detail()).contains("has no consumer");
  }

  /** The broker offers no way to inspect a binding, so UP must admit it instead of hiding it. */
  @Test
  void aMissingBusinessBindingIsNotDetectedOnTheShadowLaneAndUpSaysSo() {
    cluster.management().unbind().sourceExchange(cluster.endpoint("orders.x"))
        .destinationQueue(cluster.endpoint("payments.q")).key("order.#").unbind();
    assertThat(arrives("lost", Duration.ofSeconds(2))).isFalse();
    RouteHealth h = cluster.check("orders", ORDER_FLOW);
    assertThat(h.status()).isEqualTo(Status.UP);
    assertThat(h.detail()).contains("not proven: routing " + cluster.endpoint("orders.x") + " -> "
        + cluster.endpoint("payments.q"));
  }

  @Test
  void aBusinessQueueBoundToEverythingNeverReceivesAProbe() {
    String audit = cluster.endpoint("audit.q");
    Management management = cluster.management();
    management.queue(audit).type(Management.QueueType.QUORUM).declare();
    try {
      management.binding().sourceExchange(cluster.endpoint("orders.x")).destinationQueue(audit)
          .key("#").bind();
      for (int i = 0; i < 5; i++) {
        assertThat(cluster.check("orders", ORDER_FLOW).status()).isEqualTo(Status.UP);
        cluster.pulse("orders").check(Depth.LOCAL);
        cluster.pulse("payments").check(Depth.LOCAL);
      }
      assertThat(arrives("real", Duration.ofSeconds(10))).isTrue();
      DemoCluster.await(() -> management.queueInfo(audit).messageCount() > 0, HEAL);
      assertThat(management.queueInfo(audit).messageCount()).as("the order, no probes").isOne();
    } finally {
      management.queueDelete(audit);
    }
  }

  @Test
  void deletedProbeLanesHealWithoutRestart() {
    cluster.management().queueDelete("pulse.shadow." + cluster.endpoint("payments.q"));
    cluster.management().queueDelete("pulse.local.payments." + cluster.endpoint("payments.q"));
    RouteId local = new RouteId("pulse.local." + cluster.endpoint("payments.q"));
    // only fresh checks count: current() may still hold an UP from before the deletion
    DemoCluster.await(() -> freshlyUp("orders", ORDER_FLOW) && freshlyUp("payments", local)
        && freshlyUp("orders", ORDER_FLOW), HEAL);
    assertThat(cluster.check("orders", ORDER_FLOW).detail()).startsWith("ok in");
    assertThat(cluster.check("payments", local).detail()).startsWith("ok in");
  }

  boolean freshlyUp(String service, RouteId route) {
    return cluster.check(service, route).status() == Status.UP;
  }
}
