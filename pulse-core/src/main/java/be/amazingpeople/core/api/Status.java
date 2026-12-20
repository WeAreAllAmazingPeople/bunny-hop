package be.amazingpeople.core.api;

/** Health of a route or a service. Ordered by severity: DOWN > DEGRADED > UNKNOWN > UP. */
public enum Status {
  UP(0),
  UNKNOWN(1),
  DEGRADED(2),
  DOWN(3);

  private final int severity;

  Status(int severity) {
    this.severity = severity;
  }

  public Status worst(Status other) {
    return other.severity > severity ? other : this;
  }
}
