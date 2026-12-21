package be.amazingpeople.testkit;

import be.amazingpeople.core.api.Names;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Fault injection for pulse traffic (business messages are never touched). Thread-safe. */
public final class Chaos {
  private volatile double dropRate;
  private volatile double duplicateRate;
  private volatile Duration maxDelay = Duration.ZERO;
  private final Set<String> blackholes = ConcurrentHashMap.newKeySet();
  private final Set<String> rejecting = ConcurrentHashMap.newKeySet();
  private final Set<String> unconsumed = ConcurrentHashMap.newKeySet();
  private final Set<String> missing = ConcurrentHashMap.newKeySet();

  Chaos() {}

  /** Probability that a probe or receipt is silently lost. */
  public Chaos dropRate(double rate) {
    this.dropRate = probability(rate);
    return this;
  }

  /** Probability that a probe or receipt is delivered twice. */
  public Chaos duplicateRate(double rate) {
    this.duplicateRate = probability(rate);
    return this;
  }

  /** Each delivery is delayed uniformly in [0, maxDelay], which also reorders messages. */
  public Chaos maxDelay(Duration maxDelay) {
    this.maxDelay = maxDelay;
    return this;
  }

  /** Messages to this address vanish. */
  public Chaos blackhole(String address) {
    blackholes.add(address);
    return this;
  }

  /** Every lane of a business endpoint (in-band, shadow, local) vanishes: a dead consumer. */
  public Chaos blackholeEndpoint(String endpoint) {
    blackholes.add(endpoint);
    blackholes.add(Names.RESERVED_PREFIX + "shadow." + endpoint);
    return this;
  }

  /** Publishes to this address fail with a TransportException (broker refused). */
  public Chaos rejectPublish(String address) {
    rejecting.add(address);
    return this;
  }

  /** {@code verify} of this endpoint fails (queue deleted). */
  public Chaos missing(String endpoint) {
    missing.add(endpoint);
    return this;
  }

  /** The business consumer of this queue is gone; the queue and its service are still there. */
  public Chaos withoutBusinessConsumer(String queue) {
    unconsumed.add(queue);
    return this;
  }

  /** Back to a perfect network. */
  public Chaos heal() {
    dropRate = 0;
    duplicateRate = 0;
    maxDelay = Duration.ZERO;
    blackholes.clear();
    rejecting.clear();
    missing.clear();
    unconsumed.clear();
    return this;
  }

  double dropRate() {
    return dropRate;
  }

  double duplicateRate() {
    return duplicateRate;
  }

  Duration maxDelay() {
    return maxDelay;
  }

  boolean blackholed(String address) {
    return blackholes.contains(address);
  }

  boolean rejects(String address) {
    return rejecting.contains(address);
  }

  boolean isMissing(String endpoint) {
    return missing.contains(endpoint);
  }

  boolean isUnconsumed(String queue) {
    return unconsumed.contains(queue);
  }

  private static double probability(double rate) {
    if (rate < 0 || rate > 1) {
      throw new IllegalArgumentException("rate must be within [0, 1]");
    }
    return rate;
  }
}
