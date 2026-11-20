package com.payroute.common;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/** @Async runs on the virtual-thread executor Boot provides when virtual threads are enabled. */
@Configuration
@EnableAsync
public class AsyncConfig {
}
