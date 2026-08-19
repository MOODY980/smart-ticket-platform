package com.platform.ticket;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@MapperScan("com.platform.ticket.mapper")
@EnableScheduling
public class SmartTicketApplication {
    public static void main(String[] args) {
        SpringApplication.run(SmartTicketApplication.class, args);
    }
}
