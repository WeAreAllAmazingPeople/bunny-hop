package be.amazingpeople.core.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class TopologyTest {

  static final Endpoint PAYMENTS_Q =
      Endpoint.queue("payments.q").via("orders.x", "order.created", ExchangeType.TOPIC);
  static final Endpoint SHIPPING_S = Endpoint.stream("shipping.s");

  static Route orderFlow() {
    return Route.named("order-flow")
        .from("orders")
        .to(PAYMENTS_Q, "payments", Lane.SHADOW)
        .then(SHIPPING_S, "shipping", Lane.IN_BAND)
        .timeout(Duration.ofSeconds(5))
        .latencySlo(Duration.ofMillis(500))
        .build();
  }

  @Nested
  class Endpoints {
    @Test
    void queueWithoutExchangeIsPublishedThroughDefaultExchange() {
      Endpoint q = Endpoint.queue("a.q");
      assertThat(q.kind()).isEqualTo(Endpoint.Kind.QUEUE);
      assertThat(q.exchange()).isNull();
      assertThat(q.routingKey()).isNull();
      assertThat(q.exchangeType()).isEqualTo(ExchangeType.DEFAULT);
    }

    @Test
    void viaKeepsExchangeRoutingKeyAndType() {
      assertThat(PAYMENTS_Q.exchange()).isEqualTo("orders.x");
      assertThat(PAYMENTS_Q.routingKey()).isEqualTo("order.created");
      assertThat(PAYMENTS_Q.exchangeType()).isEqualTo(ExchangeType.TOPIC);
      assertThat(PAYMENTS_Q.name()).isEqualTo("payments.q");
    }

    @Test
    void bindingsMustBeCompleteAndConsistentWithTheExchangeType() {
      assertThatThrownBy(() -> new Endpoint("q", Endpoint.Kind.QUEUE, "x", null, ExchangeType.DEFAULT))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> new Endpoint("q", Endpoint.Kind.QUEUE, null, "k", ExchangeType.DEFAULT))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> new Endpoint("q", Endpoint.Kind.QUEUE, null, "k", ExchangeType.DIRECT))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> new Endpoint("q", Endpoint.Kind.QUEUE, "x", null, ExchangeType.DIRECT))
          .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void streamKind() {
      assertThat(SHIPPING_S.kind()).isEqualTo(Endpoint.Kind.STREAM);
    }

    @Test
    void blankNamesAreRejected() {
      assertThatThrownBy(() -> Endpoint.queue(" ")).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> Endpoint.stream("")).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> Endpoint.queue("q").via("", "k", ExchangeType.DIRECT))
          .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void reservedPrefixIsRejectedSoProbeLanesCanNeverCollideWithBusinessEndpoints() {
      assertThatThrownBy(() -> Endpoint.queue("pulse.shadow.x"))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("reserved");
    }

    @Test
    void defaultExchangeTypeIsNotAllowedWithVia() {
      assertThatThrownBy(() -> Endpoint.queue("q").via("x", "k", ExchangeType.DEFAULT))
          .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shadowLaneIsOnlySafeOnDirectAndTopicExchanges() {
      assertThat(Endpoint.queue("q").supportsShadowRouting()).isTrue();
      assertThat(PAYMENTS_Q.supportsShadowRouting()).isTrue();
      assertThat(Endpoint.queue("q").via("x", "k", ExchangeType.DIRECT).supportsShadowRouting())
          .isTrue();
      assertThat(Endpoint.queue("q").via("x", "", ExchangeType.FANOUT).supportsShadowRouting())
          .isFalse();
      assertThat(Endpoint.queue("q").via("x", "", ExchangeType.HEADERS).supportsShadowRouting())
          .isFalse();
    }
  }

  @Nested
  class Routes {
    @Test
    void builderProducesOrderedHops() {
      Route r = orderFlow();
      assertThat(r.id()).isEqualTo(new RouteId("order-flow"));
      assertThat(r.origin()).isEqualTo("orders");
      assertThat(r.hops())
          .containsExactly(
              new Hop(PAYMENTS_Q, "payments", Lane.SHADOW),
              new Hop(SHIPPING_S, "shipping", Lane.IN_BAND));
      assertThat(r.timeout()).isEqualTo(Duration.ofSeconds(5));
      assertThat(r.latencySlo()).isEqualTo(Duration.ofMillis(500));
      assertThat(r.lastHopIndex()).isEqualTo(1);
    }

    @Test
    void defaultsAreSensible() {
      Route r = Route.named("r").from("a").to(Endpoint.queue("q"), "b").build();
      assertThat(r.hops().get(0).lane()).isEqualTo(Lane.SHADOW);
      assertThat(r.timeout()).isEqualTo(Route.DEFAULT_TIMEOUT);
      assertThat(r.latencySlo()).isEqualTo(Route.DEFAULT_LATENCY_SLO);
    }

    @Test
    void hopsAreImmutable() {
      Route r = orderFlow();
      assertThatThrownBy(() -> r.hops().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void routeWithoutHopsCannotExist() {
      assertThatThrownBy(() -> new Route(new RouteId("r"), "a", List.of(), Duration.ofSeconds(1),
              Duration.ofMillis(1)))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("hop");
    }

    @Test
    void timeoutAndSloMustBePositiveAndSloWithinTimeout() {
      var b = Route.named("r").from("a").to(Endpoint.queue("q"), "b");
      assertThatThrownBy(() -> b.timeout(Duration.ZERO).build())
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(
              () -> Route.named("r").from("a").to(Endpoint.queue("q"), "b")
                  .latencySlo(Duration.ofSeconds(-1)).build())
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(
              () -> Route.named("r").from("a").to(Endpoint.queue("q"), "b")
                  .timeout(Duration.ofSeconds(1)).latencySlo(Duration.ofSeconds(2)).build())
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("SLO");
    }

    @Test
    void timeoutBoundaries() {
      var b = Route.named("r").from("a").to(Endpoint.queue("q"), "b");
      assertThatThrownBy(() -> b.timeout(Duration.ofSeconds(-1)).build())
          .isInstanceOf(IllegalArgumentException.class);
      var c = Route.named("r").from("a").to(Endpoint.queue("q"), "b");
      assertThatThrownBy(() -> c.latencySlo(Duration.ZERO).build())
          .isInstanceOf(IllegalArgumentException.class);
      Route equal = Route.named("r").from("a").to(Endpoint.queue("q"), "b")
          .timeout(Duration.ofSeconds(1)).latencySlo(Duration.ofSeconds(1)).build();
      assertThat(equal.latencySlo()).isEqualTo(equal.timeout());
    }

    @Test
    void shadowLaneOnFanoutExchangeIsRefusedBecauseProbesWouldLeakIntoBusinessQueues() {
      Endpoint fan = Endpoint.queue("audit.q").via("events.x", "", ExchangeType.FANOUT);
      assertThatThrownBy(() -> Route.named("r").from("a").to(fan, "b", Lane.SHADOW).build())
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("leak");
      // in-band is the honest choice there: the probe *is* expected in that queue, guarded.
      assertThat(Route.named("r").from("a").to(fan, "b", Lane.IN_BAND).build().hops()).hasSize(1);
    }

    @Test
    void routeIdMustBeAToken() {
      assertThatThrownBy(() -> new RouteId("has space")).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> new RouteId("local:x")).isInstanceOf(IllegalArgumentException.class);
      assertThat(new RouteId("order-flow_v2.1").value()).isEqualTo("order-flow_v2.1");
    }

    @Test
    void routeIdsWithTheReservedPrefixAreForInternalPathsOnly() {
      assertThatThrownBy(() -> Route.named("pulse.local.x").from("a").to(Endpoint.queue("q"), "b").build())
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("reserved");
    }

    @Test
    void serviceNamesMustBeTokens() {
      assertThatThrownBy(() -> Route.named("r").from("a b").to(Endpoint.queue("q"), "b").build())
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> Route.named("r").from("a").to(Endpoint.queue("q"), "").build())
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Nested
  class Topologies {
    Route billing =
        Route.named("billing")
            .from("payments")
            .to(Endpoint.queue("ledger.q"), "ledger", Lane.IN_BAND)
            .build();

    Topology topology = Topology.of(orderFlow(), billing);

    @Test
    void duplicateRouteIdsAreRejected() {
      assertThatThrownBy(() -> Topology.of(orderFlow(), orderFlow()))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("order-flow");
    }

    @Test
    void emptyTopologyIsAllowedForServicesThatOnlyRelay() {
      assertThat(Topology.of().routes()).isEmpty();
    }

    @Test
    void sameEndpointWithTwoKindsIsRejected() {
      Route a = Route.named("a").from("x").to(Endpoint.queue("e"), "y").build();
      Route b = Route.named("b").from("x").to(Endpoint.stream("e"), "y").build();
      assertThatThrownBy(() -> Topology.of(a, b))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("e");
    }

    @Test
    void sameEndpointConsumedByTwoServicesIsRejectedForQueues() {
      // competing consumers from different services on one queue would make probe ownership ambiguous
      Route a = Route.named("a").from("x").to(Endpoint.queue("e"), "y").build();
      Route b = Route.named("b").from("x").to(Endpoint.queue("e"), "z").build();
      assertThatThrownBy(() -> Topology.of(a, b))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("consumed by");
    }

    @Test
    void streamsMayBeReadByManyServices() {
      Route a = Route.named("a").from("x").to(Endpoint.stream("s"), "y").build();
      Route b = Route.named("b").from("x").to(Endpoint.stream("s"), "z").build();
      assertThat(Topology.of(a, b).routes()).hasSize(2);
    }

    @Test
    void sameQueueOnTwoLanesIsRejected() {
      Route a = Route.named("a").from("x").to(Endpoint.queue("e"), "y", Lane.SHADOW).build();
      Route b = Route.named("b").from("x").to(Endpoint.queue("e"), "y", Lane.IN_BAND).build();
      assertThatThrownBy(() -> Topology.of(a, b))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("lane");
    }

    @Test
    void routesOriginatedBy() {
      assertThat(topology.routesOriginatedBy("orders")).extracting(Route::id)
          .containsExactly(new RouteId("order-flow"));
      assertThat(topology.routesOriginatedBy("payments")).extracting(Route::id)
          .containsExactly(new RouteId("billing"));
      assertThat(topology.routesOriginatedBy("nobody")).isEmpty();
    }

    @Test
    void hopsConsumedBy() {
      assertThat(topology.hopsConsumedBy("payments"))
          .containsExactly(new Hop(PAYMENTS_Q, "payments", Lane.SHADOW));
      assertThat(topology.hopsConsumedBy("orders")).isEmpty();
    }

    @Test
    void endpointsPublishedByIncludeFirstHopsOfOwnRoutesAndNextHopsOfRelayedOnes() {
      assertThat(topology.endpointsPublishedBy("orders")).containsExactly(PAYMENTS_Q);
      assertThat(topology.endpointsPublishedBy("payments"))
          .containsExactlyInAnyOrder(SHIPPING_S, Endpoint.queue("ledger.q"));
      assertThat(topology.endpointsPublishedBy("shipping")).isEmpty();
    }

    @Test
    void endpointsTouchedByIsTheUnionWithoutDuplicates() {
      assertThat(topology.endpointsTouchedBy("payments"))
          .containsExactlyInAnyOrder(PAYMENTS_Q, SHIPPING_S, Endpoint.queue("ledger.q"));
      assertThat(topology.endpointsTouchedBy("ledger")).containsExactly(Endpoint.queue("ledger.q"));
    }

    @Test
    void inBandQueuesConsumedByNeedGuards() {
      assertThat(topology.inBandQueuesConsumedBy("ledger"))
          .containsExactly(Endpoint.queue("ledger.q"));
      assertThat(topology.inBandQueuesConsumedBy("shipping")).isEmpty(); // stream: own consumer
    }

    @Test
    void findRoute() {
      assertThat(topology.route(new RouteId("billing"))).contains(billing);
      assertThat(topology.route(new RouteId("nope"))).isEmpty();
    }
  }
}
