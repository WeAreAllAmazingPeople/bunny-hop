package be.amazingpeople.visualizer;

import static org.assertj.core.api.Assertions.assertThat;

import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.ExchangeType;
import be.amazingpeople.core.api.HealthReport;
import be.amazingpeople.core.api.Lane;
import be.amazingpeople.core.api.Route;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.api.Status;
import be.amazingpeople.core.api.Topology;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class DiagramsTest {
  static final Instant T = Instant.parse("2026-12-19T05:00:00Z");
  static final RouteId ORDER_FLOW = new RouteId("order-flow");
  static final RouteId INVOICE_FLOW = new RouteId("invoice-flow");

  /** The demo topology: orders -> payments (shadow, topic) -> shipping (in-band stream); payments -> shipping (in-band queue). */
  static final Topology TOPOLOGY = Topology.of(
      Route.named("order-flow").from("orders")
          .to(Endpoint.queue("payments.q").via("orders.x", "order.created", ExchangeType.TOPIC),
              "payments", Lane.SHADOW)
          .then(Endpoint.stream("shipping.s"), "shipping", Lane.IN_BAND).build(),
      Route.named("invoice-flow").from("payments")
          .to(Endpoint.queue("invoices.q"), "shipping", Lane.IN_BAND).build());

  static RouteHealth health(RouteId id, Status s, int failedAtHop) {
    return new RouteHealth(id, s, s == Status.UP ? 0 : 2, s == Status.UP ? Duration.ofMillis(9) : null,
        "d", T, failedAtHop);
  }

  /** order-flow broke at hop 1 (shipping.s); invoice-flow is fine. */
  static final HealthReport BROKEN = HealthReport.of(List.of(
      health(ORDER_FLOW, Status.DOWN, 1), health(INVOICE_FLOW, Status.UP, -1)), T);

  @Test
  void formatsKnowTheirMediaTypeAndExtension() {
    assertThat(DiagramFormat.MERMAID.mediaType()).isEqualTo("text/plain");
    assertThat(DiagramFormat.MERMAID.extension()).isEqualTo("mmd");
    assertThat(DiagramFormat.PLANTUML.extension()).isEqualTo("puml");
    assertThat(DiagramFormat.LOTTIE.mediaType()).isEqualTo("application/json");
    assertThat(DiagramFormat.LOTTIE.extension()).isEqualTo("json");
    assertThat(DiagramFormat.parse("plantuml")).isEqualTo(DiagramFormat.PLANTUML);
    assertThat(DiagramFormat.parse("Mermaid")).isEqualTo(DiagramFormat.MERMAID);
  }

  @Test
  void renderingIsDeterministic() {
    for (DiagramFormat f : DiagramFormat.values()) {
      assertThat(Diagrams.render(TOPOLOGY, BROKEN, f)).isEqualTo(Diagrams.render(TOPOLOGY, BROKEN, f));
    }
  }

  @Nested
  class Mermaid {
    final String m = Diagrams.render(TOPOLOGY, DiagramFormat.MERMAID);

    @Test
    void servicesQueuesAndStreamsHaveDistinctShapesAndAppearOnce() {
      assertThat(m).startsWith("flowchart LR");
      assertThat(m).contains("svc_orders([\"orders\"])");
      assertThat(m).contains("ep_payments_q[(\"payments.q<br/>queue\")]");
      assertThat(m).contains("ep_shipping_s{{\"shipping.s<br/>stream\"}}");
      assertThat(m.split("svc_payments\\(\\[", -1)).hasSize(2); // declared exactly once
    }

    @Test
    void shadowHopsAreDashedInBandHopsAreSolidAndLabelsNameRouteHopLaneAndExchange() {
      assertThat(m).contains("svc_orders -.->|\"order-flow #0 · shadow · via orders.x\"| ep_payments_q");
      assertThat(m).contains("ep_payments_q -.-> svc_payments");
      assertThat(m).contains("svc_payments -->|\"order-flow #1 · in-band\"| ep_shipping_s");
      assertThat(m).contains("ep_shipping_s --> svc_shipping");
      assertThat(m).contains("svc_payments -->|\"invoice-flow #0 · in-band\"| ep_invoices_q");
    }

    @Test
    void withoutHealthEveryEdgeIsNeutral() {
      assertThat(m).contains("linkStyle 0 stroke:#8A8F98");
      assertThat(m).doesNotContain("#B3342A");
    }

    @Test
    void healthColoursWorkingBrokenAndUnreachedHops() {
      String live = Diagrams.render(TOPOLOGY, BROKEN, DiagramFormat.MERMAID);
      // order-flow: hop 0 worked (edges 0,1), hop 1 broke (edges 2,3); invoice-flow UP (edges 4,5)
      assertThat(live).contains("linkStyle 0 stroke:#1E7D6B").contains("linkStyle 1 stroke:#1E7D6B")
          .contains("linkStyle 2 stroke:#B3342A").contains("linkStyle 3 stroke:#B3342A")
          .contains("linkStyle 4 stroke:#1E7D6B").contains("linkStyle 5 stroke:#1E7D6B");
    }

    @Test
    void edgesAfterTheBreakWereNeverReached() {
      Topology three = Topology.of(Route.named("r").from("a")
          .to(Endpoint.queue("q1"), "b").then(Endpoint.queue("q2"), "c")
          .then(Endpoint.queue("q3"), "d").build());
      HealthReport broken = HealthReport.of(List.of(health(new RouteId("r"), Status.DEGRADED, 1)), T);
      String live = Diagrams.render(three, broken, DiagramFormat.MERMAID);
      assertThat(live).contains("linkStyle 0 stroke:#1E7D6B")  // hop 0 ok
          .contains("linkStyle 2 stroke:#C98A0B")                // hop 1 degraded
          .contains("linkStyle 4 stroke:#8A8F98");               // hop 2 not reached
    }

    @Test
    void slowRoutesAreDegradedEverywhere() {
      HealthReport slow = HealthReport.of(List.of(health(INVOICE_FLOW, Status.DEGRADED, -1)), T);
      String live = Diagrams.render(TOPOLOGY, slow, DiagramFormat.MERMAID);
      assertThat(live).contains("linkStyle 4 stroke:#C98A0B").contains("linkStyle 5 stroke:#C98A0B")
          .contains("linkStyle 0 stroke:#8A8F98"); // order-flow not in the report: neutral
    }

    @Test
    void anEmptyTopologySaysSo() {
      assertThat(Diagrams.render(Topology.of(), DiagramFormat.MERMAID))
          .contains("empty[\"no routes configured\"]");
    }

    @Test
    void identifiersAreSanitised() {
      Topology odd = Topology.of(Route.named("r").from("my-svc")
          .to(Endpoint.queue("a.b-c_d"), "other.svc").build());
      String out = Diagrams.render(odd, DiagramFormat.MERMAID);
      assertThat(out).contains("svc_my_svc").contains("ep_a_b_c_d").contains("svc_other_svc");
    }
  }

  @Nested
  class PlantUml {
    final String p = Diagrams.render(TOPOLOGY, BROKEN, DiagramFormat.PLANTUML);

    @Test
    void isACompletePlantUmlDocument() {
      assertThat(p).startsWith("@startuml").endsWith("@enduml\n").contains("left to right direction");
    }

    @Test
    void usesQueueAndCollectionsShapes() {
      assertThat(p).contains("rectangle \"orders\" as svc_orders")
          .contains("queue \"payments.q\" as ep_payments_q")
          .contains("collections \"shipping.s\\n(stream)\" as ep_shipping_s");
    }

    @Test
    void arrowsCarryColourAndLaneStyle() {
      assertThat(p).contains("svc_orders -[#1E7D6B,dashed]-> ep_payments_q : order-flow #0\\nshadow · via orders.x")
          .contains("svc_payments -[#B3342A]-> ep_shipping_s : order-flow #1\\nin-band")
          .contains("ep_shipping_s -[#B3342A]-> svc_shipping");
    }

    @Test
    void hasALegend() {
      assertThat(p).contains("legend right").contains("dashed = shadow").contains("endlegend");
    }

    @Test
    void emptyTopology() {
      assertThat(Diagrams.render(Topology.of(), DiagramFormat.PLANTUML)).contains("no routes configured");
    }
  }

  @Nested
  class Lottie {
    final JsonMapper json = JsonMapper.builder().build();
    final JsonNode doc = json.readTree(Diagrams.render(TOPOLOGY, BROKEN, DiagramFormat.LOTTIE));

    JsonNode layer(String name) {
      for (JsonNode l : doc.get("layers")) {
        if (l.get("nm").asString().equals(name)) {
          return l;
        }
      }
      throw new AssertionError("no layer " + name);
    }

    List<String> names() {
      List<String> out = new ArrayList<>();
      doc.get("layers").forEach(l -> out.add(l.get("nm").asString()));
      return out;
    }

    @Test
    void isAWellFormedLottieDocument() {
      assertThat(doc.get("v").asString()).startsWith("5.");
      assertThat(doc.get("fr").asInt()).isEqualTo(30);
      assertThat(doc.get("ip").asInt()).isZero();
      assertThat(doc.get("op").asInt()).isPositive();
      assertThat(doc.get("w").asInt()).isPositive();
      assertThat(doc.get("h").asInt()).isPositive();
      assertThat(doc.get("fonts").get("list").get(0).get("fOrigin").asString()).isEqualTo("n");
      for (JsonNode l : doc.get("layers")) {
        assertThat(l.has("ty") && l.has("ks") && l.has("ip") && l.has("op") && l.has("ind")).isTrue();
        assertThat(l.get("op").asInt()).isEqualTo(doc.get("op").asInt());
      }
    }

    @Test
    void oneLanePerRouteWithLabelledNodes() {
      List<String> texts = new ArrayList<>();
      doc.get("layers").forEach(l -> {
        if (l.get("ty").asInt() == 5) {
          texts.add(l.get("t").get("d").get("k").get(0).get("s").get("t").asString());
        }
      });
      assertThat(texts).contains("order-flow", "invoice-flow", "orders", "payments.q", "payments",
          "shipping.s", "shipping", "invoices.q");
      assertThat(doc.get("h").asInt()).isGreaterThan(2 * 100);
    }

    @Test
    void aHealthyRoutesProbeTravelsTheWholePathInGreen() {
      JsonNode dot = layer("probe:invoice-flow");
      assertThat(dot.get("ks").get("p").get("a").asInt()).isEqualTo(1);
      assertThat(dot.get("ks").get("p").get("k")).hasSize(3); // payments, invoices.q, shipping
      assertThat(names()).doesNotContain("break:invoice-flow");
      assertThat(fill(dot)).containsExactly(0.118, 0.49, 0.42, 1.0);
    }

    @Test
    void aBrokenRoutesProbeStopsAtTheFailedHopWhereARedRingPulses() {
      JsonNode dot = layer("probe:order-flow");
      // orders -> payments.q -> payments -> shipping.s (hop 1's endpoint), never reaches shipping
      assertThat(dot.get("ks").get("p").get("k")).hasSize(4);
      assertThat(fill(dot)).containsExactly(0.702, 0.204, 0.165, 1.0);
      JsonNode ring = layer("break:order-flow");
      assertThat(ring.get("ks").get("s").get("a").asInt()).isEqualTo(1);
      assertThat(ring.get("ks").get("o").get("a").asInt()).isEqualTo(1);
    }

    @Test
    void withoutHealthProbesAreGrey() {
      JsonNode plain = json.readTree(Diagrams.render(TOPOLOGY, DiagramFormat.LOTTIE));
      for (JsonNode l : plain.get("layers")) {
        if (l.get("nm").asString().startsWith("probe:")) {
          assertThat(fill(l)).containsExactly(0.541, 0.561, 0.596, 1.0);
        }
      }
    }

    @Test
    void emptyTopologyStillRenders() {
      JsonNode empty = json.readTree(Diagrams.render(Topology.of(), DiagramFormat.LOTTIE));
      assertThat(empty.get("layers")).isNotEmpty();
    }

    List<Double> fill(JsonNode shapeLayer) {
      for (JsonNode item : shapeLayer.get("shapes").get(0).get("it")) {
        if (item.get("ty").asString().equals("fl")) {
          List<Double> c = new ArrayList<>();
          item.get("c").get("k").forEach(v -> c.add(Math.round(v.asDouble() * 1000) / 1000.0));
          return c;
        }
      }
      throw new AssertionError("no fill");
    }
  }
}
