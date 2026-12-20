package be.amazingpeople.core.api;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Sits in front of a business consumer of an in-band queue. Call it first with the message's
 * application properties; if it returns {@code true} the message was a probe: settle (accept) it
 * and do <b>not</b> run business code.
 */
@FunctionalInterface
public interface InBandGuard {
  boolean intercept(Map<String, ? extends @Nullable Object> applicationProperties);
}
