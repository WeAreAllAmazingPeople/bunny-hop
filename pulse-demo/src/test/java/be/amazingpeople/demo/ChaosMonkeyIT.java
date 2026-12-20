package be.amazingpeople.demo;

import static be.amazingpeople.demo.DemoCluster.INVOICE_FLOW;
import static be.amazingpeople.demo.DemoCluster.ORDER_FLOW;
import static org.assertj.core.api.Assertions.assertThat;

import de.codecentric.spring.boot.chaos.monkey.configuration.AssaultProperties;
import de.codecentric.spring.boot.chaos.monkey.configuration.ChaosMonkeySettings;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.Status;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * SPEC scenario 6 with Chaos Monkey for Spring Boot: a latency assault on shipping's business
 * service ({@code @Service InvoicePrinter}). The in-band queue lane shares the business consumer,
 * so its probes queue behind slow business messages; the stream lane is relayed by pulse's own
 * consumer and the payments hop is a shadow lane. The lanes tell different, true stories.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ChaosMonkeyIT {
  DemoCluster cluster;

  @BeforeAll
  void start() {
    cluster = new DemoCluster();
    cluster.start("shipping", "chaos-monkey").getEnvironment();
    cluster.start("payments");
    cluster.start("orders");
  }

  @AfterAll
  void stop() {
    if (cluster != null) {
      cluster.close();
    }
  }

  AssaultProperties assaults(boolean on) {
    ChaosMonkeySettings settings = cluster.bean("shipping", ChaosMonkeySettings.class);
    AssaultProperties a = settings.getAssaultProperties();
    a.setLevel(1);
    a.setLatencyRangeStart(1500);
    a.setLatencyRangeEnd(2000);
    a.setLatencyActive(on);
    settings.getChaosMonkeyProperties().setEnabled(on);
    return a;
  }

  @Test
  void latencyAssaultOnBusinessCodeShowsUpOnTheInBandLaneOnly() {
    assertThat(cluster.check("payments", INVOICE_FLOW).status()).isEqualTo(Status.UP);
    assertThat(cluster.check("orders", ORDER_FLOW).status()).isEqualTo(Status.UP);

    assaults(true);
    Business.Payments payments = cluster.bean("payments", Business.Payments.class);
    for (int i = 0; i < 4; i++) {
      payments.charge("slow-" + i); // 4 invoices x ~1.75 s ahead of the next probe
    }
    RouteHealth inBand = cluster.check("payments", INVOICE_FLOW);
    RouteHealth shadowAndStream = cluster.check("orders", ORDER_FLOW);

    assertThat(inBand.status()).as(inBand.detail()).isNotEqualTo(Status.UP);
    assertThat(shadowAndStream.status()).as(shadowAndStream.detail()).isEqualTo(Status.UP);

    assaults(false);
    RouteHealth healed = cluster.awaitStatus("payments", INVOICE_FLOW, Status.UP,
        Duration.ofSeconds(30));
    assertThat(healed.status()).as(healed.detail()).isEqualTo(Status.UP);
    assertThat(cluster.bean("shipping", GroundTruth.class).probesSeenByBusiness()).isZero();
    assertThat(cluster.bean("shipping", Business.Shipping.class).invoiced())
        .contains("slow-0", "slow-3");
  }
}
