package be.amazingpeople.demo;

import com.rabbitmq.client.amqp.Message;
import be.amazingpeople.core.api.ProbeMarker;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/** Every business handler reports what it received; a probe here would violate I-SAFE-1. */
@Component
public class GroundTruth {
  private final AtomicLong probesSeenByBusiness = new AtomicLong();

  void observe(Message message) {
    if (message.hasProperty(ProbeMarker.PROPERTY)) {
      probesSeenByBusiness.incrementAndGet();
    }
  }

  public long probesSeenByBusiness() {
    return probesSeenByBusiness.get();
  }
}
