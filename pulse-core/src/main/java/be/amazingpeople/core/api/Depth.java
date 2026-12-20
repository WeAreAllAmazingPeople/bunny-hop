package be.amazingpeople.core.api;

/** How far a check reaches. */
public enum Depth {
  /** Every endpoint this service touches, via a self-loop probe. Needs no other service (startup). */
  LOCAL,
  /** Every route this service originates, end to end through all relays (periodic, on demand). */
  ROUTES
}
