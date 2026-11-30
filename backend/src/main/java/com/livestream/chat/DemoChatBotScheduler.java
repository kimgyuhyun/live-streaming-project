package com.livestream.chat;

import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class DemoChatBotScheduler {

    private final DemoChatBot bot;

    DemoChatBotScheduler(DemoChatBot bot) {
        this.bot = bot;
    }

    @Scheduled(fixedRate = 5, timeUnit = TimeUnit.SECONDS)
    void run() {
        bot.run();
    }
}
