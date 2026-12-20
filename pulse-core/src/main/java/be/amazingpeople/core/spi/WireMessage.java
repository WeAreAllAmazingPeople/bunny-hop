package be.amazingpeople.core.spi;

import java.util.Map;

/**
 * A probe or receipt as the transport sees it: string application properties. The transport maps
 * them 1:1 onto AMQP application properties and adds lane-specific annotations; it never
 * interprets them.
 */
public record WireMessage(Map<String, String> properties) {
  public WireMessage {
    properties = Map.copyOf(properties);
  }
}
