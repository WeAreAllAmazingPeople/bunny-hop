package be.amazingpeople.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import be.amazingpeople.core.PulseBuilder;
import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.Lane;
import be.amazingpeople.core.api.Pulse;
import be.amazingpeople.core.api.Route;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.api.Status;
import be.amazingpeople.core.api.Topology;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class InMemoryBrokerTest {
  static final String KEY = "0123456789abcdef0123456789abcdef";
  final InMemoryBroker broker = new InMemoryBroker(42);
  final Topology topology =
      Topology.of(
          Route.named("flow").from("a")
              .to(Endpoint.queue("b.q"), "b", Lane.IN_BAND)
              .then(Endpoint.stream("c.s"), "c", Lane.IN_BAND)
              .timeout(Duration.ofMillis(500)).latencySlo(Duration.ofMillis(400)).build());

  Pulse start(String service) {
    return PulseBuilder.forService(service).topology(topology)
        .transport(broker.transport(service)).signingKey(KEY).build();
  }

  @AfterEach
  void stop() {
    broker.close();
  }

  @Test
  void deliversAsynchronouslyThroughGuardsAndStreams() {
    Pulse a = start("a");
    Pulse b = start("b");
    start("c");
    broker.businessConsumer("b.q", b.guard("b.q"));
    broker.publishBusiness("b.q", Map.of("order", "1"));

    assertThat(a.check(new RouteId("flow")).status()).isEqualTo(Status.UP);
    broker.awaitQuiet();
    assertThat(broker.businessDelivered()).isEqualTo(1);
    assertThat(broker.businessPublished()).isEqualTo(1);
    assertThat(broker.probesSeenByBusiness()).isZero();
    assertThat(broker.probeDeliveries(new RouteId("flow"), 1)).isEqualTo(1);
  }

  @Test
  void unguardedBusinessConsumersAreDetectedByTheGroundTruthCounter() {
    start("a");
    broker.businessConsumer("b.q", null); // no guard: business code sees everything
    broker.publishProbeLikeMessage("b.q");
    broker.awaitQuiet();
    assertThat(broker.probesSeenByBusiness()).isEqualTo(1);
  }

  @Test
  void closedTransportsStopConsuming() {
    Pulse a = start("a");
    Pulse b = start("b");
    broker.businessConsumer("b.q", b.guard("b.q"));
    start("c").close();
    assertThat(a.check(new RouteId("flow")).status()).isEqualTo(Status.DEGRADED);
  }

  @Test
  void rejectedPublishesAndMissingEndpointsSurfaceAsFailures() {
    Pulse a = start("a");
    broker.chaos().rejectPublish("b.q").missing("b.q");
    assertThat(a.check(new RouteId("flow")).detail()).contains("rejected");
    assertThat(a.check(be.amazingpeople.core.api.Depth.LOCAL).status()).isNotEqualTo(Status.UP);
    broker.chaos().heal();
    assertThat(a.check(be.amazingpeople.core.api.Depth.LOCAL).status()).isEqualTo(Status.UP);
  }

  @Test
  void ratesAreProbabilities() {
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> broker.chaos().dropRate(1.5))
        .isInstanceOf(IllegalArgumentException.class);
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> broker.chaos().duplicateRate(-0.1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void blackholedAddressesSwallowMessages() {
    Pulse a = start("a");
    Pulse b = start("b");
    start("c");
    broker.businessConsumer("b.q", b.guard("b.q"));
    broker.chaos().blackholeEndpoint("c.s");
    var h = a.check(new RouteId("flow"));
    assertThat(h.status()).isEqualTo(Status.DEGRADED);
    assertThat(h.detail()).contains("hop 1 (c.s -> c)");
  }
}
