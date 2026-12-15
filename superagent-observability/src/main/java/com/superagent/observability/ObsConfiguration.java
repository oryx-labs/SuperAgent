package com.superagent.observability;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** The retention job is scheduled; keeping that here makes the module self-contained. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class ObsConfiguration {
}
