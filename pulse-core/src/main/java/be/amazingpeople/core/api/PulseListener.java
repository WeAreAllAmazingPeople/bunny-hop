package be.amazingpeople.core.api;

/** Observes the engine (metrics, logs). Exceptions thrown by listeners are swallowed. */
public interface PulseListener {
  PulseListener NONE = new PulseListener() {};

  /** Called when a route's status changes. */
  default void verdictChanged(RouteHealth before, RouteHealth after) {}

  /** Called after every check of a route. */
  default void verdict(RouteHealth health) {}

  /** A probe was published for a route this service originates. */
  default void probeSent(RouteId route) {}

  /** This service relayed hop {@code hop} of a route. */
  default void relayed(RouteId route, int hop) {}

  /** A message was dropped; {@code reason} is a stable tag (SIGNATURE, MISROUTED, ...). */
  default void rejected(String reason) {}
}
