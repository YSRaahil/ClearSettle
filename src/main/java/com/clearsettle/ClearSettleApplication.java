package com.clearsettle;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication
@EnableAsync
public class ClearSettleApplication {

    public static void main(String[] args) {
        SpringApplication.run(ClearSettleApplication.class, args);
    }
}
