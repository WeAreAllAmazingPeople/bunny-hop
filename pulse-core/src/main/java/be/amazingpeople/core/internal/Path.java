package be.amazingpeople.core.internal;

import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.Lane;
import be.amazingpeople.core.api.Names;
import be.amazingpeople.core.api.Route;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.spi.ProbeLane;
import java.time.Duration;
import java.util.ArrayList;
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

  /**
   * What a successful probe of this path leaves open, for the verdict to say so (F-41); empty if
   * nothing. The broker offers no way to inspect a binding or to tell a stream's readers apart.
   */
  String notProven() {
    if (local) {
      return "";
    }
    List<String> gaps = new ArrayList<>();
    for (ProbeLane lane : lanes) {
      Endpoint e = lane.endpoint();
      if (lane.mode() == ProbeLane.Mode.SHADOW && e.exchange() != null) {
        gaps.add("routing " + e.exchange() + " -> " + e.name());
      }
      if (e.kind() == Endpoint.Kind.STREAM) {
        gaps.add("business reader of " + e.name());
      }
    }
    return gaps.isEmpty() ? "" : "; not proven: " + String.join(", ", gaps);
  }

  int lastHop() {
    return lanes.size() - 1;
  }

  String describe(int hop) {
    ProbeLane lane = lanes.get(hop);
    return "hop " + hop + " (" + lane.endpoint().name() + " -> " + lane.owner() + ")";
  }
}
