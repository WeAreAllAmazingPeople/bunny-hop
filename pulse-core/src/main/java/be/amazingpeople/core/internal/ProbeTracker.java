package be.amazingpeople.core.internal;

import be.amazingpeople.core.api.FailureReason;
import be.amazingpeople.core.api.ProbeOutcome;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * Correlates receipts with probes this instance sent. Only receipts of pending probes count
 * (I-SAFE-3); duplicates are rejected before any work (F-03).
 */
public final class ProbeTracker {

  /** What happened to a receipt; feeds metrics. */
  public enum ReceiptResult {
    ACCEPTED,
    COMPLETED,
    IGNORED_UNKNOWN,
    IGNORED_DUPLICATE,
    IGNORED_INVALID
  }

  private static final class Pending {
    final Envelope probe;
    final CompletableFuture<ProbeOutcome> result = new CompletableFuture<>();
    final @Nullable Duration[] latencies;

    Pending(Envelope probe, int lastHop) {
      this.probe = probe;
      this.latencies = new Duration[lastHop + 1];
    }

    int lastHop() {
      return latencies.length - 1;
    }

    int furthest() {
      for (int i = latencies.length - 1; i >= 0; i--) {
        if (latencies[i] != null) {
          return i;
        }
      }
      return -1;
    }
  }

  private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();

  public CompletableFuture<ProbeOutcome> register(Envelope probe, int lastHop) {
    Pending p = new Pending(probe, lastHop);
    pending.put(probe.id(), p);
    return p.result;
  }

  public ReceiptResult onReceipt(Envelope receipt, Instant now) {
    if (receipt.kind() != Envelope.Kind.RECEIPT) {
      return ReceiptResult.IGNORED_INVALID;
    }
    Pending p = pending.get(receipt.id());
    if (p == null) {
      return ReceiptResult.IGNORED_UNKNOWN;
    }
    if (!receipt.route().equals(p.probe.route())
        || !receipt.origin().equals(p.probe.origin())
        || !receipt.sentAt().equals(p.probe.sentAt())
        || receipt.hop() > p.lastHop()) {
      return ReceiptResult.IGNORED_INVALID;
    }
    synchronized (p) {
      if (p.latencies[receipt.hop()] != null) {
        return ReceiptResult.IGNORED_DUPLICATE;
      }
      Duration latency = Duration.between(p.probe.sentAt(), now);
      p.latencies[receipt.hop()] = latency;
      if (receipt.hop() < p.lastHop()) {
        return ReceiptResult.ACCEPTED;
      }
      pending.remove(receipt.id());
      List<@Nullable Duration> hops = new ArrayList<>(Arrays.asList(p.latencies));
      p.result.complete(new ProbeOutcome.Success(latency, hops));
      return ReceiptResult.COMPLETED;
    }
  }

  /** Gives up on a probe; later receipts for it are stale and ignored. */
  public ProbeOutcome.Failure expire(UUID id, FailureReason reason, String detail) {
    Pending p = pending.remove(id);
    if (p == null) {
      return new ProbeOutcome.Failure(reason, -1, detail);
    }
    synchronized (p) {
      ProbeOutcome.Failure failure = new ProbeOutcome.Failure(reason, p.furthest(), detail);
      p.result.complete(failure);
      return failure;
    }
  }

  public int pendingCount() {
    return pending.size();
  }
}
