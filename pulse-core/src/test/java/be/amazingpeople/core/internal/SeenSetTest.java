package be.amazingpeople.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SeenSetTest {
  @Test
  void remembersUpToCapacityThenForgetsTheOldest() {
    SeenSet seen = new SeenSet(2);
    assertThat(seen.add("a")).isTrue();
    assertThat(seen.add("b")).isTrue();
    assertThat(seen.add("a")).isFalse();
    assertThat(seen.size()).isEqualTo(2);
    assertThat(seen.add("c")).isTrue();
    assertThat(seen.size()).isEqualTo(2);
    assertThat(seen.add("a")).isTrue(); // evicted
  }
}
