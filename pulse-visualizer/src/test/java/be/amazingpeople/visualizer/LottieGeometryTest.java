package be.amazingpeople.visualizer;

import static be.amazingpeople.visualizer.DiagramsTest.BROKEN;
import static be.amazingpeople.visualizer.DiagramsTest.TOPOLOGY;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Pins the drawing itself: where things are, when the probe gets there, how lanes look. */
class LottieGeometryTest {
  // order-flow row: orders, payments.q, payments, shipping.s, shipping at x = 150 + k * 230, y = 175
  // invoice-flow row: payments, invoices.q, shipping at y = 325
  // labels sit above centre (baseline y - 6); probes, edges and rings run below it (y + 18)
  final JsonNode doc = JsonMapper.builder().build()
      .readTree(Diagrams.render(TOPOLOGY, BROKEN, DiagramFormat.LOTTIE));

  JsonNode layer(String name) {
    for (JsonNode l : doc.get("layers")) {
      if (l.get("nm").asString().equals(name)) {
        return l;
      }
    }
    throw new AssertionError("no layer " + name);
  }

  static List<Double> nums(JsonNode array) {
    List<Double> out = new ArrayList<>();
    array.forEach(v -> out.add(v.asDouble()));
    return out;
  }

  JsonNode item(JsonNode layer, String type) {
    for (JsonNode i : layer.get("shapes").get(0).get("it")) {
      if (i.get("ty").asString().equals(type)) {
        return i;
      }
    }
    throw new AssertionError("no " + type);
  }

  @Test
  void canvasAndTimingFollowTheLongestRoute() {
    assertThat(doc.get("w").asInt()).isEqualTo(1220); // 2*60 + 4*230 + 180
    assertThat(doc.get("h").asInt()).isEqualTo(420);  // 90 + 2*150 + 30
    assertThat(doc.get("op").asInt()).isEqualTo(130); // 5 nodes * 20 frames + 30 hold
  }

  @Test
  void layersAreNumberedFromOneInDrawingOrderProbesOnTop() {
    JsonNode layers = doc.get("layers");
    for (int i = 0; i < layers.size(); i++) {
      assertThat(layers.get(i).get("ind").asInt()).isEqualTo(i + 1);
    }
    assertThat(layers.get(0).get("nm").asString()).startsWith("probe:");
    assertThat(layers.get(layers.size() - 1).get("nm").asString()).startsWith("arrow:");
  }

  @Test
  void nodesSitOnAGridAndShowTheirKind() {
    assertThat(nums(layer("node:order-flow:orders").get("ks").get("p").get("k")))
        .containsExactly(150.0, 175.0, 0.0);
    assertThat(nums(layer("node:order-flow:shipping").get("ks").get("p").get("k")))
        .containsExactly(1070.0, 175.0, 0.0);
    assertThat(nums(layer("node:invoice-flow:invoices.q").get("ks").get("p").get("k")))
        .containsExactly(380.0, 325.0, 0.0);
    assertThat(item(layer("node:order-flow:orders"), "rc").get("r").get("k").asInt()).isEqualTo(42);
    assertThat(item(layer("node:order-flow:payments.q"), "rc").get("r").get("k").asInt()).isEqualTo(8);
    assertThat(item(layer("node:order-flow:shipping.s"), "rc").get("r").get("k").asInt()).isEqualTo(20);
    assertThat(nums(item(layer("node:order-flow:payments.q"), "rc").get("s").get("k")))
        .containsExactly(180.0, 84.0);
    assertThat(nums(item(layer("node:order-flow:shipping.s"), "fl").get("c").get("k")).get(0))
        .isCloseTo(0.843, org.assertj.core.data.Offset.offset(0.001));
  }

  @Test
  void edgesRunBetweenBoxesWithLaneStyleAndHopColour() {
    JsonNode shadow = layer("edge:order-flow#0:pub");
    JsonNode v = item(shadow, "sh").get("ks").get("k").get("v");
    assertThat(nums(v.get(0))).containsExactly(240.0, 193.0);  // 150 + 90, on the probe track
    assertThat(nums(v.get(1))).containsExactly(280.0, 193.0);  // 380 - 90 - 10
    assertThat(item(shadow, "st").has("d")).isTrue();
    assertThat(nums(item(shadow, "st").get("c").get("k")).get(0)).isCloseTo(0.118,
        org.assertj.core.data.Offset.offset(0.001)); // hop 0 worked: green
    JsonNode inBand = layer("edge:order-flow#1:sub");
    assertThat(item(inBand, "st").has("d")).isFalse();
    assertThat(nums(item(inBand, "st").get("c").get("k")).get(0)).isCloseTo(0.702,
        org.assertj.core.data.Offset.offset(0.001)); // hop 1 broke: red
    JsonNode head = item(layer("arrow:order-flow#0:pub"), "sh").get("ks").get("k");
    assertThat(head.get("c").asBoolean()).isTrue();
    assertThat(nums(head.get("v").get(1))).containsExactly(290.0, 193.0); // tip at the next box
    assertThat(head.get("v")).hasSize(3);
    assertThat(head.get("i")).hasSize(3);
  }

  @Test
  void theProbeArrivesAtEachNodeEveryTwentyFramesWithEasingBetween() {
    JsonNode k = layer("probe:order-flow").get("ks").get("p").get("k");
    for (int i = 0; i < k.size(); i++) {
      assertThat(k.get(i).get("t").asInt()).isEqualTo(i * 20);
      assertThat(k.get(i).get("s").get(0).asDouble()).isEqualTo(150 + i * 230);
      assertThat(k.get(i).get("s").get(1).asDouble()).isEqualTo(193);
      assertThat(k.get(i).has("i")).isEqualTo(i < k.size() - 1);
    }
  }

  @Test
  void theBreakRingPulsesFromArrivalToTheEndAtTheFailedEndpoint() {
    JsonNode ring = layer("break:order-flow");
    assertThat(nums(ring.get("ks").get("p").get("k"))).containsExactly(840.0, 193.0, 0.0);
    JsonNode scale = ring.get("ks").get("s").get("k");
    assertThat(scale.get(0).get("t").asInt()).isEqualTo(60); // 3 legs * 20
    assertThat(scale.get(1).get("t").asInt()).isEqualTo(130);
    assertThat(nums(scale.get(1).get("s"))).containsExactly(260.0, 260.0, 100.0);
    JsonNode opacity = ring.get("ks").get("o").get("k");
    // invisible (held at 0) until the probe arrives, then fades out while it grows
    assertThat(opacity.get(0).get("t").asInt()).isZero();
    assertThat(opacity.get(0).get("h").asInt()).isEqualTo(1);
    assertThat(nums(opacity.get(0).get("s"))).containsExactly(0.0);
    assertThat(opacity.get(1).get("t").asInt()).isEqualTo(60);
    assertThat(nums(opacity.get(1).get("s"))).containsExactly(100.0);
    assertThat(nums(opacity.get(2).get("s"))).containsExactly(0.0);
  }

  @Test
  void labelsAreCentredOnTheirNodeAndRouteNamesLeftAligned() {
    JsonNode label = layer("text:label:order-flow:payments");
    assertThat(nums(label.get("ks").get("p").get("k"))).containsExactly(610.0, 169.0, 0.0);
    JsonNode style = label.get("t").get("d").get("k").get(0).get("s");
    assertThat(style.get("j").asInt()).isEqualTo(2);
    assertThat(style.get("s").asInt()).isEqualTo(18);
    assertThat(style.get("lh").asDouble()).isCloseTo(21.6, org.assertj.core.data.Offset.offset(0.01));
    JsonNode route = layer("text:route:invoice-flow");
    assertThat(nums(route.get("ks").get("p").get("k"))).containsExactly(60.0, 258.0, 0.0);
    assertThat(route.get("t").get("d").get("k").get(0).get("s").get("j").asInt()).isZero();
    assertThat(layer("text:title").get("t").get("d").get("k").get(0).get("s").get("t").asString())
        .isEqualTo("bunny-hop topology");
  }

  @Test
  void anEmptyTopologyHasATitleAndAHint() {
    JsonNode empty = JsonMapper.builder().build()
        .readTree(Diagrams.render(be.amazingpeople.core.api.Topology.of(), DiagramFormat.LOTTIE));
    List<String> names = new ArrayList<>();
    empty.get("layers").forEach(l -> names.add(l.get("nm").asString()));
    assertThat(names).containsExactly("text:title", "text:empty");
    assertThat(empty.get("op").asInt()).isEqualTo(60);
  }
}
