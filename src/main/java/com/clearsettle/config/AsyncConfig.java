
package com.clearsettle.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

@Configuration
@EnableAsync
public class AsyncConfig {

    private static final Logger log =
            LoggerFactory.getLogger(AsyncConfig.class);

    @Bean(name = "complianceAiExecutor")
    public Executor complianceAiExecutor() {

        ThreadPoolTaskExecutor executor =
                new ThreadPoolTaskExecutor();

        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(50);

        executor.setThreadNamePrefix("compliance-ai-");

        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);

        executor.setRejectedExecutionHandler((task, pool) ->
                log.error(
                        "AI compliance task rejected. Active threads: {}, queued tasks: {}",
                        pool.getActiveCount(),
                        pool.getQueue().size()
                )
        );

        executor.initialize();

        return executor;
    }
}