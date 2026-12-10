package org.itmo.backend;

import org.itmo.backend.streaming.MeterStreamer;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties
public class Main {
    static void main(String[] args) {
        if (args.length == 1 && args[0].equals("--streamer")) {
            try (var context = new SpringApplicationBuilder(Main.class).web(WebApplicationType.NONE).run()) {
                context.getBean(MeterStreamer.class).publish();
            }
            return;
        }
        SpringApplication.run(Main.class, args);
    }
}
