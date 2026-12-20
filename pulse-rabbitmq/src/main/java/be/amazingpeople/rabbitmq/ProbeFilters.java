package be.amazingpeople.rabbitmq;

import com.rabbitmq.client.amqp.Consumer;
import com.rabbitmq.client.amqp.ConsumerBuilder;
import com.rabbitmq.client.amqp.Message;
import be.amazingpeople.core.api.InBandGuard;
import be.amazingpeople.core.api.ProbeMarker;
import java.util.HashMap;
import java.util.Map;

/** What business consumers of in-band endpoints add so probes never reach business code. */
public final class ProbeFilters {

  /** Per-message server-side filter (RabbitMQ 4.2+ SQL filter expressions on streams). */
  public static final String EXCLUDE_PROBES_SQL = "[" + ProbeMarker.PROPERTY + "] IS NULL";

  private ProbeFilters() {}

  /**
   * Business consumer of an in-band <b>stream</b>: the broker drops probes before delivery.
   *
   * <pre>{@code
   * ProbeFilters.excludeProbes(builder.stream().offset(FIRST)).builder().build();
   * }</pre>
   */
  public static ConsumerBuilder.StreamOptions excludeProbes(ConsumerBuilder.StreamOptions stream) {
    return stream.filter().sql(EXCLUDE_PROBES_SQL).stream();
  }

  /**
   * Business consumer of an in-band <b>queue</b>: probes are handed to pulse and accepted;
   * everything else goes to {@code business}.
   */
  public static Consumer.MessageHandler guarded(InBandGuard guard, Consumer.MessageHandler business) {
    return (context, message) -> {
      if (guard.intercept(applicationProperties(message))) {
        context.accept();
      } else {
        business.handle(context, message);
      }
    };
  }

  static Map<String, Object> applicationProperties(Message message) {
    Map<String, Object> properties = new HashMap<>();
    message.forEachProperty(
        (k, v) -> {
          if (k != null && v != null) {
            properties.put(k, v);
          }
        });
    return properties;
  }
}
