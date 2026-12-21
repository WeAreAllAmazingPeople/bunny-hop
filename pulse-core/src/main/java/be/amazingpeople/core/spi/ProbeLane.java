package be.amazingpeople.core.spi;

import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.ExchangeType;
import be.amazingpeople.core.api.Names;
import org.jspecify.annotations.Nullable;

/**
 * Where a probe physically travels for one hop. Naming is defined here, once, so every transport
 * agrees (ADR-0003):
 *
 * <ul>
 *   <li>SHADOW: {@code pulse.shadow.<endpoint>}, consumed by the hop's consumer service
 *   <li>LOCAL: {@code pulse.local.<owner>.<endpoint>}, consumed by the owner (self-loop)
 *   <li>IN_BAND: the business endpoint itself
 * </ul>
 */
public record ProbeLane(Endpoint endpoint, Mode mode, String owner) {

  /** Physical lane kind. */
  public enum Mode {
    SHADOW,
    IN_BAND,
    LOCAL
  }

  public ProbeLane {
    Names.token(owner, "owner service");
  }

  /** Name of the queue or stream the probe lands in. */
  public String address() {
    return switch (mode) {
      case SHADOW -> Names.RESERVED_PREFIX + "shadow." + endpoint.name();
      case LOCAL -> Names.RESERVED_PREFIX + "local." + owner + "." + endpoint.name();
      case IN_BAND -> endpoint.name();
    };
  }

  /**
   * Exchange to publish to, or {@code null} to publish straight to {@link #address()}. Outside the
   * business lane only a direct exchange qualifies: a {@code #} binding on a topic exchange matches
   * the reserved key too, and fanout and headers exchanges ignore keys, so any of those would copy
   * the probe into business queues (F-42).
   */
  public @Nullable String exchange() {
    return mode == Mode.IN_BAND || endpoint.exchangeType() == ExchangeType.DIRECT
        ? endpoint.exchange() : null;
  }

  /** Routing key when publishing through {@link #exchange()}. */
  public @Nullable String routingKey() {
    if (exchange() == null) {
      return null;
    }
    return mode == Mode.IN_BAND ? endpoint.routingKey() : address();
  }

  /**
   * Whether the library runs its own consumer on this lane. Never for in-band queues: a second
   * consumer on a business queue would steal business messages (Constitution I.2).
   */
  public boolean libraryConsumes() {
    return !(mode == Mode.IN_BAND && endpoint.kind() == Endpoint.Kind.QUEUE);
  }
}
