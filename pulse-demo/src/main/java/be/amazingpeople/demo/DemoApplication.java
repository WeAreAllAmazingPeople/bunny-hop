package be.amazingpeople.demo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** Run once per service: {@code --spring.profiles.active=orders|payments|shipping}. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class DemoApplication {
  public static void main(String[] args) {
    SpringApplication.run(DemoApplication.class, args);
  }
}
