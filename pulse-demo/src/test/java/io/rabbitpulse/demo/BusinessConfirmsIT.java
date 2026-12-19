package io.rabbitpulse.demo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.TestInstance;

/**
 * F-30: a probe on pulse's connection and a business message on another connection have no defined
 * order. Experiments that need "probe behind business messages" rely on charge() returning only
 * once the broker holds the messages. With no consumer running, the queue must show them at once.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BusinessConfirmsIT {
  DemoCluster cluster;

  @BeforeAll
  void start() {
    cluster = new DemoCluster();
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
