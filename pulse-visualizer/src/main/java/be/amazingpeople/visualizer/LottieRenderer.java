package be.amazingpeople.visualizer;

import be.amazingpeople.core.api.Lane;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.visualizer.Graph.Health;
import be.amazingpeople.visualizer.Graph.Kind;
import be.amazingpeople.visualizer.Graph.Node;
import be.amazingpeople.visualizer.Graph.RouteLane;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Lottie (bodymovin 5.x) animation: one lane per route, a probe dot travelling it. A healthy
 * route's probe reaches the last service; a broken route's probe stops at the failed hop, where a
 * red ring pulses. Text uses a system font ({@code fOrigin: "n"}), so players without text support
 * show the shapes only (F-21).
 */
final class LottieRenderer {
  static final int FPS = 30;
  static final int SEGMENT = 20; // frames per leg
  static final int COL = 230;
  static final int ROW = 150;
  static final int TOP = 90;
  static final int MARGIN = 60;
  static final int BOX_W = 180;
  static final int BOX_H = 84;
  /** Labels sit above a node's centre; probes, edges and rings travel this far below it. */
  static final int TRACK = 18;
  static final int LABEL = -6;
  static final String FONT = "Arial";
  private static final Pattern HEX_COLOUR = Pattern.compile("#[0-9A-Fa-f]{6}");
  static final double[] INK = rgb("#1B1F27");
  static final double[] MUTED = rgb("#555B66");

  private final List<Map<String, Object>> layers = new ArrayList<>();
  private final int op;

  private LottieRenderer(int op) {
    this.op = op;
  }

  static String render(Graph g) {
    int longest = 1;
    for (RouteLane lane : g.routes()) {
      longest = Math.max(longest, lane.path().size());
    }
    int rows = Math.max(1, g.routes().size());
    int width = 2 * MARGIN + (longest - 1) * COL + BOX_W;
    int height = TOP + rows * ROW + MARGIN / 2;
    int op = Math.max(60, longest * SEGMENT + 30);
    LottieRenderer r = new LottieRenderer(op);

    // Lottie draws the first layer on top: dots, rings, texts, nodes, edges.
    List<Runnable> dots = new ArrayList<>();
    List<Runnable> texts = new ArrayList<>();
    List<Runnable> shapes = new ArrayList<>();
    texts.add(() -> r.text("title", "bunny-hop topology", MARGIN, 52, 26, 0, INK));
    if (g.routes().isEmpty()) {
      texts.add(() -> r.text("empty", "no routes configured", MARGIN, TOP + 40, 20, 0, MUTED));
    }
    for (int row = 0; row < g.routes().size(); row++) {
      RouteLane lane = g.routes().get(row);
      int y = TOP + row * ROW + ROW / 2 + 10;
      int rowTop = TOP + row * ROW;
      texts.add(() -> r.text("route:" + lane.route(), lane.route(), MARGIN, rowTop + 18, 16, 0, MUTED));
      List<double[]> centres = new ArrayList<>();
      for (int k = 0; k < lane.path().size(); k++) {
        Node n = lane.path().get(k);
        double x = MARGIN + BOX_W / 2.0 + k * COL;
        centres.add(new double[] {x, y + TRACK});
        texts.add(() -> r.text("label:" + lane.route() + ":" + n.label(), n.label(), x, y + LABEL, 18, 2,
            INK));
        shapes.add(() -> r.node(lane.route() + ":" + n.label(), n.kind(), x, y));
      }
      List<Graph.Edge> edges = g.edges().stream().filter(e -> e.route().equals(lane.route())).toList();
      for (int k = 0; k + 1 < centres.size(); k++) {
        Graph.Edge e = edges.get(k);
        double[] a = centres.get(k);
        double[] b = centres.get(k + 1);
        shapes.add(() -> r.edge(lane.route() + "#" + e.hop() + (e.publish() ? ":pub" : ":sub"),
            a[0] + BOX_W / 2.0, b[0] - BOX_W / 2.0, a[1], e.health(), e.lane() == Lane.SHADOW));
      }
      int stopAt = lane.failedAtHop() == RouteHealth.NO_FAILED_HOP || lane.health() == Health.UP
          ? centres.size() - 1 : Math.min(centres.size() - 1, 1 + 2 * lane.failedAtHop());
      List<double[]> travelled = centres.subList(0, stopAt + 1);
      dots.add(() -> r.probe(lane.route(), travelled, lane.health()));
      if (stopAt < centres.size() - 1) {
        double[] at = centres.get(stopAt);
        dots.add(() -> r.ring(lane.route(), at, stopAt * SEGMENT));
      }
    }
    dots.forEach(Runnable::run);
    texts.forEach(Runnable::run);
    shapes.forEach(Runnable::run);

    Map<String, Object> doc = new LinkedHashMap<>();
    doc.put("v", "5.12.2");
    doc.put("fr", FPS);
    doc.put("ip", 0);
    doc.put("op", op);
    doc.put("w", width);
    doc.put("h", height);
    doc.put("nm", "bunny-hop topology");
    doc.put("ddd", 0);
    doc.put("assets", List.of());
    doc.put("fonts", Map.of("list", List.of(map("fName", FONT, "fFamily", FONT, "fStyle", "Regular",
        "ascent", 72, "fOrigin", "n"))));
    doc.put("layers", r.layers);
    return Json.write(doc);
  }

  // ------------------------------------------------------------- layers

  private void node(String name, Kind kind, double x, double y) {
    double[] fill = switch (kind) {
      case SERVICE -> rgb("#FFFFFF");
      case QUEUE -> rgb("#F7E3D6");
      case STREAM -> rgb("#D7EEE8");
    };
    int radius = switch (kind) {
      case SERVICE -> BOX_H / 2;
      case QUEUE -> 8;
      case STREAM -> 20;
    };
    Map<String, Object> rect = map("ty", "rc", "d", 1, "s", still(List.of(BOX_W, BOX_H)),
        "p", still(List.of(0, 0)), "r", still(radius));
    shapeLayer("node:" + name, still3(x, y), List.of(rect, fill(fill), stroke(INK, 2, false)));
  }

  private void edge(String name, double x0, double x1, double y, Health health, boolean dashed) {
    double[] c = rgb(health.hex);
    Map<String, Object> line = map("ty", "sh", "ks", still(map("i", List.of(List.of(0, 0), List.of(0, 0)),
        "o", List.of(List.of(0, 0), List.of(0, 0)), "v", List.of(List.of(x0, y), List.of(x1 - 10, y)),
        "c", false)));
    Map<String, Object> head = map("ty", "sh", "ks", still(map("i", zeros(3), "o", zeros(3),
        "v", List.of(List.of(x1 - 12, y - 7), List.of(x1, y), List.of(x1 - 12, y + 7)), "c", true)));
    shapeLayer("edge:" + name, still3(0, 0), List.of(line, stroke(c, 3, dashed)));
    shapeLayer("arrow:" + name, still3(0, 0), List.of(head, fill(c)));
  }

  private void probe(String route, List<double[]> points, Health health) {
    List<Object> keys = new ArrayList<>();
    for (int i = 0; i < points.size(); i++) {
      Map<String, Object> k = map("t", i * SEGMENT, "s", List.of(points.get(i)[0], points.get(i)[1], 0));
      if (i < points.size() - 1) {
        k.put("i", map("x", 0.4, "y", 1));
        k.put("o", map("x", 0.6, "y", 0));
      }
      keys.add(k);
    }
    Map<String, Object> dot = map("ty", "el", "d", 1, "s", still(List.of(20, 20)), "p", still(List.of(0, 0)));
    Map<String, Object> ks = transform(map("a", 1, "k", keys), still(List.of(100, 100, 100)), still(100));
    shapeLayer("probe:" + route, ks, List.of(dot, fill(rgb(health.hex)), stroke(rgb("#FFFFFF"), 3, false)));
  }

  private void ring(String route, double[] at, int arrival) {
    int end = op; // the dot arrives before the animation ends (op = path * SEGMENT + 30)
    Map<String, Object> scale = map("a", 1, "k", List.of(
        map("t", arrival, "s", List.of(100, 100, 100), "i", map("x", List.of(0.3, 0.3, 0.3), "y", List.of(1, 1, 1)),
            "o", map("x", List.of(0.7, 0.7, 0.7), "y", List.of(0, 0, 0))),
        map("t", end, "s", List.of(260, 260, 100))));
    Map<String, Object> opacity = map("a", 1, "k", List.of(
        map("t", 0, "s", List.of(0), "h", 1), // hidden until the probe gets there
        map("t", arrival, "s", List.of(100), "i", map("x", List.of(0.3), "y", List.of(1)),
            "o", map("x", List.of(0.7), "y", List.of(0))),
        map("t", end, "s", List.of(0))));
    Map<String, Object> circle = map("ty", "el", "d", 1, "s", still(List.of(34, 34)), "p", still(List.of(0, 0)));
    shapeLayer("break:" + route, transform(still(List.of(at[0], at[1], 0)), scale, opacity),
        List.of(circle, stroke(rgb(Health.DOWN.hex), 4, false)));
  }

  private void text(String name, String text, double x, double y, int size, int justify, double[] colour) {
    Map<String, Object> style = map("s", size, "f", FONT, "t", text, "j", justify, "tr", 0,
        "lh", size * 1.2, "ls", 0, "fc", List.of(colour[0], colour[1], colour[2]));
    Map<String, Object> t = map("d", map("k", List.of(map("s", style, "t", 0))), "p", Map.of(),
        "m", map("g", 1, "a", still(List.of(0, 0))), "a", List.of());
    Map<String, Object> layer = base(5, "text:" + name, still3(x, y));
    layer.put("t", t);
    layers.add(layer);
  }

  private void shapeLayer(String name, Map<String, Object> ks, List<Map<String, Object>> items) {
    List<Object> it = new ArrayList<>(items);
    it.add(map("ty", "tr", "p", still(List.of(0, 0)), "a", still(List.of(0, 0)),
        "s", still(List.of(100, 100)), "r", still(0), "o", still(100)));
    Map<String, Object> layer = base(4, name, ks);
    layer.put("shapes", List.of(map("ty", "gr", "nm", name, "it", it)));
    layers.add(layer);
  }

  private Map<String, Object> base(int type, String name, Map<String, Object> ks) {
    Map<String, Object> l = map("ddd", 0, "ind", layers.size() + 1, "ty", type, "nm", name, "sr", 1);
    l.put("ks", ks);
    l.put("ao", 0);
    l.put("ip", 0);
    l.put("op", op);
    l.put("st", 0);
    l.put("bm", 0);
    return l;
  }

  // ------------------------------------------------------------- helpers

  private static Map<String, Object> fill(double[] c) {
    return map("ty", "fl", "c", still(List.of(c[0], c[1], c[2], 1.0)), "o", still(100), "r", 1);
  }

  private static Map<String, Object> stroke(double[] c, int width, boolean dashed) {
    Map<String, Object> s = map("ty", "st", "c", still(List.of(c[0], c[1], c[2], 1.0)), "o", still(100),
        "w", still(width), "lc", 2, "lj", 2);
    if (dashed) {
      s.put("d", List.of(map("n", "d", "nm", "dash", "v", still(10)), map("n", "g", "nm", "gap", "v", still(8))));
    }
    return s;
  }

  private static Map<String, Object> still3(double x, double y) {
    return transform(still(List.of(x, y, 0)), still(List.of(100, 100, 100)), still(100));
  }

  private static Map<String, Object> transform(Object p, Object s, Object o) {
    return map("o", o, "r", still(0), "p", p, "a", still(List.of(0, 0, 0)), "s", s);
  }

  private static Map<String, Object> still(Object k) {
    return map("a", 0, "k", k);
  }

  private static List<Object> zeros(int n) {
    List<Object> out = new ArrayList<>();
    for (int i = 0; i < n; i++) {
      out.add(List.of(0, 0));
    }
    return out;
  }

  /** {@code #RRGGBB} as red, green and blue fractions of 1. */
  static double[] rgb(String hex) {
    if (!HEX_COLOUR.matcher(hex).matches()) {
      throw new IllegalArgumentException("colour must be #RRGGBB, was '" + hex + "'");
    }
    int v = Integer.parseInt(hex.substring(1), 16); // cannot fail: six hex digits
    return new double[] {((v >> 16) & 0xFF) / 255.0, ((v >> 8) & 0xFF) / 255.0, (v & 0xFF) / 255.0};
  }

  /** An ordered map from alternating keys (strings) and values. */
  static Map<String, Object> map(Object... kv) {
    if (kv.length % 2 != 0) {
      throw new IllegalArgumentException("expected key/value pairs, got " + kv.length + " items");
    }
    Map<String, Object> m = new LinkedHashMap<>();
    for (int i = 0; i < kv.length; i += 2) {
      if (!(kv[i] instanceof String key)) {
        throw new IllegalArgumentException("key at position " + i + " is not a string: " + kv[i]);
      }
      m.put(key, kv[i + 1]);
    }
    return m;
  }
}
