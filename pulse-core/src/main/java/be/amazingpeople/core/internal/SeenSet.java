package be.amazingpeople.core.internal;

import java.util.LinkedHashMap;
import java.util.Map;

/** Bounded, thread-safe "have I seen this key recently" set (LRU eviction). */
final class SeenSet {
  private final Lru seen;

  SeenSet(int capacity) {
    this.seen = new Lru(capacity);
  }

  /** True if the key was new. */
  synchronized boolean add(String key) {
    return seen.put(key, Boolean.TRUE) == null;
  }

  synchronized int size() {
    return seen.size();
  }

  private static final class Lru extends LinkedHashMap<String, Boolean> {
    private static final long serialVersionUID = 1L;
    private final int capacity;

    Lru(int capacity) {
      super(16, 0.75f, false);
      this.capacity = capacity;
    }

    @Override
    protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
      return size() > capacity;
    }
  }
}
