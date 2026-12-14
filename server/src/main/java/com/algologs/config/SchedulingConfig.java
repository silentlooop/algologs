package com.algologs.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables {@code @Scheduled} tasks (stuck-job recovery). */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class SchedulingConfig {}
