package au.arion;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
@EnableScheduling
class Runtime {
    // Feed I/O is bounded here: four workers match the shared rate limit, and a full queue
    // rejects new polls (they are retried on the next tick) instead of growing without limit.
    @Bean
    TaskExecutor feedExecutor() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("feed-");
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(500);
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.initialize();
        return executor;
    }
}
