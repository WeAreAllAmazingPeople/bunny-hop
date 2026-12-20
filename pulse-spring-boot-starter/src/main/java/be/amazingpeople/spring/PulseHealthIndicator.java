package be.amazingpeople.spring;

import be.amazingpeople.core.api.HealthReport;
import be.amazingpeople.core.api.Pulse;
import be.amazingpeople.core.api.RouteHealth;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;

/**
 * Exposes cached verdicts (never blocks on the broker, NFR-3). Put it in its own health group and
 * optionally readiness — <b>never liveness</b> (ADR-0005): a broken downstream must not restart us.
 */
public final class PulseHealthIndicator implements HealthIndicator {
  /** Route works but is slow or suspect. Map it to HTTP 200 and order it between DOWN and UP. */
  public static final Status DEGRADED = new Status("DEGRADED", "route slow or suspect");

  private final Pulse pulse;

  public PulseHealthIndicator(Pulse pulse) {
    this.pulse = pulse;
  }

  @Override
  public Health health() {
    HealthReport report = pulse.current();
    Health.Builder builder = Health.status(map(report.status()));
    for (RouteHealth route : report.routes()) {
      builder.withDetail(route.route().value(), Reports.route(route));
    }
    return builder.build();
  }

  static Status map(be.amazingpeople.core.api.Status status) {
    return switch (status) {
      case UP -> Status.UP;
      case DEGRADED -> DEGRADED;
      case DOWN -> Status.DOWN;
      case UNKNOWN -> Status.UNKNOWN;
    };
  }
}
