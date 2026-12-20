package be.amazingpeople.core.api;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Result of one probe along one route. */
public sealed interface ProbeOutcome {

  /**
   * The last hop answered. Latencies are measured on the origin's clock (no cross-host skew):
   * {@code hopLatencies[i]} = arrival of hop i's receipt minus send time, {@code null} if that
   * receipt was lost (the last hop's receipt alone proves the path).
   */
  record Success(Duration latency, List<@Nullable Duration> hopLatencies) implements ProbeOutcome {
    public Success {
      hopLatencies = Collections.unmodifiableList(new ArrayList<>(hopLatencies));
    }
  }

  /** The probe did not complete; {@code furthestHop} is the last hop that answered, -1 if none. */
  record Failure(FailureReason reason, int furthestHop, String detail) implements ProbeOutcome {}
}
