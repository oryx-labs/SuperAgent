package com.superagent.knowledge;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** The embedding backfill runs on a timer; scheduling is enabled here for the knowledge module. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class KnowledgeConfiguration {
}
