package com.cloudvault;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class CloudvaultApplication {

	public static void main(String[] args) {
		SpringApplication.run(CloudvaultApplication.class, args);
	}

}