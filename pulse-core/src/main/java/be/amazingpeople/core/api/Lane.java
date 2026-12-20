package be.amazingpeople.core.api;

/** How a probe travels a hop. See ADR-0003. */
public enum Lane {
  /** Through a dedicated probe queue/stream next to the business one. Zero contact with business consumers. */
  SHADOW,
  /** Through the business queue/stream itself; filtered out before business code by a guard or server-side filter. */
  IN_BAND
}
