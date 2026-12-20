package be.amazingpeople.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import be.amazingpeople.core.api.FailureReason;
import be.amazingpeople.core.api.ProbeOutcome;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.internal.ProbeTracker.ReceiptResult;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class ProbeTrackerTest {

  static final Instant T0 = Instant.parse("2026-12-19T04:00:00Z");
  final ProbeTracker tracker = new ProbeTracker();
  final Envelope probe = Envelope.probe(new RouteId("r"), UUID.randomUUID(), "o", T0, "reply");

  static Envelope receipt(Envelope p, int hop) {
    Envelope e = p;
    for (int i = 0; i < hop; i++) {
      e = e.forward();
    }
    return e.receipt();
  }

  @Test
  void lastHopReceiptCompletesWithOriginClockLatencies() {
    CompletableFuture<ProbeOutcome> f = tracker.register(probe, 2);
    assertThat(tracker.pendingCount()).isEqualTo(1);
    assertThat(tracker.onReceipt(receipt(probe, 0), T0.plusMillis(10)))
        .isEqualTo(ReceiptResult.ACCEPTED);
    assertThat(tracker.onReceipt(receipt(probe, 1), T0.plusMillis(25)))
        .isEqualTo(ReceiptResult.ACCEPTED);
    assertThat(f).isNotDone();
    assertThat(tracker.onReceipt(receipt(probe, 2), T0.plusMillis(40)))
        .isEqualTo(ReceiptResult.COMPLETED);
    assertThat(f.join())
        .isEqualTo(new ProbeOutcome.Success(Duration.ofMillis(40),
            List.of(Duration.ofMillis(10), Duration.ofMillis(25), Duration.ofMillis(40))));
    assertThat(tracker.pendingCount()).isZero();
  }

  @Test
  void missingIntermediateReceiptsAreReportedAsUnknownLatency() {
    CompletableFuture<ProbeOutcome> f = tracker.register(probe, 1);
    tracker.onReceipt(receipt(probe, 1), T0.plusMillis(7));
    // a lost receipt for hop 0 does not fail the route: the last hop proves the whole path
    ProbeOutcome.Success s = (ProbeOutcome.Success) f.join();
    assertThat(s.latency()).isEqualTo(Duration.ofMillis(7));
    assertThat(s.hopLatencies()).containsExactly(null, Duration.ofMillis(7));
  }

  @Test
  void receiptsForUnknownProbesAreIgnored() {
    assertThat(tracker.onReceipt(receipt(probe, 0), T0)).isEqualTo(ReceiptResult.IGNORED_UNKNOWN);
  }

  @Test
  void probesAreNotReceipts() {
    tracker.register(probe, 0);
    assertThat(tracker.onReceipt(probe, T0)).isEqualTo(ReceiptResult.IGNORED_INVALID);
  }

  @Test
  void receiptsMustMatchTheRegisteredRouteAndOrigin() {
    tracker.register(probe, 0);
    Envelope otherRoute = new Envelope(Envelope.Kind.RECEIPT, new RouteId("x"), probe.id(), "o", 0,
        T0, "reply");
    Envelope otherOrigin = new Envelope(Envelope.Kind.RECEIPT, probe.route(), probe.id(), "z", 0,
        T0, "reply");
    Envelope otherSentAt = new Envelope(Envelope.Kind.RECEIPT, probe.route(), probe.id(), "o", 0,
        T0.plusMillis(1), "reply");
    assertThat(tracker.onReceipt(otherRoute, T0)).isEqualTo(ReceiptResult.IGNORED_INVALID);
    assertThat(tracker.onReceipt(otherOrigin, T0)).isEqualTo(ReceiptResult.IGNORED_INVALID);
    assertThat(tracker.onReceipt(otherSentAt, T0)).isEqualTo(ReceiptResult.IGNORED_INVALID);
  }

  @Test
  void receiptsBeyondTheLastHopAreIgnored() {
    tracker.register(probe, 0);
    assertThat(tracker.onReceipt(receipt(probe, 1), T0)).isEqualTo(ReceiptResult.IGNORED_INVALID);
  }

  @Test
  void duplicatesAreIgnoredCheaply() {
    tracker.register(probe, 1);
    assertThat(tracker.onReceipt(receipt(probe, 0), T0)).isEqualTo(ReceiptResult.ACCEPTED);
    assertThat(tracker.onReceipt(receipt(probe, 0), T0)).isEqualTo(ReceiptResult.IGNORED_DUPLICATE);
  }

  @Test
  void expiryFailsWithTheFurthestHopReached() {
    CompletableFuture<ProbeOutcome> f = tracker.register(probe, 2);
    tracker.onReceipt(receipt(probe, 1), T0);
    tracker.onReceipt(receipt(probe, 0), T0);
    ProbeOutcome.Failure failure = tracker.expire(probe.id(), FailureReason.TIMEOUT, "late");
    assertThat(failure.furthestHop()).isEqualTo(1);
    assertThat(failure.reason()).isEqualTo(FailureReason.TIMEOUT);
    assertThat(f.join()).isEqualTo(failure);
  }

  @Test
  void expiryWithoutAnyReceiptReportsMinusOne() {
    tracker.register(probe, 0);
    assertThat(tracker.expire(probe.id(), FailureReason.TIMEOUT, "x").furthestHop()).isEqualTo(-1);
  }

  @Test
  void lateReceiptsAfterExpiryAreStaleAndIgnored() {
    tracker.register(probe, 0);
    tracker.expire(probe.id(), FailureReason.TIMEOUT, "x");
    assertThat(tracker.onReceipt(receipt(probe, 0), T0)).isEqualTo(ReceiptResult.IGNORED_UNKNOWN);
  }

  @Test
  void expiringAnUnknownOrCompletedProbeIsHarmless() {
    CompletableFuture<ProbeOutcome> f = tracker.register(probe, 0);
    tracker.onReceipt(receipt(probe, 0), T0);
    ProbeOutcome.Failure late = tracker.expire(probe.id(), FailureReason.TIMEOUT, "x");
    assertThat(f.join()).isInstanceOf(ProbeOutcome.Success.class);
    assertThat(late.furthestHop()).isEqualTo(-1);
  }
}
