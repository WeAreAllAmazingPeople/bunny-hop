package be.amazingpeople.core.spi;

import static org.assertj.core.api.Assertions.assertThat;

import be.amazingpeople.core.api.Endpoint;
import be.amazingpeople.core.api.ExchangeType;
import be.amazingpeople.core.spi.ProbeLane.Mode;
import org.junit.jupiter.api.Test;

class ProbeLaneTest {
  static final Endpoint ROUTED = Endpoint.queue("pay.q").via("orders.x", "order.created", ExchangeType.DIRECT);
  static final Endpoint PLAIN = Endpoint.queue("pay.q");

  @Test
  void shadowLaneHasItsOwnQueueAndAReservedRoutingKey() {
    ProbeLane lane = new ProbeLane(ROUTED, Mode.SHADOW, "payments");
    assertThat(lane.address()).isEqualTo("pulse.shadow.pay.q");
    assertThat(lane.exchange()).isEqualTo("orders.x");
    assertThat(lane.routingKey()).isEqualTo("pulse.shadow.pay.q");
    assertThat(lane.libraryConsumes()).isTrue();
  }

  /**
   * F-42: a business queue bound with "#" on a topic exchange receives every key, and fanout and
   * headers exchanges ignore keys. Only a direct exchange can carry a probe without copying it.
   */
  @Test
  void onlyDirectExchangesCarryProbesOutsideTheBusinessLane() {
    for (ExchangeType type : ExchangeType.values()) {
      if (type == ExchangeType.DEFAULT) {
        continue;
      }
      Endpoint e = Endpoint.queue("pay.q").via("orders.x", "k", type);
      boolean direct = type == ExchangeType.DIRECT;
      for (Mode mode : new Mode[] {Mode.SHADOW, Mode.LOCAL}) {
        ProbeLane lane = new ProbeLane(e, mode, "payments");
        assertThat(lane.exchange()).as(type + " " + mode).isEqualTo(direct ? "orders.x" : null);
        assertThat(lane.routingKey()).as(type + " " + mode).isEqualTo(direct ? lane.address() : null);
      }
      assertThat(new ProbeLane(e, Mode.IN_BAND, "payments").exchange()).isEqualTo("orders.x");
    }
  }

  @Test
  void localLaneIsPerOwner() {
    ProbeLane lane = new ProbeLane(ROUTED, Mode.LOCAL, "orders");
    assertThat(lane.address()).isEqualTo("pulse.local.orders.pay.q");
    assertThat(lane.routingKey()).isEqualTo("pulse.local.orders.pay.q");
    assertThat(lane.libraryConsumes()).isTrue();
  }

  @Test
  void inBandLaneUsesTheBusinessRouting() {
    ProbeLane lane = new ProbeLane(ROUTED, Mode.IN_BAND, "payments");
    assertThat(lane.address()).isEqualTo("pay.q");
    assertThat(lane.exchange()).isEqualTo("orders.x");
    assertThat(lane.routingKey()).isEqualTo("order.created");
  }

  @Test
  void withoutExchangeProbesGoStraightToTheAddress() {
    assertThat(new ProbeLane(PLAIN, Mode.SHADOW, "p").exchange()).isNull();
    assertThat(new ProbeLane(PLAIN, Mode.SHADOW, "p").routingKey()).isNull();
    assertThat(new ProbeLane(PLAIN, Mode.IN_BAND, "p").routingKey()).isNull();
  }

  @Test
  void theLibraryNeverConsumesABusinessQueueButMayReadABusinessStream() {
    assertThat(new ProbeLane(PLAIN, Mode.IN_BAND, "p").libraryConsumes()).isFalse();
    assertThat(new ProbeLane(Endpoint.stream("s"), Mode.IN_BAND, "p").libraryConsumes()).isTrue();
  }
}
