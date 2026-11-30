package com.example.chatcore.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on @Scheduled (used by the outbox publisher). */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
