package be.amazingpeople.spring;

import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.ExchangeType;
import be.amazingpeople.core.api.Lane;
import be.amazingpeople.core.api.Route;
import be.amazingpeople.core.api.Topology;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code pulse.*} configuration. The {@code routes} section is the shared topology: give every
 * service the same one (e.g. from a config server); each derives its own role from {@code service}.
 */
@ConfigurationProperties("pulse")
public record PulseProperties(
    @DefaultValue("true") boolean enabled,
    @Nullable String service,
    @Nullable String signingKey,
    @DefaultValue("2") int failureThreshold,
    @DefaultValue("5s") Duration localTimeout,
    @DefaultValue Startup startup,
    @DefaultValue Schedule schedule,
    @DefaultValue Broker broker,
    @Nullable Map<String, RouteProperties> routes) {

  public PulseProperties {
    routes = routes == null ? null : java.util.Collections.unmodifiableMap(
        new java.util.LinkedHashMap<>(routes)); // keep declaration order
  }

  /** What happens when the startup (LOCAL) check fails. */
  public enum StartupMode {
    /** The application refuses to start. */
    FAIL_FAST,
    /** The application starts but readiness is REFUSING_TRAFFIC until the check passes. */
    READINESS,
    /** Only log. */
    LOG_ONLY
  }

  /** Startup check settings. */
  public record Startup(
      @DefaultValue("FAIL_FAST") StartupMode mode, @DefaultValue("10s") Duration retryInterval) {}

  /** Periodic check settings. */
  public record Schedule(
      @DefaultValue("true") boolean enabled,
      @DefaultValue("30s") Duration interval,
      @DefaultValue("0.2") double jitter,
      @DefaultValue("10s") Duration initialDelay) {}

  /** Where the pulse connection goes (used only when no ProbeTransport bean exists). */
  public record Broker(@DefaultValue("amqp://guest:guest@localhost:5672/%2f") String uri) {}

  /** One route of the shared topology. */
  public record RouteProperties(
      String origin,
      @DefaultValue("10s") Duration timeout,
      @DefaultValue("1s") Duration latencySlo,
      List<HopProperties> hops) {
    public RouteProperties {
      hops = List.copyOf(hops);
    }
  }

  /** One hop of a route. */
  public record HopProperties(
      String endpoint,
      @DefaultValue("QUEUE") Endpoint.Kind kind,
      @Nullable String exchange,
      @Nullable String routingKey,
      @DefaultValue("DIRECT") ExchangeType exchangeType,
      String consumer,
      @DefaultValue("SHADOW") Lane lane) {

    Endpoint toEndpoint() {
      Endpoint e = kind == Endpoint.Kind.STREAM ? Endpoint.stream(endpoint) : Endpoint.queue(endpoint);
      return exchange == null ? e : e.via(exchange, routingKey == null ? "" : routingKey, exchangeType);
    }
  }

  /** The validated topology; invalid configuration fails the application context. */
  public Topology topology() {
    List<Route> list = new ArrayList<>();
    if (routes != null) {
      routes.forEach((id, r) -> {
        Route.Builder b = Route.named(id).from(r.origin()).timeout(r.timeout())
            .latencySlo(r.latencySlo());
        r.hops().forEach(h -> b.to(h.toEndpoint(), h.consumer(), h.lane()));
        list.add(b.build());
      });
    }
    return new Topology(list);
  }
}
