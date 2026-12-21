package be.amazingpeople.core.spi;

import be.amazingpeople.core.api.Endpoint;
import java.time.Duration;
import java.util.List;

/**
 * What pulse-core needs from a messaging system. Implementations own connections, recovery,
 * declarations and wire mapping; they never interpret probe content.
 */
public interface ProbeTransport extends AutoCloseable {

  /** Address of this instance's reply queue; stable for the transport's lifetime. */
  String replyAddress();

  /**
   * Declares and starts consuming the given lanes (only those that {@link
   * ProbeLane#libraryConsumes()}) and the reply queue, handing every message to {@code sink}.
   */
  void open(List<ProbeLane> lanes, InboundSink sink);

  /** Verifies the business queue or stream exists. Says nothing about bindings to it. */
  void verify(Endpoint endpoint) throws TransportException;

  /**
   * {@link #verify}, and for a queue also that a business consumer is attached right now. A
   * stream's readers cannot be told apart from the library's own, so streams are only verified.
   */
  void verifyConsumed(Endpoint endpoint) throws TransportException;

  /** Publishes and waits for the broker's confirmation. {@code ttl} bounds the probe's life. */
  void publish(ProbeLane lane, WireMessage message, Duration ttl) throws TransportException;

  /** Sends a receipt straight to an origin's reply address. */
  void reply(String replyAddress, WireMessage message) throws TransportException;

  @Override
  void close();
}
