package be.amazingpeople.core.api;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * An ordered path a probe travels, originated by one service. A {@code Route} is always valid: the
 * constructor rejects anything the heartbeat could not safely or meaningfully probe.
 */
public record Route(RouteId id, String origin, List<Hop> hops, Duration timeout, Duration latencySlo) {

  public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);
  public static final Duration DEFAULT_LATENCY_SLO = Duration.ofSeconds(1);

  public Route {
    if (id.value().startsWith(Names.RESERVED_PREFIX)) {
      throw new IllegalArgumentException(
          "route id '" + id + "' uses the reserved prefix '" + Names.RESERVED_PREFIX + "'");
    }
    Names.token(origin, "origin service");
    hops = List.copyOf(hops);
    if (hops.isEmpty()) {
      throw new IllegalArgumentException("route " + id + " needs at least one hop");
    }
    if (timeout.isNegative() || timeout.isZero()) {
      throw new IllegalArgumentException("route " + id + " timeout must be positive");
    }
    if (latencySlo.isNegative() || latencySlo.isZero()) {
      throw new IllegalArgumentException("route " + id + " latency SLO must be positive");
    }
    if (latencySlo.compareTo(timeout) > 0) {
      throw new IllegalArgumentException("route " + id + " latency SLO exceeds its timeout");
    }
    for (Hop hop : hops) {
      if (hop.lane() == Lane.SHADOW && !hop.endpoint().supportsShadowRouting()) {
        throw new IllegalArgumentException(
            "route " + id + ": shadow probes through " + hop.endpoint().exchangeType()
                + " exchange '" + hop.endpoint().exchange() + "' would leak into business queues;"
                + " use Lane.IN_BAND with a guard");
      }
    }
  }

  public static Builder named(String id) {
    return new Builder(new RouteId(id));
  }

  public int lastHopIndex() {
    return hops.size() - 1;
  }

  /** Fluent builder: {@code Route.named("x").from("a").to(q, "b").then(s, "c", IN_BAND).build()}. */
  public static final class Builder {
    private final RouteId id;
    private String origin = "";
    private final List<Hop> hops = new ArrayList<>();
    private Duration timeout = DEFAULT_TIMEOUT;
    private Duration latencySlo = DEFAULT_LATENCY_SLO;

    private Builder(RouteId id) {
      this.id = id;
    }

    public Builder from(String origin) {
      this.origin = origin;
      return this;
    }

    public Builder to(Endpoint endpoint, String consumer) {
      return to(endpoint, consumer, Lane.SHADOW);
    }

    public Builder to(Endpoint endpoint, String consumer, Lane lane) {
      hops.add(new Hop(endpoint, consumer, lane));
      return this;
    }

    public Builder then(Endpoint endpoint, String consumer) {
      return to(endpoint, consumer);
    }

    public Builder then(Endpoint endpoint, String consumer, Lane lane) {
      return to(endpoint, consumer, lane);
    }

    public Builder timeout(Duration timeout) {
      this.timeout = timeout;
      return this;
    }

    public Builder latencySlo(Duration latencySlo) {
      this.latencySlo = latencySlo;
      return this;
    }

    public Route build() {
      return new Route(id, origin, hops, timeout, latencySlo);
    }
  }
}
