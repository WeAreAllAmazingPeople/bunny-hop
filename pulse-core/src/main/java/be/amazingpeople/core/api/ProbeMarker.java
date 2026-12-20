package be.amazingpeople.core.api;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * How probes are recognised on the wire. Business consumers and filters only ever need this class.
 */
public final class ProbeMarker {
  /** Application property present on every probe and receipt. */
  public static final String PROPERTY = "x-pulse-probe";

  /** AMQP {@code subject} of probes and receipts. */
  public static final String SUBJECT = "pulse";

  /** Stream filter value (Bloom filter pre-selection) set on probes appended to streams. */
  public static final String STREAM_FILTER_VALUE = "pulse";

  private ProbeMarker() {}

  /**
   * True if the application properties carry the probe marker, whatever its value. Deliberately
   * lenient: anything that looks like a probe must never reach business code (Constitution I.1).
   */
  public static boolean isProbe(Map<String, ? extends @Nullable Object> applicationProperties) {
    return applicationProperties.containsKey(PROPERTY);
  }
}
