package be.amazingpeople.core.internal;

import static be.amazingpeople.core.api.Status.DEGRADED;
import static be.amazingpeople.core.api.Status.DOWN;
import static be.amazingpeople.core.api.Status.UNKNOWN;
import static be.amazingpeople.core.api.Status.UP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.amazingpeople.core.api.FailureReason;
import be.amazingpeople.core.api.HealthReport;
import be.amazingpeople.core.api.ProbeOutcome;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.api.Status;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class VerdictPolicyTest {

  static final RouteId R = new RouteId("r");
  static final Duration SLO = Duration.ofMillis(500);
  static final Instant T = Instant.parse("2026-12-19T04:00:00Z");
  final VerdictPolicy policy = new VerdictPolicy(2);

  static ProbeOutcome ok(long ms) {
    return new ProbeOutcome.Success(Duration.ofMillis(ms), List.of(Duration.ofMillis(ms)));
  }

  static ProbeOutcome timeout() {
    return new ProbeOutcome.Failure(FailureReason.TIMEOUT, 0, "no receipt from hop 1");
  }

  @Test
  void everyRouteStartsUnknown() {
    RouteHealth h = RouteHealth.unknown(R);
    assertThat(h.status()).isEqualTo(UNKNOWN);
    assertThat(h.consecutiveFailures()).isZero();
    assertThat(h.latency()).isNull();
    assertThat(h.checkedAt()).isNull();
  }

  @Test
  void fastSuccessIsUp() {
    RouteHealth h = policy.next(RouteHealth.unknown(R), ok(120), SLO, T);
    assertThat(h.status()).isEqualTo(UP);
    assertThat(h.latency()).isEqualTo(Duration.ofMillis(120));
    assertThat(h.checkedAt()).isEqualTo(T);
    assertThat(h.route()).isEqualTo(R);
    assertThat(h.detail()).isEqualTo("ok in 120 ms");
  }

  @Test
  void successExactlyAtTheSloIsStillUp() {
    assertThat(policy.next(RouteHealth.unknown(R), ok(500), SLO, T).status()).isEqualTo(UP);
  }

  @Test
  void slowSuccessIsDegradedAndSaysWhy() {
    RouteHealth h = policy.next(RouteHealth.unknown(R), ok(501), SLO, T);
    assertThat(h.status()).isEqualTo(DEGRADED);
    assertThat(h.detail()).contains("501").contains("500");
    assertThat(h.consecutiveFailures()).isZero();
  }

  @Test
  void failuresAreSuspectUntilTheThresholdThenDown() {
    RouteHealth up = policy.next(RouteHealth.unknown(R), ok(10), SLO, T);
    RouteHealth one = policy.next(up, timeout(), SLO, T);
    assertThat(one.status()).isEqualTo(DEGRADED);
    assertThat(one.consecutiveFailures()).isEqualTo(1);
    assertThat(one.detail()).contains("no receipt from hop 1").contains("suspect");
    RouteHealth two = policy.next(one, timeout(), SLO, T);
    assertThat(two.status()).isEqualTo(DOWN);
    assertThat(two.consecutiveFailures()).isEqualTo(2);
    assertThat(two.latency()).isNull();
    assertThat(two.detail()).isEqualTo("no receipt from hop 1");
    RouteHealth three = policy.next(two, timeout(), SLO, T);
    assertThat(three.status()).isEqualTo(DOWN);
    assertThat(three.consecutiveFailures()).isEqualTo(3);
  }

  @Test
  void oneSuccessResetsTheFailureCount() {
    RouteHealth down = policy.next(policy.next(RouteHealth.unknown(R), timeout(), SLO, T),
        timeout(), SLO, T);
    RouteHealth back = policy.next(down, ok(10), SLO, T);
    assertThat(back.status()).isEqualTo(UP);
    assertThat(back.consecutiveFailures()).isZero();
  }

  @Test
  void theVerdictRemembersWhichHopFailedSoItCanBeDrawn() {
    assertThat(RouteHealth.unknown(R).failedAtHop()).isEqualTo(RouteHealth.NO_FAILED_HOP);
    assertThat(policy.next(RouteHealth.unknown(R), ok(1), SLO, T).failedAtHop())
        .isEqualTo(RouteHealth.NO_FAILED_HOP);
    // furthest receipt was hop 0, so hop 1 is the one that did not answer
    assertThat(policy.next(RouteHealth.unknown(R), timeout(), SLO, T).failedAtHop()).isEqualTo(1);
    var publish = new ProbeOutcome.Failure(FailureReason.PUBLISH_FAILED, -1, "x");
    assertThat(policy.next(RouteHealth.unknown(R), publish, SLO, T).failedAtHop()).isZero();
  }

  @Test
  void thresholdOfOneMeansFirstFailureIsDown() {
    assertThat(new VerdictPolicy(1).next(RouteHealth.unknown(R), timeout(), SLO, T).status())
        .isEqualTo(DOWN);
  }

  @Test
  void thresholdMustBePositive() {
    assertThatThrownBy(() -> new VerdictPolicy(0)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void unguardedInBandIsDownImmediatelyBecauseItIsAConfigurationErrorNotAFlake() {
    var unguarded = new ProbeOutcome.Failure(FailureReason.IN_BAND_UNGUARDED, -1, "q");
    assertThat(policy.next(RouteHealth.unknown(R), unguarded, SLO, T).status()).isEqualTo(DOWN);
  }

  @Test
  void worstStatusWins() {
    assertThat(UP.worst(DEGRADED)).isEqualTo(DEGRADED);
    assertThat(DEGRADED.worst(UP)).isEqualTo(DEGRADED);
    assertThat(UNKNOWN.worst(UP)).isEqualTo(UNKNOWN);
    assertThat(UNKNOWN.worst(DEGRADED)).isEqualTo(DEGRADED);
    assertThat(DEGRADED.worst(DOWN)).isEqualTo(DOWN);
    assertThat(DOWN.worst(UNKNOWN)).isEqualTo(DOWN);
    assertThat(UP.worst(UP)).isEqualTo(UP);
  }

  @Test
  void reportAggregatesWorstAndEmptyMeansUp() {
    RouteHealth up = policy.next(RouteHealth.unknown(R), ok(1), SLO, T);
    RouteHealth down = new RouteHealth(new RouteId("x"), Status.DOWN, 3, null, "d", T, 1);
    assertThat(HealthReport.of(List.of(up, down), T).status()).isEqualTo(DOWN);
    assertThat(HealthReport.of(List.of(up), T).status()).isEqualTo(UP);
    assertThat(HealthReport.of(List.of(), T).status()).isEqualTo(UP);
    assertThat(HealthReport.of(List.of(up, down), T).route(new RouteId("x"))).contains(down);
    assertThat(HealthReport.of(List.of(up), T).route(new RouteId("x"))).isEmpty();
  }
}
