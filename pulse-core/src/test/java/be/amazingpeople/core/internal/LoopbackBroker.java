package be.amazingpeople.core.internal;

import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.spi.InboundSink;
import be.amazingpeople.core.spi.ProbeLane;
import be.amazingpeople.core.spi.ProbeTransport;
import be.amazingpeople.core.spi.TransportException;
import be.amazingpeople.core.spi.WireMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/** Synchronous in-memory broker for core unit tests (the full-featured one lives in pulse-testkit). */
final class LoopbackBroker {
  final Map<String, List<InboundSink>> consumers = new ConcurrentHashMap<>();
  final Map<String, Consumer<Map<String, String>>> businessConsumers = new ConcurrentHashMap<>();
  final Set<String> missing = ConcurrentHashMap.newKeySet();
  final Set<String> withoutConsumer = ConcurrentHashMap.newKeySet();
  final Set<String> blackholes = ConcurrentHashMap.newKeySet();
  final Set<String> rejecting = ConcurrentHashMap.newKeySet();
  final List<String> published = new CopyOnWriteArrayList<>();
  final List<WireMessage> businessDeliveries = new CopyOnWriteArrayList<>();
  final List<String> closed = new CopyOnWriteArrayList<>();
  final List<ProbeLane> openedLanes = new CopyOnWriteArrayList<>();
  private int replies;

  InboundSink sink(String address) {
    return java.util.Objects.requireNonNull(consumers.get(address), address).get(0);
  }

  Consumer<Map<String, String>> business(String address) {
    return java.util.Objects.requireNonNull(businessConsumers.get(address), address);
  }

  Transport transportFor(String service) {
    return new Transport(service, "reply." + service + "." + (replies++));
  }

  final class Transport implements ProbeTransport {
    final String service;
    final String reply;
    final List<ProbeLane> opened = new ArrayList<>();

    Transport(String service, String reply) {
      this.service = service;
      this.reply = reply;
    }

    @Override
    public String replyAddress() {
      return reply;
    }

    @Override
    public void open(List<ProbeLane> lanes, InboundSink sink) {
      opened.addAll(lanes);
      openedLanes.addAll(lanes);
      consumers.computeIfAbsent(reply, a -> new CopyOnWriteArrayList<>()).add(sink);
      for (ProbeLane lane : lanes) {
        if (lane.libraryConsumes()) {
          consumers.computeIfAbsent(lane.address(), a -> new CopyOnWriteArrayList<>()).add(sink);
        }
      }
    }

    @Override
    public void verify(Endpoint endpoint) throws TransportException {
      if (missing.contains(endpoint.name())) {
        throw new TransportException("queue '" + endpoint.name() + "' not found");
      }
    }

    @Override
    public void verifyConsumed(Endpoint endpoint) throws TransportException {
      verify(endpoint);
      if (withoutConsumer.contains(endpoint.name())) {
        throw new TransportException("queue '" + endpoint.name() + "' has no consumer");
      }
    }

    @Override
    public void publish(ProbeLane lane, WireMessage message, Duration ttl) throws TransportException {
      String address = lane.address();
      if (rejecting.contains(address)) {
        throw new TransportException("publish to " + address + " rejected");
      }
      published.add(address);
      deliver(lane, address, message);
    }

    @Override
    public void reply(String address, WireMessage message) throws TransportException {
      if (rejecting.contains(address)) {
        throw new TransportException("reply to " + address + " rejected");
      }
      deliver(null, address, message);
    }

    @Override
    public void close() {
      closed.add(service);
    }
  }

  private void deliver(@Nullable ProbeLane lane, String address, WireMessage message) {
    if (blackholes.contains(address)) {
      return;
    }
    if (lane != null && !lane.libraryConsumes()) {
      Consumer<Map<String, String>> business = businessConsumers.get(address);
      if (business != null) {
        business.accept(message.properties());
      }
      return;
    }
    List<InboundSink> sinks = consumers.getOrDefault(address, List.of());
    if (sinks.isEmpty()) {
      return;
    }
    boolean stream = lane != null && lane.endpoint().kind() == Endpoint.Kind.STREAM;
    if (stream) {
      sinks.forEach(s -> s.accept(message));
    } else {
      List<InboundSink> rotate = new ArrayList<>(sinks);
      Collections.rotate(sinks, 1);
      rotate.get(0).accept(message);
    }
  }
}
