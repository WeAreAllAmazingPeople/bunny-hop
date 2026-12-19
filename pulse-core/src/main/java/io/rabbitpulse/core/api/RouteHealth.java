package io.rabbitpulse.core.api;

import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** The verdict for one route after its latest probe. */
public record RouteHealth(
    RouteId route,
    Status status,
    int consecutiveFailures,
    @Nullable Duration latency,
    String detail,
    @Nullable Instant checkedAt) {

  public static RouteHealth unknown(RouteId route) {
    return new RouteHealth(route, Status.UNKNOWN, 0, null, "not checked yet", null);
  }
}
