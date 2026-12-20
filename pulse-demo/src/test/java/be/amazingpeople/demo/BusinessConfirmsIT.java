package be.amazingpeople.demo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.TestInstance;

/**
 * F-30: a probe on pulse's connection and a business message on another connection have no defined
 * order. Experiments that need "probe behind business messages" rely on charge() returning only
 * once the broker holds the messages. With no consumer running, the queue must show them at once.
 *
 * <p>F-33: invoice-flow sends in-band probes through invoices.q, so with the periodic heartbeat on
 * a probe could land between the two counts (CI saw 2 instead of 1). The periodic heartbeat is off
 * here; the startup check only uses the pulse.local.* queues, so invoices.q holds only the test's
 * own invoices.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BusinessConfirmsIT {
  DemoCluster cluster;

  @BeforeAll
  void start() {
    cluster = new DemoCluster().withArgs("--pulse.schedule.enabled=false");
    cluster.start("payments"); // no shipping: nobody consumes invoices.q
  }

  @AfterAll
  void stop() {
    if (cluster != null) {
      cluster.close();
    }
  }

  @RepeatedTest(20)
  void chargeReturnsOnlyOnceTheBrokerHoldsTheInvoice() {
    String q = cluster.endpoint("invoices.q");
    long before = cluster.management().queueInfo(q).messageCount();
    cluster.bean("payments", Business.Payments.class).charge("o");
    assertThat(cluster.management().queueInfo(q).messageCount()).isEqualTo(before + 1);
  }
}
