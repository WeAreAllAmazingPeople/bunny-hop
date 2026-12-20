package be.amazingpeople.core.api;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * All routes of the system. Shared by every service; each service derives its own role from it
 * (origin of some routes, relay of some hops). A {@code Topology} is always consistent.
 */
public record Topology(List<Route> routes) {

  public Topology {
    routes = List.copyOf(routes);
    Set<RouteId> ids = new LinkedHashSet<>();
    Map<String, Hop> firstUse = new HashMap<>();
    for (Route route : routes) {
      if (!ids.add(route.id())) {
        throw new IllegalArgumentException("duplicate route id " + route.id());
      }
      for (Hop hop : route.hops()) {
        checkConsistent(firstUse.computeIfAbsent(hop.endpoint().name(), n -> hop), hop);
      }
    }
  }

  private static void checkConsistent(Hop first, Hop hop) {
    String name = hop.endpoint().name();
    if (first.endpoint().kind() != hop.endpoint().kind()) {
      throw new IllegalArgumentException("endpoint " + name + " is declared both as queue and stream");
    }
    if (first.lane() != hop.lane()) {
      throw new IllegalArgumentException("endpoint " + name + " is probed on more than one lane");
    }
    if (hop.endpoint().kind() == Endpoint.Kind.QUEUE && !first.consumer().equals(hop.consumer())) {
      throw new IllegalArgumentException(
          "queue " + name + " is consumed by " + first.consumer() + " and " + hop.consumer());
    }
  }

  public static Topology of(Route... routes) {
    return new Topology(List.of(routes));
  }

  public Optional<Route> route(RouteId id) {
    return routes.stream().filter(r -> r.id().equals(id)).findFirst();
  }

  public List<Route> routesOriginatedBy(String service) {
    return routes.stream().filter(r -> r.origin().equals(service)).toList();
  }

  public List<Hop> hopsConsumedBy(String service) {
    Set<Hop> hops = new LinkedHashSet<>();
    for (Route route : routes) {
      for (Hop hop : route.hops()) {
        if (hop.consumer().equals(service)) {
          hops.add(hop);
        }
      }
    }
    return List.copyOf(hops);
  }

  public List<Endpoint> endpointsPublishedBy(String service) {
    Set<Endpoint> out = new LinkedHashSet<>();
    for (Route route : routes) {
      List<Hop> hops = route.hops();
      if (route.origin().equals(service)) {
        out.add(hops.get(0).endpoint());
      }
      for (int i = 0; i < hops.size() - 1; i++) {
        if (hops.get(i).consumer().equals(service)) {
          out.add(hops.get(i + 1).endpoint());
        }
      }
    }
    return List.copyOf(out);
  }

  public List<Endpoint> endpointsTouchedBy(String service) {
    Set<Endpoint> out = new LinkedHashSet<>();
    hopsConsumedBy(service).forEach(h -> out.add(h.endpoint()));
    out.addAll(endpointsPublishedBy(service));
    return List.copyOf(out);
  }

  /** Business queues this service consumes in-band; each needs a probe guard on its consumer. */
  public List<Endpoint> inBandQueuesConsumedBy(String service) {
    List<Endpoint> out = new ArrayList<>();
    for (Hop hop : hopsConsumedBy(service)) {
      if (hop.lane() == Lane.IN_BAND && hop.endpoint().kind() == Endpoint.Kind.QUEUE) {
        out.add(hop.endpoint());
      }
    }
    return List.copyOf(out);
  }
}
