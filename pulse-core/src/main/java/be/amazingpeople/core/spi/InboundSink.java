package be.amazingpeople.core.spi;

/** Where a transport hands every message it receives on library-owned lanes and the reply queue. */
@FunctionalInterface
public interface InboundSink {
  /** Never throws; the transport settles (accepts) the message after this returns. */
  void accept(WireMessage message);
}
