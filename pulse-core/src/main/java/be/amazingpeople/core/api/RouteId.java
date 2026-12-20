package be.amazingpeople.core.api;

/** Identifier of a route; a token so it can travel in wire properties and metric tags. */
public record RouteId(String value) {
  public RouteId {
    Names.token(value, "route id");
  }

  @Override
  public String toString() {
    return value;
  }
}
