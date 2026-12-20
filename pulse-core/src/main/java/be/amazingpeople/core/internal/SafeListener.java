package be.amazingpeople.core.internal;

import be.amazingpeople.core.api.PulseListener;
import be.amazingpeople.core.api.RouteHealth;
import be.amazingpeople.core.api.RouteId;

/** A listener must never break the heartbeat. */
final class SafeListener implements PulseListener {
  private final PulseListener delegate;

  SafeListener(PulseListener delegate) {
    this.delegate = delegate;
  }

  @Override
  public void verdictChanged(RouteHealth before, RouteHealth after) {
    run(() -> delegate.verdictChanged(before, after));
  }

  @Override
  public void verdict(RouteHealth health) {
    run(() -> delegate.verdict(health));
  }

  @Override
  public void probeSent(RouteId route) {
    run(() -> delegate.probeSent(route));
  }

  @Override
  public void relayed(RouteId route, int hop) {
    run(() -> delegate.relayed(route, hop));
  }

  @Override
  public void rejected(String reason) {
    run(() -> delegate.rejected(reason));
  }

  @SuppressWarnings("PMD.AvoidCatchingGenericException")
  private static void run(Runnable r) {
    try {
      r.run();
    } catch (RuntimeException ignored) {
      // observers are best effort
    }
  }
}
