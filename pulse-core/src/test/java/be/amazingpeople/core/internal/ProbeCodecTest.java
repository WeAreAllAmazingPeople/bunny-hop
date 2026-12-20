package be.amazingpeople.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.amazingpeople.core.api.ProbeMarker;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.internal.ProbeCodec.Decoded;
import be.amazingpeople.core.internal.ProbeCodec.Rejection;
import be.amazingpeople.core.spi.WireMessage;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProbeCodecTest {

  static final String KEY = "0123456789abcdef0123456789abcdef";
  final ProbeCodec codec = new ProbeCodec(KEY);
  final Envelope probe =
      Envelope.probe(
          new RouteId("order-flow"),
          UUID.fromString("11111111-2222-3333-4444-555555555555"),
          "orders",
          Instant.ofEpochMilli(1_700_000_000_123L),
          "pulse.reply.orders.abc");

  @Test
  void encodesEveryFieldAsStringPropertiesWithTheMarker() {
    Map<String, String> p = codec.encode(probe).properties();
    assertThat(p)
        .containsEntry(ProbeMarker.PROPERTY, "true")
        .containsEntry("x-pulse-kind", "PROBE")
        .containsEntry("x-pulse-route", "order-flow")
        .containsEntry("x-pulse-id", "11111111-2222-3333-4444-555555555555")
        .containsEntry("x-pulse-origin", "orders")
        .containsEntry("x-pulse-hop", "0")
        .containsEntry("x-pulse-sent-at", "1700000000123")
        .containsEntry("x-pulse-reply-to", "pulse.reply.orders.abc")
        .containsKey("x-pulse-sig");
  }

  @Test
  void roundTripsProbesAndReceipts() {
    assertThat(codec.decode(codec.encode(probe))).isEqualTo(new Decoded.Valid(probe));
    Envelope receipt = probe.forward().receipt();
    assertThat(receipt.kind()).isEqualTo(Envelope.Kind.RECEIPT);
    assertThat(receipt.hop()).isEqualTo(1);
    assertThat(codec.decode(codec.encode(receipt))).isEqualTo(new Decoded.Valid(receipt));
  }

  @Test
  void sentAtIsTruncatedToWirePrecisionSoReceiptsMatchTheirProbe() {
    Envelope precise = Envelope.probe(new RouteId("r"), UUID.randomUUID(), "o",
        Instant.parse("2026-12-19T04:00:00.123456789Z"), "reply");
    assertThat(precise.sentAt()).isEqualTo(Instant.parse("2026-12-19T04:00:00.123Z"));
    assertThat(codec.decode(codec.encode(precise))).isEqualTo(new Decoded.Valid(precise));
  }

  @Test
  void forwardIncrementsHopAndKeepsIdentity() {
    Envelope next = probe.forward();
    assertThat(next.hop()).isEqualTo(1);
    assertThat(next.id()).isEqualTo(probe.id());
    assertThat(next.sentAt()).isEqualTo(probe.sentAt());
    assertThat(next.replyTo()).isEqualTo(probe.replyTo());
    assertThat(next.kind()).isEqualTo(Envelope.Kind.PROBE);
  }

  @Test
  void anyTamperingInvalidatesTheSignature() {
    for (String field : new String[] {"x-pulse-hop", "x-pulse-route", "x-pulse-id",
        "x-pulse-sent-at", "x-pulse-reply-to", "x-pulse-kind", "x-pulse-origin"}) {
      Map<String, String> p = new HashMap<>(codec.encode(probe).properties());
      p.put(field, field.equals("x-pulse-hop") ? "1" : field.equals("x-pulse-kind") ? "RECEIPT"
          : field.equals("x-pulse-sent-at") ? "1" : field.equals("x-pulse-id")
          ? UUID.randomUUID().toString() : "tampered");
      assertThat(codec.decode(new WireMessage(p)))
          .as(field)
          .isEqualTo(new Decoded.Rejected(Rejection.SIGNATURE));
    }
  }

  @Test
  void addingAnExtraPulsePropertyInvalidatesTheSignature() {
    Map<String, String> p = new HashMap<>(codec.encode(probe).properties());
    p.put("x-pulse-extra", "x");
    assertThat(codec.decode(new WireMessage(p))).isEqualTo(new Decoded.Rejected(Rejection.SIGNATURE));
  }

  @Test
  void foreignPropertiesDoNotMatter() {
    Map<String, String> p = new HashMap<>(codec.encode(probe).properties());
    p.put("traceparent", "00-abc");
    assertThat(codec.decode(new WireMessage(p))).isEqualTo(new Decoded.Valid(probe));
  }

  @Test
  void signatureDoesNotDependOnMapOrdering() {
    Map<String, String> sorted = new TreeMap<>(codec.encode(probe).properties());
    assertThat(codec.decode(new WireMessage(sorted))).isEqualTo(new Decoded.Valid(probe));
  }

  @Test
  void aDifferentKeyIsRejected() {
    ProbeCodec other = new ProbeCodec("ffffffffffffffffffffffffffffffff");
    assertThat(other.decode(codec.encode(probe))).isEqualTo(new Decoded.Rejected(Rejection.SIGNATURE));
  }

  @Test
  void missingSignatureIsRejected() {
    Map<String, String> p = new HashMap<>(codec.encode(probe).properties());
    p.remove("x-pulse-sig");
    assertThat(codec.decode(new WireMessage(p))).isEqualTo(new Decoded.Rejected(Rejection.SIGNATURE));
  }

  @Test
  void messagesWithoutTheMarkerAreNotProbes() {
    assertThat(codec.decode(new WireMessage(Map.of("x-other", "1"))))
        .isEqualTo(new Decoded.Rejected(Rejection.NOT_A_PROBE));
  }

  @Test
  void validlySignedButMalformedMessagesAreRejectedAsMalformed() {
    Map<String, String> p = new HashMap<>(codec.encode(probe).properties());
    p.put("x-pulse-hop", "not-a-number");
    assertThat(codec.decode(codec.resign(p))).isEqualTo(new Decoded.Rejected(Rejection.MALFORMED));
    p.put("x-pulse-hop", "-1");
    assertThat(codec.decode(codec.resign(p))).isEqualTo(new Decoded.Rejected(Rejection.MALFORMED));
    p.put("x-pulse-hop", "0");
    p.remove("x-pulse-origin");
    assertThat(codec.decode(codec.resign(p))).isEqualTo(new Decoded.Rejected(Rejection.MALFORMED));
    p.put("x-pulse-origin", "orders");
    p.put("x-pulse-kind", "PING");
    assertThat(codec.decode(codec.resign(p))).isEqualTo(new Decoded.Rejected(Rejection.MALFORMED));
    p.put("x-pulse-kind", "PROBE");
    p.put("x-pulse-id", "nope");
    assertThat(codec.decode(codec.resign(p))).isEqualTo(new Decoded.Rejected(Rejection.MALFORMED));
    p.put("x-pulse-id", UUID.randomUUID().toString());
    p.put("x-pulse-route", "bad route");
    assertThat(codec.decode(codec.resign(p))).isEqualTo(new Decoded.Rejected(Rejection.MALFORMED));
  }

  @Test
  void shortKeysAreRefusedSecureByDefault() {
    assertThatThrownBy(() -> new ProbeCodec("short"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("32");
  }

  @Test
  void markerDetectionIsDeliberatelyLenientSoGuardsSwallowAnythingMarked() {
    assertThat(ProbeMarker.isProbe(Map.of(ProbeMarker.PROPERTY, "true"))).isTrue();
    assertThat(ProbeMarker.isProbe(Map.of(ProbeMarker.PROPERTY, Boolean.FALSE))).isTrue();
    assertThat(ProbeMarker.isProbe(Map.of("x-something", "true"))).isFalse();
    assertThat(ProbeMarker.isProbe(Map.of())).isFalse();
  }
}
