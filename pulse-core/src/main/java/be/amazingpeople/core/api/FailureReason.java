package be.amazingpeople.core.api;

/** Why a probe did not complete. */
public enum FailureReason {
  /** The last hop's receipt did not arrive in time. */
  TIMEOUT,
  /** The broker refused or could not confirm the publish (missing exchange/queue, alarm, no connection). */
  PUBLISH_FAILED,
  /** The business queue/stream or its exchange does not exist or cannot be inspected. */
  ENDPOINT_UNAVAILABLE,
  /** An in-band queue this service consumes has no probe guard: a configuration error, never a flake. */
  IN_BAND_UNGUARDED
}
