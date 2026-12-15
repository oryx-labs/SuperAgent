package com.superagent.notify;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** The delivery worker and the detectors are scheduled; enabling here keeps the module self-contained. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class NotifyConfiguration {
}
