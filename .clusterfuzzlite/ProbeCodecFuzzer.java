package be.amazingpeople.core.internal;

import be.amazingpeople.core.api.ProbeMarker;
import be.amazingpeople.core.internal.ProbeCodec.Decoded;
import be.amazingpeople.core.spi.WireMessage;
import com.code_intelligence.jazzer.api.FuzzedDataProvider;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Fuzzes the one place where bunny-hop reads bytes from strangers. Lives in the codec's package so it
 * can sign garbage: without a valid signature no input would ever get past the HMAC check.
 *
 * <ul>
 *   <li>{@code decode} never throws, whatever the properties;
 *   <li>without our key nothing is accepted;
 *   <li>what is accepted survives encode and decode unchanged.
 * </ul>
 */
public final class ProbeCodecFuzzer {
  private static final ProbeCodec CODEC = new ProbeCodec("fuzzing-key-0123456789abcdef-0123456789");
  private static final List<String> NAMES = List.of(ProbeMarker.PROPERTY, ProbeCodec.KIND,
      ProbeCodec.ROUTE, ProbeCodec.ID, ProbeCodec.ORIGIN, ProbeCodec.HOP, ProbeCodec.SENT_AT,
      ProbeCodec.REPLY_TO, ProbeCodec.SIG);
  /** Starting values close to a real probe, so the fuzzer need not discover a UUID by luck. */
  private static final List<String> TYPICAL = List.of("true", "PROBE", "order-flow",
      "00000000-0000-0001-0000-000000000001", "orders", "0", "1766400000000", "pulse.reply.orders.1",
      "c2ln");

  private ProbeCodecFuzzer() {}

  public static void fuzzerTestOneInput(FuzzedDataProvider data) {
    boolean sign = data.consumeBoolean();
    WireMessage message = new WireMessage(properties(data));
    if (sign) {
      message = CODEC.resign(message.properties());
    }
    if (CODEC.decode(message) instanceof Decoded.Valid valid) {
      if (!sign) {
        throw new IllegalStateException("accepted without our signature: " + message);
      }
      Decoded again = CODEC.decode(CODEC.encode(valid.envelope()));
      if (!again.equals(valid)) {
        throw new IllegalStateException("not stable: " + valid + " became " + again);
      }
    }
  }

  private static Map<String, String> properties(FuzzedDataProvider data) {
    Map<String, String> properties = new HashMap<>();
    for (int i = 0; i < NAMES.size(); i++) {
      String name = NAMES.get(i);
      switch (data.consumeInt(0, 7)) {
        case 0 -> properties.put(name, data.consumeString(64));
        case 1 -> {} // absent
        case 2, 3 -> properties.put(name, wellTyped(name, data));
        default -> properties.put(name, TYPICAL.get(i));
      }
    }
    if (data.consumeBoolean()) {
      properties.put(data.consumeString(32), data.consumeRemainingAsString());
    }
    return properties;
  }

  /** Unusual but parseable: reaches the accepted path, which random strings almost never do. */
  private static String wellTyped(String name, FuzzedDataProvider data) {
    return switch (name) {
      case ProbeCodec.KIND -> data.consumeBoolean() ? "PROBE" : "RECEIPT";
      case ProbeCodec.ID -> new UUID(data.consumeLong(), data.consumeLong()).toString();
      case ProbeCodec.HOP -> Integer.toString(data.consumeInt());
      case ProbeCodec.SENT_AT -> Long.toString(data.consumeLong());
      default -> data.consumeAsciiString(32);
    };
  }
}
