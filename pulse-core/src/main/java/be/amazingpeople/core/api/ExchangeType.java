package be.amazingpeople.core.api;

/** How an endpoint is fed. {@link #DEFAULT} means "published straight to the queue or stream". */
public enum ExchangeType {
  DEFAULT,
  DIRECT,
  TOPIC,
  FANOUT,
  HEADERS;

  /**
   * Whether a shadow probe with a reserved routing key can traverse this exchange without being
   * copied into business queues. Fanout and headers exchanges ignore routing keys, so a probe would
   * leak into every bound business queue.
   */
  boolean routesByKey() {
    return this == DEFAULT || this == DIRECT || this == TOPIC;
  }
}
