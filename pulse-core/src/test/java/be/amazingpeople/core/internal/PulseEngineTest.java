package be.amazingpeople.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.amazingpeople.core.PulseBuilder;
import be.amazingpeople.core.api.Depth;
import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.ExchangeType;
import be.amazingpeople.core.api.HealthReport;
import be.amazingpeople.core.api.InBandGuard;
import be.amazingpeople.core.api.Lane;
import be.amazingpeople.core.api.ProbeMarker;
import be.amazingpeople.core.api.Pulse;
import be.amazingpeople.core.api.PulseListener;
import be.amazingpeople.core.api.Route;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.api.Status;
import be.amazingpeople.core.api.Topology;
import be.amazingpeople.core.spi.WireMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class PulseEngineTest {

  static final String KEY = "0123456789abcdef0123456789abcdef";
  static final Endpoint PAYMENTS_Q =
      Endpoint.queue("payments.q").via("orders.x", "order.created", ExchangeType.TOPIC);
  static final Endpoint SHIPPING_S = Endpoint.stream("shipping.s");
  static final Endpoint LEDGER_Q = Endpoint.queue("ledger.q");
  static final RouteId ORDER_FLOW = new RouteId("order-flow");
  static final RouteId BILLING = new RouteId("billing");

  static final Topology TOPOLOGY =
      Topology.of(
          Route.named("order-flow")
              .from("orders")
              .to(PAYMENTS_Q, "payments", Lane.SHADOW)
              .then(SHIPPING_S, "shipping", Lane.IN_BAND)
              .timeout(Duration.ofMillis(300))
              .latencySlo(Duration.ofMillis(200))
              .build(),
          Route.named("billing")
              .from("payments")
              .to(LEDGER_Q, "ledger", Lane.IN_BAND)
              .timeout(Duration.ofMillis(300))
              .latencySlo(Duration.ofMillis(200))
              .build());

  final LoopbackBroker broker = new LoopbackBroker();
  final List<Pulse> started = new ArrayList<>();
  final List<String> events = new ArrayList<>();

  Pulse service(String name) {
    return service(name, KEY);
  }

  Pulse service(String name, String key) {
    Pulse p =
        PulseBuilder.forService(name)
            .topology(TOPOLOGY)
            .transport(broker.transportFor(name))
            .signingKey(key)
            .failureThreshold(2)
            .localTimeout(Duration.ofMillis(300))
            .executor(Runnable::run)
            .listener(
                new PulseListener() {
                  @Override
                  public void verdictChanged(RouteHealth before, RouteHealth after) {
                    events.add(name + ":" + after.route() + ":" + before.status() + "->" + after.status());
                  }

                  @Override
                  public void rejected(String reason) {
                    events.add(name + ":rejected:" + reason);
                  }
                })
            .build();
    started.add(p);
    return p;
  }

  /** A business consumer of ledger.q that uses the guard, as SPEC FR-4.4 requires. */
  List<Map<String, String>> guardedLedgerConsumer(Pulse ledger) {
    InBandGuard guard = ledger.guard("ledger.q");
    List<Map<String, String>> businessSaw = new ArrayList<>();
    broker.businessConsumers.put("ledger.q", props -> {
      if (!guard.intercept(props)) {
        businessSaw.add(props);
      }
    });
    return businessSaw;
  }

  @AfterEach
  void close() {
    started.forEach(Pulse::close);
  }

  @Nested
  class Routes {
    @Test
    void threeServiceRouteIsUpWithPerHopLatencies() {
      Pulse orders = service("orders");
      service("payments");
      service("shipping");

      RouteHealth h = orders.check(ORDER_FLOW);

      assertThat(h.status()).isEqualTo(Status.UP);
      assertThat(h.latency()).isNotNull();
      assertThat(orders.current().route(ORDER_FLOW)).contains(h);
      assertThat(broker.published).containsExactly("pulse.shadow.payments.q", "shipping.s");
    }

    @Test
    void brokenHopIsLocalisedAndGoesDownAfterTheThreshold() {
      Pulse orders = service("orders");
      service("payments");
      service("shipping");
      broker.blackholes.add("shipping.s");

      RouteHealth first = orders.check(ORDER_FLOW);
      assertThat(first.status()).isEqualTo(Status.DEGRADED);
      assertThat(first.detail())
          .contains("hop 1 (shipping.s -> shipping)")
          .contains("last receipt: hop 0 (payments.q -> payments)")
          .contains("suspect 1/2");

      RouteHealth second = orders.check(ORDER_FLOW);
      assertThat(second.status()).isEqualTo(Status.DOWN);

      broker.blackholes.clear();
      assertThat(orders.check(ORDER_FLOW).status()).isEqualTo(Status.UP);
      assertThat(orders.check(ORDER_FLOW).status()).isEqualTo(Status.UP); // no change, no event
      assertThat(events)
          .containsExactly(
              "orders:order-flow:UNKNOWN->DEGRADED",
              "orders:order-flow:DEGRADED->DOWN",
              "orders:order-flow:DOWN->UP");
    }

    @Test
    void noHopAnsweringSaysSo() {
      Pulse orders = service("orders");
      RouteHealth h = orders.check(ORDER_FLOW);
      assertThat(h.detail()).contains("no hop answered").contains("hop 0 (payments.q -> payments)");
    }

    @Test
    void rejectedPublishIsReportedImmediately() {
      Pulse orders = service("orders");
      broker.rejecting.add("pulse.shadow.payments.q");
      RouteHealth h = orders.check(ORDER_FLOW);
      assertThat(h.status()).isEqualTo(Status.DEGRADED);
      assertThat(h.detail()).contains("publish to hop 0 (payments.q -> payments) failed")
          .contains("rejected");
    }

    @Test
    void checkAllRoutesThisServiceOriginates() {
      Pulse payments = service("payments");
      Pulse ledger = service("ledger");
      guardedLedgerConsumer(ledger);
      HealthReport report = payments.check(Depth.ROUTES);
      assertThat(report.routes()).extracting(RouteHealth::route).containsExactly(BILLING);
      assertThat(report.status()).isEqualTo(Status.UP);
    }

    @Test
    void routesOfOtherServicesCannotBeCheckedHere() {
      Pulse payments = service("payments");
      assertThatThrownBy(() -> payments.check(ORDER_FLOW))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("originated by orders");
      assertThatThrownBy(() -> payments.check(new RouteId("nope")))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("unknown");
    }

    /** F-41: this test used to assert UP here, which wrote the false green into the suite. */
    @Test
    void aShadowRouteIsNotUpWhenTheBusinessQueueIsGone() {
      Pulse orders = service("orders");
      service("payments");
      service("shipping");
      broker.missing.add("payments.q");
      RouteHealth h = orders.check(ORDER_FLOW);
      assertThat(h.status()).isNotEqualTo(Status.UP);
      assertThat(h.detail()).contains("hop 0 (payments.q -> payments)");
      assertThat(broker.published).containsExactly("pulse.shadow.payments.q"); // not forwarded
      assertThat(events).contains("payments:rejected:BUSINESS_PATH_BROKEN");
    }

    @Test
    void aShadowRouteIsNotUpWhenTheBusinessConsumerIsGone() {
      Pulse orders = service("orders");
      service("payments");
      service("shipping");
      broker.withoutConsumer.add("payments.q");
      assertThat(orders.check(ORDER_FLOW).status()).isNotEqualTo(Status.UP);
      broker.withoutConsumer.clear();
      assertThat(orders.check(ORDER_FLOW).status()).isEqualTo(Status.UP);
    }

    @Test
    void upSaysWhatItDidNotProve() {
      Pulse orders = service("orders");
      service("payments");
      service("shipping");
      assertThat(orders.check(ORDER_FLOW).detail())
          .startsWith("ok in ")
          .endsWith("; not proven: routing orders.x -> payments.q, business reader of shipping.s");
      Pulse payments = started.get(1);
      guardedLedgerConsumer(service("ledger"));
      assertThat(payments.check(BILLING).detail()).doesNotContain("not proven"); // in-band queue
    }

    @Test
    void onlyASuccessfulRouteCheckListsWhatItDidNotProve() {
      Pulse payments = service("payments");
      broker.rejecting.add("pulse.shadow.payments.q");
      String failed = service("orders").check(ORDER_FLOW).detail();
      assertThat(failed).doesNotContain("not proven")
          .endsWith("publish to pulse.shadow.payments.q rejected (suspect 1/2)");
      assertThat(failed).doesNotContain("TransportException");
      assertThat(payments.check(Depth.LOCAL).route(new RouteId("pulse.local.shipping.s"))
          .orElseThrow().detail()).startsWith("ok in ").doesNotContain("not proven");
    }

    @Test
    void routingIsOnlyUnprovenWhereAShadowProbeSkipsAnExchange() {
      Endpoint viaX = Endpoint.queue("q").via("x", "k", ExchangeType.DIRECT);
      assertThat(notProven(Endpoint.queue("q"), Lane.SHADOW)).isEmpty();
      assertThat(notProven(viaX, Lane.IN_BAND)).isEmpty();
      assertThat(notProven(viaX, Lane.SHADOW)).isEqualTo("; not proven: routing x -> q");
    }

    private static String notProven(Endpoint endpoint, Lane lane) {
      return Path.of(Route.named("r").from("a").to(endpoint, "b", lane).build()).notProven();
    }

    @Test
    void concurrentChecksOfOneRouteShareOneProbe() throws Exception {
      Pulse orders = service("orders");
      var first = java.util.concurrent.CompletableFuture.supplyAsync(() -> orders.check(ORDER_FLOW));
      long deadline = System.nanoTime() + 1_000_000_000L;
      while (broker.published.isEmpty() && System.nanoTime() < deadline) {
        Thread.onSpinWait();
      }
      RouteHealth second = orders.check(ORDER_FLOW);
      assertThat(first.get()).isEqualTo(second);
      assertThat(broker.published).hasSize(1);
    }

    @Test
    void listenersSeeProbesVerdictsAndRelays() {
      List<String> seen = new ArrayList<>();
      PulseListener recorder = new PulseListener() {
        @Override public void probeSent(RouteId route) { seen.add("sent:" + route); }
        @Override public void verdict(RouteHealth h) { seen.add("verdict:" + h.route() + ":" + h.status()); }
        @Override public void relayed(RouteId route, int hop) { seen.add("relayed:" + route + ":" + hop); }
      };
      Pulse orders = PulseBuilder.forService("orders").topology(TOPOLOGY)
          .transport(broker.transportFor("orders")).signingKey(KEY).listener(recorder)
          .executor(Runnable::run).build();
      started.add(orders);
      started.add(PulseBuilder.forService("payments").topology(TOPOLOGY)
          .transport(broker.transportFor("payments")).signingKey(KEY).listener(recorder)
          .executor(Runnable::run).build());
      service("shipping");
      orders.check(ORDER_FLOW);
      assertThat(seen).containsExactlyInAnyOrder("sent:order-flow", "relayed:order-flow:0",
          "verdict:order-flow:UP");
    }

    @Test
    void aThrowingListenerCannotBreakTheHeartbeat() {
      PulseListener broken = new PulseListener() {
        @Override public void probeSent(RouteId route) { throw new IllegalStateException("boom"); }
        @Override public void verdict(RouteHealth h) { throw new IllegalStateException("boom"); }
        @Override public void verdictChanged(RouteHealth a, RouteHealth b) { throw new IllegalStateException("boom"); }
        @Override public void relayed(RouteId route, int hop) { throw new IllegalStateException("boom"); }
        @Override public void rejected(String reason) { throw new IllegalStateException("boom"); }
      };
      Pulse orders = PulseBuilder.forService("orders").topology(TOPOLOGY)
          .transport(broker.transportFor("orders")).signingKey(KEY).listener(broken)
          .executor(Runnable::run).build();
      started.add(orders);
      started.add(PulseBuilder.forService("payments").topology(TOPOLOGY)
          .transport(broker.transportFor("payments")).signingKey(KEY).listener(broken)
          .executor(Runnable::run).build());
      service("shipping");
      assertThat(orders.check(ORDER_FLOW).status()).isEqualTo(Status.UP);
      broker.sink("pulse.shadow.payments.q").accept(new WireMessage(Map.of("x", "y")));
    }

    @Test
    void currentStartsUnknownForEveryOwnPath() {
      Pulse orders = service("orders");
      HealthReport now = orders.current();
      assertThat(now.status()).isEqualTo(Status.UNKNOWN);
      assertThat(now.routes()).extracting(r -> r.route().value())
          .containsExactlyInAnyOrder("order-flow", "pulse.local.payments.q");
    }
  }

  @Nested
  class InBandGuards {
    @Test
    void probesAreInterceptedAndRelayedWhileBusinessMessagesPassThrough() {
      Pulse payments = service("payments");
      List<Map<String, String>> businessSaw = guardedLedgerConsumer(service("ledger"));

      assertThat(payments.check(BILLING).status()).isEqualTo(Status.UP);
      broker.business("ledger.q").accept(Map.of("orderId", "42"));

      assertThat(businessSaw).containsExactly(Map.of("orderId", "42")); // I-SAFE-1
    }

    @Test
    void anythingMarkedIsSwallowedEvenIfInvalid() {
      InBandGuard guard = service("ledger").guard("ledger.q");
      assertThat(guard.intercept(Map.of(ProbeMarker.PROPERTY, "true", "x-pulse-sig", "bogus")))
          .isTrue();
      Map<String, Object> weird = new HashMap<>();
      weird.put(ProbeMarker.PROPERTY, 42);
      weird.put("x-null", null);
      assertThat(guard.intercept(weird)).isTrue();
      assertThat(events).contains("ledger:rejected:SIGNATURE");
    }

    @Test
    void guardsOnlyExistForInBandQueuesThisServiceConsumes() {
      Pulse ledger = service("ledger");
      assertThatThrownBy(() -> ledger.guard("payments.q"))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Nested
  class LocalDepth {
    @Test
    void everyTouchedEndpointIsProbedWithASelfLoop() {
      Pulse payments = service("payments");
      HealthReport report = payments.check(Depth.LOCAL);
      assertThat(report.status()).isEqualTo(Status.UP);
      assertThat(report.routes()).extracting(r -> r.route().value())
          .containsExactlyInAnyOrder(
              "pulse.local.payments.q", "pulse.local.shipping.s", "pulse.local.ledger.q");
      assertThat(broker.published)
          .containsExactlyInAnyOrder(
              "pulse.local.payments.payments.q",
              "pulse.local.payments.shipping.s",
              "pulse.local.payments.ledger.q");
    }

    @Test
    void localCheckNeedsNoOtherService() {
      assertThat(service("orders").check(Depth.LOCAL).status()).isEqualTo(Status.UP);
    }

    @Test
    void missingBusinessEndpointIsDownImmediately() {
      Pulse payments = service("payments");
      broker.missing.add("shipping.s");
      HealthReport report = payments.check(Depth.LOCAL);
      RouteHealth h = report.route(new RouteId("pulse.local.shipping.s")).orElseThrow();
      assertThat(h.status()).isEqualTo(Status.DEGRADED);
      assertThat(h.detail()).contains("shipping.s").contains("not found");
    }

    @Test
    void aConsumedQueueWithoutConsumerFailsTheLocalCheckOfItsConsumerOnly() {
      Pulse orders = service("orders");
      Pulse payments = service("payments");
      broker.withoutConsumer.add("payments.q");
      RouteHealth h = payments.check(Depth.LOCAL).route(new RouteId("pulse.local.payments.q"))
          .orElseThrow();
      assertThat(h.status()).isEqualTo(Status.DEGRADED);
      assertThat(h.detail()).contains("payments.q").contains("no consumer");
      // FR-2.3: a publisher does not fail because the downstream consumer is absent
      assertThat(orders.check(Depth.LOCAL).status()).isEqualTo(Status.UP);
    }

    @Test
    void inBandQueueWithoutGuardFailsTheLocalCheck() {
      Pulse ledger = service("ledger");
      RouteHealth h = ledger.check(Depth.LOCAL).route(new RouteId("pulse.local.ledger.q"))
          .orElseThrow();
      assertThat(h.status()).isEqualTo(Status.DOWN);
      assertThat(h.detail()).contains("IN_BAND_UNGUARDED").contains("ledger.q");
    }

    @Test
    void inBandQueueWithGuardPassesTheLocalCheck() {
      Pulse ledger = service("ledger");
      guardedLedgerConsumer(ledger);
      assertThat(ledger.check(Depth.LOCAL).status()).isEqualTo(Status.UP);
    }
  }

  @Nested
  class Integrity {
    @Test
    void forgedReceiptsNeverProduceUp() {
      Pulse orders = service("orders");
      service("payments", "ffffffffffffffffffffffffffffffff"); // wrong key: its receipts are forged
      service("shipping");
      assertThat(orders.check(ORDER_FLOW).status()).isNotEqualTo(Status.UP);
      assertThat(events).contains("payments:rejected:SIGNATURE");
    }

    @Test
    void misroutedProbesAreNotRelayed() {
      service("orders");
      service("shipping");
      // a validly signed probe claiming to be at hop 0 lands at shipping (hop 0 belongs to payments)
      ProbeCodec codec = new ProbeCodec(KEY);
      Envelope probe = Envelope.probe(ORDER_FLOW, UUID.randomUUID(), "orders",
          java.time.Instant.now(), "reply.orders.0");
      broker.sink("shipping.s").accept(codec.encode(probe));
      assertThat(events).contains("shipping:rejected:MISROUTED");
      assertThat(broker.published).isEmpty();
    }

    @Test
    void probesBeyondTheLastHopAreMisrouted() {
      service("payments");
      ProbeCodec codec = new ProbeCodec(KEY);
      Envelope probe = Envelope.probe(ORDER_FLOW, UUID.randomUUID(), "orders",
          java.time.Instant.now(), "r");
      for (int i = 0; i < 5; i++) {
        probe = probe.forward();
      }
      broker.sink("pulse.shadow.payments.q").accept(codec.encode(probe));
      assertThat(events).contains("payments:rejected:MISROUTED");
    }

    @Test
    void probesForUnknownRoutesAreRejected() {
      service("shipping");
      ProbeCodec codec = new ProbeCodec(KEY);
      Envelope probe = Envelope.probe(new RouteId("ghost"), UUID.randomUUID(), "x",
          java.time.Instant.now(), "r");
      broker.sink("shipping.s").accept(codec.encode(probe));
      assertThat(events).contains("shipping:rejected:UNKNOWN_ROUTE");
    }

    @Test
    void duplicateDeliveriesAreForwardedOnlyOnce() {
      service("orders");
      service("payments");
      ProbeCodec codec = new ProbeCodec(KEY);
      WireMessage probe = codec.encode(Envelope.probe(ORDER_FLOW, UUID.randomUUID(), "orders",
          java.time.Instant.now(), "reply.orders.0"));
      var sink = broker.sink("pulse.shadow.payments.q");
      sink.accept(probe);
      sink.accept(probe);
      assertThat(broker.published).containsExactly("shipping.s");
      assertThat(events).contains("payments:rejected:DUPLICATE",
          "orders:rejected:RECEIPT_IGNORED_UNKNOWN");
    }

    @Test
    void nonProbeMessagesOnProbeLanesAreRejected() {
      service("payments");
      broker.sink("pulse.shadow.payments.q")
          .accept(new WireMessage(Map.of("hello", "world")));
      assertThat(events).contains("payments:rejected:NOT_A_PROBE");
    }

    @Test
    void failingReceiptDoesNotStopForwarding() {
      service("orders");
      service("payments");
      broker.rejecting.add("reply.orders.0");
      ProbeCodec codec = new ProbeCodec(KEY);
      broker.sink("pulse.shadow.payments.q")
          .accept(codec.encode(Envelope.probe(ORDER_FLOW, UUID.randomUUID(), "orders",
              java.time.Instant.now(), "reply.orders.0")));
      assertThat(broker.published).containsExactly("shipping.s");
      assertThat(events).contains("payments:rejected:RECEIPT_FAILED");
    }

    @Test
    void failingForwardIsCounted() {
      service("orders");
      service("payments");
      broker.rejecting.add("shipping.s");
      ProbeCodec codec = new ProbeCodec(KEY);
      broker.sink("pulse.shadow.payments.q")
          .accept(codec.encode(Envelope.probe(ORDER_FLOW, UUID.randomUUID(), "orders",
              java.time.Instant.now(), "reply.orders.0")));
      assertThat(events).contains("payments:rejected:FORWARD_FAILED");
    }
  }

  @Nested
  class Lifecycle {
    @Test
    void opensOnlyTheLanesThisServiceConsumes() {
      service("payments");
      assertThat(broker.consumers.keySet())
          .contains("pulse.shadow.payments.q", "pulse.local.payments.payments.q",
              "pulse.local.payments.shipping.s", "pulse.local.payments.ledger.q")
          .doesNotContain("shipping.s", "ledger.q");
      service("ledger"); // owns in-band queue ledger.q: guarded, never consumed by the library
      assertThat(broker.consumers.keySet()).doesNotContain("ledger.q");
      // the engine itself never asks a transport to consume a business queue (defence in depth)
      assertThat(broker.openedLanes).allMatch(be.amazingpeople.core.spi.ProbeLane::libraryConsumes);
    }

    @Test
    void closeClosesTheTransport() {
      service("orders").close();
      assertThat(broker.closed).contains("orders");
    }

    @Test
    void builderRejectsMissingParts() {
      assertThatThrownBy(() -> PulseBuilder.forService("x").signingKey(KEY).build())
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("transport");
      assertThatThrownBy(
              () -> PulseBuilder.forService("x").transport(broker.transportFor("x")).build())
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("signing key");
      assertThatThrownBy(() -> PulseBuilder.forService("bad name"))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }
}
