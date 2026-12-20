package be.amazingpeople.core.api;

/**
 * The functional heartbeat of one service instance. Build one with
 * {@code be.amazingpeople.core.PulseBuilder}.
 *
 * <p>All checks block for at most the route (or local) timeout and never throw because the broker
 * misbehaves: failures become verdicts.
 */
public interface Pulse extends AutoCloseable {

  /** Runs every check of the given depth now. */
  HealthReport check(Depth depth);

  /**
   * Runs one route (originated by this service) or one local path ({@code pulse.local.<endpoint>})
   * now. Concurrent calls for the same route share one probe.
   *
   * @throws IllegalArgumentException if the route is unknown or originated by another service
   */
  RouteHealth check(RouteId route);

  /** Latest verdicts of every path this service owns. Never blocks. */
  HealthReport current();

  /**
   * The guard the business consumer of an in-band queue must call first (SPEC FR-4.4).
   *
   * @throws IllegalArgumentException if this service does not consume that endpoint in-band
   */
  InBandGuard guard(String endpoint);

  @Override
  void close();
}
