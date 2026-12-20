package be.amazingpeople.core.api;

/** One leg of a route: an endpoint, the service that consumes it, and the lane probes use. */
public record Hop(Endpoint endpoint, String consumer, Lane lane) {
  public Hop {
    Names.token(consumer, "consumer service");
  }
}
