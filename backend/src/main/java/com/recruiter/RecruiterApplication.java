package com.recruiter;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class RecruiterApplication {
    public static void main(String[] args) {
        SpringApplication.run(RecruiterApplication.class, args);
    }
}
