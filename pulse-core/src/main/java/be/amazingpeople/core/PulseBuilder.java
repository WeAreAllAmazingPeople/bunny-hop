package be.amazingpeople.core;

import be.amazingpeople.core.api.Names;
import be.amazingpeople.core.api.Pulse;
import be.amazingpeople.core.api.PulseListener;
import be.amazingpeople.core.api.Topology;
import be.amazingpeople.core.internal.ProbeCodec;
import be.amazingpeople.core.internal.PulseEngine;
import be.amazingpeople.core.internal.VerdictPolicy;
import be.amazingpeople.core.spi.ProbeTransport;
import java.time.Duration;
import java.time.InstantSource;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Builds a started {@link Pulse}:
 *
 * <pre>{@code
 * Pulse pulse = PulseBuilder.forService("orders")
 *     .topology(topology)
 *     .transport(new AmqpProbeTransport(environment, "orders"))
 *     .signingKey(secret)
 *     .build();
 * }</pre>
 */
public final class PulseBuilder {
  private final String service;
  private Topology topology = Topology.of();
  private @Nullable ProbeTransport transport;
  private @Nullable String signingKey;
  private int failureThreshold = 2;
  private Duration localTimeout = Duration.ofSeconds(5);
  private InstantSource clock = InstantSource.system();
  private Supplier<UUID> ids = UUID::randomUUID;
  private PulseListener listener = PulseListener.NONE;
  private Executor executor = Thread::startVirtualThread;

  private PulseBuilder(String service) {
    this.service = Names.token(service, "service name");
  }

  public static PulseBuilder forService(String service) {
    return new PulseBuilder(service);
  }

  public PulseBuilder topology(Topology topology) {
    this.topology = topology;
    return this;
  }

  public PulseBuilder transport(ProbeTransport transport) {
    this.transport = transport;
    return this;
  }

  /** Shared HMAC secret, at least 32 characters. Same on every service of the topology. */
  public PulseBuilder signingKey(String signingKey) {
    this.signingKey = signingKey;
    return this;
  }

  public PulseBuilder failureThreshold(int failureThreshold) {
    this.failureThreshold = failureThreshold;
    return this;
  }

  public PulseBuilder localTimeout(Duration localTimeout) {
    this.localTimeout = localTimeout;
    return this;
  }

  public PulseBuilder clock(InstantSource clock) {
    this.clock = clock;
    return this;
  }

  public PulseBuilder ids(Supplier<UUID> ids) {
    this.ids = ids;
    return this;
  }

  public PulseBuilder listener(PulseListener listener) {
    this.listener = listener;
    return this;
  }

  /**
   * Where checks and relays run; one virtual thread per task by default. They may block on the
   * broker, so never pass an executor whose threads business consumers need.
   */
  public PulseBuilder executor(Executor executor) {
    this.executor = executor;
    return this;
  }

  /** Creates the engine and opens its lanes. */
  public Pulse build() {
    ProbeTransport t = transport;
    if (t == null) {
      throw new IllegalStateException("a transport is required");
    }
    String key = signingKey;
    if (key == null) {
      throw new IllegalStateException("a signing key is required");
    }
    PulseEngine engine =
        new PulseEngine(
            service,
            topology,
            t,
            new ProbeCodec(key),
            new VerdictPolicy(failureThreshold),
            localTimeout,
            clock,
            ids,
            listener,
            executor);
    engine.start();
    return engine;
  }
}
