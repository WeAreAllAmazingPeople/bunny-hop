package be.amazingpeople.core.internal;

import be.amazingpeople.core.api.ProbeMarker;
import be.amazingpeople.core.api.RouteId;
import be.amazingpeople.core.spi.WireMessage;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;

/**
 * Encodes envelopes to wire properties and back, signing with HMAC-SHA256 over the canonical form
 * (all {@code x-pulse-*} properties except the signature, sorted). Verification is constant-time.
 */
public final class ProbeCodec {

  static final String PREFIX = "x-pulse-";
  static final String KIND = PREFIX + "kind";
  static final String ROUTE = PREFIX + "route";
  static final String ID = PREFIX + "id";
  static final String ORIGIN = PREFIX + "origin";
  static final String HOP = PREFIX + "hop";
  static final String SENT_AT = PREFIX + "sent-at";
  static final String REPLY_TO = PREFIX + "reply-to";
  static final String SIG = PREFIX + "sig";
  static final int MIN_KEY_LENGTH = 32;
  private static final String HMAC = "HmacSHA256";

  /** Why a message was not accepted. */
  public enum Rejection {
    NOT_A_PROBE,
    SIGNATURE,
    MALFORMED
  }

  /** Outcome of {@link #decode}. */
  public sealed interface Decoded {
    /** A correctly signed, well-formed envelope. */
    record Valid(Envelope envelope) implements Decoded {}

    /** Anything else. */
    record Rejected(Rejection reason) implements Decoded {}
  }

  private final SecretKeySpec key;

  public ProbeCodec(String secret) {
    if (secret.length() < MIN_KEY_LENGTH) {
      throw new IllegalArgumentException(
          "signing key must be at least " + MIN_KEY_LENGTH + " characters");
    }
    this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC);
  }

  public WireMessage encode(Envelope e) {
    Map<String, String> p = new HashMap<>();
    p.put(ProbeMarker.PROPERTY, "true");
    p.put(KIND, e.kind().name());
    p.put(ROUTE, e.route().value());
    p.put(ID, e.id().toString());
    p.put(ORIGIN, e.origin());
    p.put(HOP, Integer.toString(e.hop()));
    p.put(SENT_AT, Long.toString(e.sentAt().toEpochMilli()));
    p.put(REPLY_TO, e.replyTo());
    return resign(p);
  }

  /** Signs arbitrary pulse properties. Package-private use: tests forge well-signed garbage. */
  WireMessage resign(Map<String, String> properties) {
    Map<String, String> p = new HashMap<>(properties);
    p.remove(SIG);
    p.put(SIG, sign(p));
    return new WireMessage(p);
  }

  public Decoded decode(WireMessage message) {
    Map<String, String> p = message.properties();
    if (!ProbeMarker.isProbe(p)) {
      return new Decoded.Rejected(Rejection.NOT_A_PROBE);
    }
    String sig = p.get(SIG);
    if (sig == null
        || !MessageDigest.isEqual(
            sig.getBytes(StandardCharsets.US_ASCII),
            sign(p).getBytes(StandardCharsets.US_ASCII))) {
      return new Decoded.Rejected(Rejection.SIGNATURE);
    }
    try {
      return new Decoded.Valid(
          new Envelope(
              Envelope.Kind.valueOf(required(p, KIND)),
              new RouteId(required(p, ROUTE)),
              UUID.fromString(required(p, ID)),
              required(p, ORIGIN),
              Integer.parseInt(required(p, HOP)),
              Instant.ofEpochMilli(Long.parseLong(required(p, SENT_AT))),
              required(p, REPLY_TO)));
    } catch (IllegalArgumentException malformed) { // includes NumberFormatException
      return new Decoded.Rejected(Rejection.MALFORMED);
    }
  }

  private static String required(Map<String, String> p, String name) {
    @Nullable String v = p.get(name);
    if (v == null) {
      throw new IllegalArgumentException("missing " + name);
    }
    return v;
  }

  private String sign(Map<String, String> properties) {
    StringBuilder canonical = new StringBuilder();
    new TreeMap<>(properties)
        .forEach(
            (k, v) -> {
              if (k.startsWith(PREFIX) && !k.equals(SIG)) {
                canonical.append(k).append('=').append(v).append('\n');
              }
            });
    try {
      Mac mac = Mac.getInstance(HMAC);
      mac.init(key);
      return Base64.getEncoder()
          .encodeToString(mac.doFinal(canonical.toString().getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HmacSHA256 unavailable", e); // every JDK ships it
    }
  }
}
