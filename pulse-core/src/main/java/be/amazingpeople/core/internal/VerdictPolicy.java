package be.amazingpeople.core.internal;

import be.amazingpeople.core.api.FailureReason;
import be.amazingpeople.core.api.ProbeOutcome;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.Status;
import java.time.Duration;
import java.time.Instant;

/**
 * Turns probe outcomes into verdicts (SPEC FR-6). Flap damping: a failure is "suspect" (DEGRADED)
 * until {@code failureThreshold} consecutive failures, then DOWN. One success resets.
 */
public final class VerdictPolicy {
  private final int failureThreshold;

  public VerdictPolicy(int failureThreshold) {
    if (failureThreshold < 1) {
      throw new IllegalArgumentException("failure threshold must be >= 1");
    }
    this.failureThreshold = failureThreshold;
  }

  public RouteHealth next(RouteHealth previous, ProbeOutcome outcome, Duration slo, Instant at) {
    return switch (outcome) {
      case ProbeOutcome.Success s -> {
        boolean slow = s.latency().compareTo(slo) > 0;
        yield new RouteHealth(
            previous.route(),
            slow ? Status.DEGRADED : Status.UP,
            0,
            s.latency(),
            slow
                ? "latency " + s.latency().toMillis() + " ms exceeds SLO " + slo.toMillis() + " ms"
                : "ok in " + s.latency().toMillis() + " ms",
            at,
            RouteHealth.NO_FAILED_HOP);
      }
      case ProbeOutcome.Failure f -> {
        int failures = previous.consecutiveFailures() + 1;
        boolean down =
            failures >= failureThreshold || f.reason() == FailureReason.IN_BAND_UNGUARDED;
        yield new RouteHealth(
            previous.route(),
            down ? Status.DOWN : Status.DEGRADED,
            failures,
            null,
            down ? f.detail() : f.detail() + " (suspect " + failures + "/" + failureThreshold + ")",
            at,
            f.furthestHop() + 1);
      }
    };
  }
}
