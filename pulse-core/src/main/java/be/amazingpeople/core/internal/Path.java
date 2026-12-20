package be.amazingpeople.core.internal;

import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.Lane;
import be.amazingpeople.core.api.Names;
import be.amazingpeople.core.api.Route;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.spi.ProbeLane;
import java.time.Duration;
import java.util.List;

/** A route (or local self-loop) as the engine sees it: physical lanes plus time budget. */
record Path(RouteId id, String origin, List<ProbeLane> lanes, Duration timeout, Duration slo,
    boolean local) {

  Path {
    lanes = List.copyOf(lanes);
  }

  static Path of(Route route) {
    return new Path(
        route.id(),
        route.origin(),
        route.hops().stream()
            .map(h -> new ProbeLane(h.endpoint(), h.lane() == Lane.SHADOW
                ? ProbeLane.Mode.SHADOW : ProbeLane.Mode.IN_BAND, h.consumer()))
            .toList(),
        route.timeout(),
        route.latencySlo(),
        false);
  }

  static Path local(Endpoint endpoint, String self, Duration timeout) {
    return new Path(
        localId(endpoint),
        self,
        List.of(new ProbeLane(endpoint, ProbeLane.Mode.LOCAL, self)),
        timeout,
        timeout,
        true);
  }

  static RouteId localId(Endpoint endpoint) {
    return new RouteId(Names.RESERVED_PREFIX + "local." + endpoint.name());
  }

  int lastHop() {
    return lanes.size() - 1;
  }

  String describe(int hop) {
    ProbeLane lane = lanes.get(hop);
    return "hop " + hop + " (" + lane.endpoint().name() + " -> " + lane.owner() + ")";
  }
}
