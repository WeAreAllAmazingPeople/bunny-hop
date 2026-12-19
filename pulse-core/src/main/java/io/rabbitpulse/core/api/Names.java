package io.rabbitpulse.core.api;

import java.util.regex.Pattern;

/** Validation of the identifiers that end up in RabbitMQ names and wire properties. */
final class Names {
  /** Prefix reserved for probe lanes; business endpoints may never use it. */
  static final String RESERVED_PREFIX = "pulse.";

  private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

  private Names() {}

  static String token(String value, String what) {
    if (!TOKEN.matcher(value).matches()) {
      throw new IllegalArgumentException(
          what + " must match " + TOKEN.pattern() + " but was '" + value + "'");
    }
    return value;
  }

  static String endpoint(String value) {
    token(value, "endpoint name");
    if (value.startsWith(RESERVED_PREFIX)) {
      throw new IllegalArgumentException(
          "endpoint name '" + value + "' uses the reserved prefix '" + RESERVED_PREFIX + "'");
    }
    return value;
  }
}
