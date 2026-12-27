package com.livestream.video;

import java.nio.file.Path;
import java.time.Clock;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(VideoConfiguration.Settings.class)
class VideoConfiguration {
    @ConfigurationProperties("app.video")
    record Settings(String endpoint, String browserEndpoint, String bucket, String accessKey, String secretKey,
                    Path recordings, Path images) {}

    @Bean
    Clock videoClock() {
        return Clock.systemUTC();
    }
}
