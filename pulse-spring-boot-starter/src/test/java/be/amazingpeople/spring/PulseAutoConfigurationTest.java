package be.amazingpeople.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import be.amazingpeople.core.api.Depth;
import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.ExchangeType;
import be.amazingpeople.core.api.Lane;
import be.amazingpeople.core.api.Pulse;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.api.Status;
import be.amazingpeople.core.api.Topology;
import be.amazingpeople.core.spi.ProbeTransport;
import be.amazingpeople.testkit.InMemoryBroker;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ApplicationAvailabilityBean;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class PulseAutoConfigurationTest {

  static final String KEY = "0123456789abcdef0123456789abcdef";
  final InMemoryBroker broker = new InMemoryBroker(7);

  /** Shared topology as every service would get it from config: orders -> payments -> shipping. */
  static final String[] TOPOLOGY = {
    "pulse.signing-key=" + KEY,
    "pulse.schedule.enabled=false",
    "pulse.routes.order-flow.origin=orders",
    "pulse.routes.order-flow.timeout=500ms",
    "pulse.routes.order-flow.latency-slo=400ms",
    "pulse.routes.order-flow.hops[0].endpoint=payments.q",
    "pulse.routes.order-flow.hops[0].exchange=orders.x",
    "pulse.routes.order-flow.hops[0].routing-key=order.created",
    "pulse.routes.order-flow.hops[0].exchange-type=topic",
    "pulse.routes.order-flow.hops[0].consumer=payments",
    "pulse.routes.order-flow.hops[1].endpoint=shipping.s",
    "pulse.routes.order-flow.hops[1].kind=stream",
    "pulse.routes.order-flow.hops[1].consumer=shipping",
    "pulse.routes.order-flow.hops[1].lane=in-band",
  };

  ApplicationContextRunner service(String name) {
    return new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(PulseAutoConfiguration.class))
        .withPropertyValues(TOPOLOGY)
        .withPropertyValues("spring.application.name=" + name)
        .withBean(ProbeTransport.class, () -> broker.transport(name))
        .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
        .withBean(ApplicationAvailabilityBean.class);
  }

  static void runStartupCheck(org.springframework.context.ApplicationContext ctx) throws Exception {
    ctx.getBean(PulseStartupCheck.class)
        .run(new org.springframework.boot.DefaultApplicationArguments());
  }

  @AfterEach
  void stop() {
    broker.close();
  }

  @Test
  void bindsTheTopologyFromProperties() {
    service("orders").run(ctx -> {
      Topology t = ctx.getBean(Topology.class);
      assertThat(t.routes()).hasSize(1);
      var r = t.routes().get(0);
      assertThat(r.id()).isEqualTo(new RouteId("order-flow"));
      assertThat(r.timeout()).isEqualTo(Duration.ofMillis(500));
      assertThat(r.hops().get(0).endpoint())
          .isEqualTo(Endpoint.queue("payments.q").via("orders.x", "order.created", ExchangeType.TOPIC));
      assertThat(r.hops().get(1).endpoint()).isEqualTo(Endpoint.stream("shipping.s"));
      assertThat(r.hops().get(1).lane()).isEqualTo(Lane.IN_BAND);
    });
  }

  @Test
  void threeContextsFormAWorkingTopology() {
    service("payments").run(payments -> service("shipping").run(shipping ->
        service("orders").run(orders -> {
          Pulse pulse = orders.getBean(Pulse.class);
          assertThat(pulse.check(new RouteId("order-flow")).status()).isEqualTo(Status.UP);
        })));
  }

  @Nested
  class Health_ {
    @Test
    void mapsVerdictsAndExposesPerRouteDetails() {
      service("payments").run(payments -> service("shipping").run(shipping ->
          service("orders").run(orders -> {
            PulseHealthIndicator indicator = orders.getBean(PulseHealthIndicator.class);
            assertThat(indicator.health().getStatus().getCode()).isEqualTo("UNKNOWN");
            orders.getBean(Pulse.class).check(Depth.ROUTES);
            orders.getBean(Pulse.class).check(Depth.LOCAL);
            Health h = indicator.health();
            assertThat(h.getStatus().getCode()).isEqualTo("UP");
            @SuppressWarnings("unchecked")
            Map<String, Object> route = (Map<String, Object>) h.getDetails().get("order-flow");
            assertThat(route).containsEntry("status", "UP").containsKey("latencyMs");
          })));
    }

    @Test
    void degradedIsItsOwnStatusAndDownIsDown() {
      broker.chaos().blackholeEndpoint("payments.q");
      service("orders").run(orders -> {
        Pulse pulse = orders.getBean(Pulse.class);
        PulseHealthIndicator indicator = orders.getBean(PulseHealthIndicator.class);
        pulse.check(new RouteId("order-flow"));
        assertThat(indicator.health().getStatus().getCode()).isEqualTo("DEGRADED");
        pulse.check(new RouteId("order-flow"));
        assertThat(indicator.health().getStatus().getCode()).isEqualTo("DOWN");
      });
    }
  }

  @Nested
  class Startup {
    @Test
    void failFastRefusesToStartWhenALocalEndpointIsBroken() {
      broker.chaos().missing("payments.q");
      service("orders").run(ctx -> // SpringApplication calls runners; the context runner does not
          org.assertj.core.api.Assertions.assertThatThrownBy(() -> runStartupCheck(ctx))
              .isInstanceOf(IllegalStateException.class)
              .hasMessageContaining("pulse startup check failed")
              .hasMessageContaining("payments.q"));
    }

    @Test
    void downstreamServicesBeingAbsentNeverFailsStartup() {
      service("orders").run(ctx -> runStartupCheck(ctx)); // nobody else is running: still passes
    }

    @Test
    void readinessModeStartsButRefusesTrafficUntilHealthy() {
      broker.chaos().missing("payments.q");
      service("orders").withPropertyValues("pulse.startup.mode=readiness",
              "pulse.startup.retry-interval=100ms")
          .run(ctx -> {
            runStartupCheck(ctx); // readiness mode: the runner does nothing
            ctx.getBean(PulseStartupCheck.class).afterReady(); // what ApplicationReadyEvent triggers
            ApplicationAvailability availability = ctx.getBean(ApplicationAvailability.class);
            assertThat(availability.getReadinessState()).isEqualTo(ReadinessState.REFUSING_TRAFFIC);
            broker.chaos().heal();
            long deadline = System.nanoTime() + 3_000_000_000L;
            while (availability.getReadinessState() != ReadinessState.ACCEPTING_TRAFFIC
                && System.nanoTime() < deadline) {
              Thread.sleep(20);
            }
            assertThat(availability.getReadinessState()).isEqualTo(ReadinessState.ACCEPTING_TRAFFIC);
          });
    }

    @Test
    void logOnlyModeNeverInterferes() {
      broker.chaos().missing("payments.q");
      service("orders").withPropertyValues("pulse.startup.mode=log-only")
          .run(ctx -> runStartupCheck(ctx));
    }
  }

  @Nested
  class Schedule {
    @Test
    void probesPeriodicallyWithJitter() {
      service("payments").run(payments -> service("shipping").run(shipping ->
          service("orders").withPropertyValues("pulse.schedule.enabled=true",
                  "pulse.schedule.interval=100ms", "pulse.schedule.initial-delay=0ms")
              .run(orders -> {
                Pulse pulse = orders.getBean(Pulse.class);
                long deadline = System.nanoTime() + 3_000_000_000L;
                while (pulse.current().status() != Status.UP && System.nanoTime() < deadline) {
                  Thread.sleep(20);
                }
                assertThat(pulse.current().status()).isEqualTo(Status.UP);
                MeterRegistry registry = orders.getBean(MeterRegistry.class);
                assertThat(registry.get("pulse.probes.sent").counter().count()).isPositive();
                assertThat(registry.get("pulse.route.latency").tag("route", "order-flow").timer()
                    .count()).isPositive();
                assertThat(registry.get("pulse.route.status").tag("route", "order-flow").gauge()
                    .value()).isEqualTo(0.0); // 0 = UP
              })));
    }

    @Test
    void theNextDelayStaysWithinTheJitterBand() {
      for (int i = 0; i < 1000; i++) {
        long d = PulseScheduler.nextDelayMillis(Duration.ofSeconds(30), 0.2);
        assertThat(d).isBetween(24_000L, 36_000L);
      }
    }
  }

  @Nested
  class Endpoint_ {
    @Test
    void readsTheCacheAndRunsChecksOnDemand() {
      service("payments").run(payments -> service("shipping").run(shipping ->
          service("orders").run(orders -> {
            PulseEndpoint endpoint = orders.getBean(PulseEndpoint.class);
            assertThat(endpoint.report()).containsEntry("status", "UNKNOWN");
            assertThat(endpoint.check("routes")).containsEntry("status", "UP");
            assertThat(endpoint.checkRoute("order-flow")).containsEntry("status", "UP");
            assertThat(endpoint.check(null)).containsEntry("status", "UP");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> routes = (List<Map<String, Object>>) endpoint.report().get("routes");
            assertThat(routes).extracting(m -> m.get("route")).contains("order-flow");
          })));
    }
  }

  @Nested
  class Topology_ {
    @Test
    void servesEachFormatWithItsMediaTypeColouredByTheLatestVerdicts() {
      broker.chaos().blackholeEndpoint("shipping.s");
      service("payments").run(payments -> service("orders").run(orders -> {
        orders.getBean(Pulse.class).check(new RouteId("order-flow"));
        PulseTopologyEndpoint endpoint = orders.getBean(PulseTopologyEndpoint.class);

        var mermaid = endpoint.diagram("mermaid", null);
        assertThat(mermaid.getStatus()).isEqualTo(200);
        assertThat(mermaid.getContentType()).hasToString("text/plain;charset=UTF-8");
        assertThat(mermaid.getBody()).startsWith("flowchart LR")
            .contains("linkStyle 0 stroke:#1E7D6B")   // hop 0 worked
            .contains("linkStyle 2 stroke:#C98A0B");  // hop 1 suspect after one failure

        var lottie = endpoint.diagram("LOTTIE", true);
        assertThat(lottie.getContentType()).hasToString("application/json");
        assertThat(lottie.getBody()).contains("\"break:order-flow\"");

        var plain = endpoint.diagram("plantuml", false);
        assertThat(plain.getBody()).startsWith("@startuml").doesNotContain("#C98A0B");
      }));
    }

    @Test
    void anUnknownFormatIsABadRequest() {
      service("orders").run(orders -> {
        var r = orders.getBean(PulseTopologyEndpoint.class).diagram("visio", null);
        assertThat(r.getStatus()).isEqualTo(400);
        assertThat(r.getBody()).contains("MERMAID");
      });
    }
  }

  @Nested
  class Configuration {
    @Test
    void aSigningKeyIsMandatory() {
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(PulseAutoConfiguration.class))
          .withPropertyValues("spring.application.name=orders")
          .withBean(ProbeTransport.class, () -> broker.transport("orders"))
          .run(ctx -> assertThat(ctx.getStartupFailure())
              .hasStackTraceContaining("pulse.signing-key"));
    }

    @Test
    void canBeSwitchedOff() {
      service("orders").withPropertyValues("pulse.enabled=false")
          .run(ctx -> assertThat(ctx).doesNotHaveBean(Pulse.class));
    }

    @Test
    void anExplicitServiceNameWinsOverTheApplicationName() {
      service("whatever").withPropertyValues("pulse.service=orders").run(ctx ->
          assertThat(ctx.getBean(Pulse.class).current().routes())
              .extracting(r -> r.route().value()).contains("order-flow"));
    }
  }
}
