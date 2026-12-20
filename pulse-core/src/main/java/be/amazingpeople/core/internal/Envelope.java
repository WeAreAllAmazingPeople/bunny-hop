package be.amazingpeople.core.internal;

import be.amazingpeople.core.api.RouteId;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * The decoded content of a probe or a receipt. A receipt for hop {@code i} means "the consumer of
 * hop i received this probe". All times are origin times: relays never add their own clock (F-05).
 */
public record Envelope(
    Kind kind, RouteId route, UUID id, String origin, int hop, Instant sentAt, String replyTo) {

  /** Probe travels forward; receipt travels back to the origin. */
  public enum Kind {
    PROBE,
    RECEIPT
  }

  public Envelope {
    if (hop < 0) {
      throw new IllegalArgumentException("hop must be >= 0");
    }
  }

  /** A new probe. {@code sentAt} is truncated to the wire precision (millis) so receipts match. */
  public static Envelope probe(RouteId route, UUID id, String origin, Instant sentAt, String replyTo) {
    return new Envelope(
        Kind.PROBE, route, id, origin, 0, sentAt.truncatedTo(ChronoUnit.MILLIS), replyTo);
  }

  /** The same probe, one hop further. */
  public Envelope forward() {
    return new Envelope(Kind.PROBE, route, id, origin, hop + 1, sentAt, replyTo);
  }

  /** The receipt a relay sends for this probe at its current hop. */
  public Envelope receipt() {
    return new Envelope(Kind.RECEIPT, route, id, origin, hop, sentAt, replyTo);
  }
}
