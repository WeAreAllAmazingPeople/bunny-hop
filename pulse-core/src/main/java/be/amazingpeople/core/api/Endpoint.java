package be.amazingpeople.core.api;

import org.jspecify.annotations.Nullable;

/**
 * A RabbitMQ destination that business messages flow through: a queue (classic or quorum) or a
 * stream, optionally fed by an exchange.
 */
public record Endpoint(
    String name,
    Kind kind,
    @Nullable String exchange,
    @Nullable String routingKey,
    ExchangeType exchangeType) {

  /** Queue or stream. */
  public enum Kind {
    QUEUE,
    STREAM
  }

  public Endpoint {
    Names.endpoint(name);
    if (exchangeType == ExchangeType.DEFAULT) {
      if (exchange != null || routingKey != null) {
        throw new IllegalArgumentException("DEFAULT exchange type cannot have an exchange binding");
      }
    } else {
      if (exchange == null || routingKey == null) {
        throw new IllegalArgumentException("exchange and routing key are required for " + exchangeType);
      }
      Names.token(exchange, "exchange name");
    }
  }

  public static Endpoint queue(String name) {
    return new Endpoint(name, Kind.QUEUE, null, null, ExchangeType.DEFAULT);
  }

  public static Endpoint stream(String name) {
    return new Endpoint(name, Kind.STREAM, null, null, ExchangeType.DEFAULT);
  }

  /** The same endpoint, fed through {@code exchange} with {@code routingKey}. */
  public Endpoint via(String exchange, String routingKey, ExchangeType type) {
    if (type == ExchangeType.DEFAULT) {
      throw new IllegalArgumentException("use queue()/stream() for the default exchange");
    }
    return new Endpoint(name, kind, exchange, routingKey, type);
  }

  /** True if a shadow probe can be routed through this endpoint's exchange without leaking. */
  public boolean supportsShadowRouting() {
    return exchangeType.routesByKey();
  }
}
