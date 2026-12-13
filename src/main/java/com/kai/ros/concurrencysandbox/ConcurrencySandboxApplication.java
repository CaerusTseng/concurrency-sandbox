package com.kai.ros.concurrencysandbox;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class ConcurrencySandboxApplication {

	public static void main(String[] args) {
		SpringApplication.run(ConcurrencySandboxApplication.class, args);
	}

}
