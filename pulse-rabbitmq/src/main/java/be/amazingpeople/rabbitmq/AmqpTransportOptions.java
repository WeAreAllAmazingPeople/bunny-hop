package be.amazingpeople.rabbitmq;

import com.rabbitmq.client.amqp.ByteCapacity;
import com.rabbitmq.client.amqp.Management;
import java.time.Duration;

/**
 * Transport tuning. Probe-lane declarations must be identical on every service (RabbitMQ refuses
 * re-declarations with different arguments), so only change these topology-wide.
 *
 * @param publishTimeout how long to wait for the broker's confirmation
 * @param replyTtl life of a receipt in an origin's reply queue
 * @param laneQueueType queue type of shadow/local probe queues
 * @param laneMaxLength probe queues keep at most this many messages (drop-head): a dead consumer
 *     never accumulates probes (Constitution I.3)
 * @param laneStreamMaxBytes retention of shadow/local probe streams
 */
public record AmqpTransportOptions(
    Duration publishTimeout,
    Duration replyTtl,
    Management.QueueType laneQueueType,
    long laneMaxLength,
    ByteCapacity laneStreamMaxBytes) {

  public static AmqpTransportOptions defaults() {
    return new AmqpTransportOptions(
        Duration.ofSeconds(5),
        Duration.ofSeconds(60),
        Management.QueueType.QUORUM,
        100,
        ByteCapacity.MB(10));
  }
}
