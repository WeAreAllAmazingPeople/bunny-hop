package be.amazingpeople.visualizer;

import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.HealthReport;
import be.amazingpeople.core.api.Hop;
import be.amazingpeople.core.api.Lane;
import be.amazingpeople.core.api.Route;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.Status;
import be.amazingpeople.core.api.Topology;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Format-neutral picture of a topology: nodes, edges and what the latest probes proved. */
record Graph(List<Node> nodes, List<Edge> edges, List<RouteLane> routes) {

  /** Colours of what a probe proved about an edge or a route. */
  enum Health {
    NEUTRAL("#8A8F98"),
    UP("#1E7D6B"),
    DEGRADED("#C98A0B"),
    DOWN("#B3342A");

    final String hex;

    Health(String hex) {
      this.hex = hex;
    }

    static Health of(Status status) {
      return switch (status) {
        case UP -> UP;
        case DEGRADED -> DEGRADED;
        case DOWN -> DOWN;
        case UNKNOWN -> NEUTRAL;
      };
    }
  }

  enum Kind {
    SERVICE,
    QUEUE,
    STREAM
  }

  record Node(String id, String label, Kind kind) {}

  record Edge(Node from, Node to, String route, int hop, boolean publish, Lane lane,
      @Nullable String exchange, Health health) {}

  /** One route as a lane: its nodes in travel order, its overall colour and where it broke. */
  record RouteLane(String route, List<Node> path, Health health, int failedAtHop) {}

  static Graph of(Topology topology, @Nullable HealthReport report) {
    Map<String, Node> nodes = new LinkedHashMap<>();
    List<Edge> edges = new ArrayList<>();
    List<RouteLane> lanes = new ArrayList<>();
    for (Route route : topology.routes()) {
      @Nullable RouteHealth rh = report == null ? null : report.route(route.id()).orElse(null);
      Node previous = service(nodes, route.origin());
      List<Node> path = new ArrayList<>(List.of(previous));
      for (int i = 0; i < route.hops().size(); i++) {
        Hop hop = route.hops().get(i);
        Node endpoint = endpoint(nodes, hop.endpoint());
        Node consumer = service(nodes, hop.consumer());
        Health h = hopHealth(rh, i);
        String id = route.id().value();
        edges.add(new Edge(previous, endpoint, id, i, true, hop.lane(), hop.endpoint().exchange(), h));
        edges.add(new Edge(endpoint, consumer, id, i, false, hop.lane(), null, h));
        path.add(endpoint);
        path.add(consumer);
        previous = consumer;
      }
      lanes.add(new RouteLane(route.id().value(), path,
          rh == null ? Health.NEUTRAL : Health.of(rh.status()),
          rh == null ? RouteHealth.NO_FAILED_HOP : rh.failedAtHop()));
    }
    return new Graph(List.copyOf(nodes.values()), edges, lanes);
  }

  /** Hops before the break worked; the broken hop takes the route's colour; later hops were not reached. */
  private static Health hopHealth(@Nullable RouteHealth rh, int hop) {
    if (rh == null) {
      return Health.NEUTRAL;
    }
    Health route = Health.of(rh.status());
    int failed = rh.failedAtHop(); // only DEGRADED or DOWN verdicts ever carry one
    if (failed == RouteHealth.NO_FAILED_HOP) {
      return route;
    }
    if (hop < failed) {
      return Health.UP;
    }
    return hop == failed ? route : Health.NEUTRAL;
  }

  private static Node service(Map<String, Node> nodes, String name) {
    return nodes.computeIfAbsent("svc:" + name, k -> new Node("svc_" + id(name), name, Kind.SERVICE));
  }

  private static Node endpoint(Map<String, Node> nodes, Endpoint e) {
    Kind kind = e.kind() == Endpoint.Kind.STREAM ? Kind.STREAM : Kind.QUEUE;
    return nodes.computeIfAbsent("ep:" + e.name(), k -> new Node("ep_" + id(e.name()), e.name(), kind));
  }

  static String id(String name) {
    return name.replaceAll("[^A-Za-z0-9]", "_");
  }

  static String laneName(Lane lane) {
    return lane == Lane.SHADOW ? "shadow" : "in-band";
  }

  /** "order-flow #0 · shadow · via orders.x" */
  static String label(Edge e) {
    return e.route() + " #" + e.hop() + " · " + laneName(e.lane())
        + (e.exchange() == null ? "" : " · via " + e.exchange());
  }
}
