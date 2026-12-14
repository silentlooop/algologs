package com.algologs;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AlgologsApplication {

    public static void main(String[] args) {
        SpringApplication.run(AlgologsApplication.class, args);
    }
}
