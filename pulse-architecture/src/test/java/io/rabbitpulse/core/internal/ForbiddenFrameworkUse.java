package io.rabbitpulse.core.internal;

/** Fixture (test-only): a core class that breaks the purity rule, to prove the rule bites. */
public final class ForbiddenFrameworkUse {
  Object leak() {
    return org.springframework.boot.autoconfigure.AutoConfiguration.class;
  }
}
