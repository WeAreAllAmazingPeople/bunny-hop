package be.amazingpeople.core.internal;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bounded, thread-safe "have I seen this key recently" set: when full, the key added first is
 * forgotten. Composition, not a {@link LinkedHashMap} subclass, so it inherits no clone or
 * serialisation behaviour (CodeQL "No clone method", F-39).
 */
final class SeenSet {
  private final int capacity;
  private final Map<String, Boolean> seen = new LinkedHashMap<>();

  SeenSet(int capacity) {
    this.capacity = capacity;
  }

  /** True if the key was new. */
  synchronized boolean add(String key) {
    if (seen.put(key, Boolean.TRUE) != null) {
      return false;
    }
    if (seen.size() > capacity) {
      Iterator<String> oldest = seen.keySet().iterator();
      oldest.next();
      oldest.remove();
    }
    return true;
  }

  synchronized int size() {
    return seen.size();
  }
}
