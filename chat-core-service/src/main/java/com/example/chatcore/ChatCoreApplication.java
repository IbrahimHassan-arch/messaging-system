package com.example.chatcore;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = {"com.example.chatcore", "com.example.common"})
public class ChatCoreApplication {

    public static void main(String[] args) {
        SpringApplication.run(ChatCoreApplication.class, args);
    }
}
