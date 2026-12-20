package be.amazingpeople.core.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Verdicts for a set of routes; {@code status} is the worst of them (UP when empty). */
public record HealthReport(Status status, List<RouteHealth> routes, Instant at) {

  public HealthReport {
    routes = List.copyOf(routes);
  }

  public static HealthReport of(List<RouteHealth> routes, Instant at) {
    Status status = Status.UP;
    for (RouteHealth r : routes) {
      status = status.worst(r.status());
    }
    return new HealthReport(status, routes, at);
  }

  public Optional<RouteHealth> route(RouteId id) {
    return routes.stream().filter(r -> r.route().equals(id)).findFirst();
  }
}
