package be.amazingpeople.core.api;

import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The verdict for one route after its latest probe. {@code failedAtHop} is the hop that did not
 * answer in the latest failed check ({@link #NO_FAILED_HOP} after a success or before any check).
 */
public record RouteHealth(
    RouteId route,
    Status status,
    int consecutiveFailures,
    @Nullable Duration latency,
    String detail,
    @Nullable Instant checkedAt,
    int failedAtHop) {

  public static final int NO_FAILED_HOP = -1;

  public RouteHealth withDetail(String detail) {
    return new RouteHealth(
        route, status, consecutiveFailures, latency, detail, checkedAt, failedAtHop);
  }

  public static RouteHealth unknown(RouteId route) {
    return new RouteHealth(route, Status.UNKNOWN, 0, null, "not checked yet", null, NO_FAILED_HOP);
  }
}
