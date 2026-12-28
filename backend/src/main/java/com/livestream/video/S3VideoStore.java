package com.livestream.video;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.retries.StandardRetryStrategy;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Component
class S3VideoStore implements VideoStore {
    private final String bucket;
    private final S3Client client;
    private final S3Presigner signer;

    S3VideoStore(VideoConfiguration.Settings settings) {
        bucket = settings.bucket();
        if (!Stream.of(bucket, settings.accessKey(), settings.secretKey(), settings.endpoint(), settings.browserEndpoint())
                .allMatch(StringUtils::hasText)) {
            client = null;
            signer = null;
            return;
        }
        var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create(
                settings.accessKey(), settings.secretKey()));
        var options = S3Configuration.builder().pathStyleAccessEnabled(true).chunkedEncodingEnabled(false).build();
        client = S3Client.builder().endpointOverride(URI.create(settings.endpoint()))
                .region(Region.of("auto")).serviceConfiguration(options).credentialsProvider(credentials)
                .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(2))
                        .socketTimeout(Duration.ofSeconds(10)))
                .overrideConfiguration(config -> config.retryStrategy(StandardRetryStrategy.builder().maxAttempts(1).build())
                        .apiCallTimeout(Duration.ofSeconds(10))).build();
        signer = S3Presigner.builder().endpointOverride(URI.create(settings.browserEndpoint()))
                .region(Region.of("auto")).serviceConfiguration(options).credentialsProvider(credentials).build();
    }

    @Override
    public boolean configured() {
        return client != null;
    }

    @Override
    public void put(String key, Path file) {
        try {
            client.putObject(request -> request.bucket(bucket).key(key).contentType("video/mp4")
                    .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofMinutes(10))),
                    RequestBody.fromFile(file));
        } catch (SdkException failure) {
            throw new IllegalStateException("동영상 저장 실패");
        }
    }

    @Override
    public void delete(String key) {
        try {
            client.deleteObject(request -> request.bucket(bucket).key(key));
        } catch (SdkException failure) {
            throw new IllegalStateException("동영상 삭제 실패");
        }
    }

    @Override
    public java.util.Map<String, java.time.Instant> list() {
        var objects = new java.util.HashMap<String, java.time.Instant>();
        try {
            client.listObjectsV2Paginator(request -> request.bucket(bucket).prefix("videos/")).contents()
                    .forEach(object -> objects.put(object.key(), object.lastModified()));
            return objects;
        } catch (SdkException failure) {
            throw new IllegalStateException("동영상 목록 조회 실패");
        }
    }

    @Override
    public long size(String key) {
        try {
            return client.headObject(request -> request.bucket(bucket).key(key)).contentLength();
        } catch (SdkException failure) {
            throw new IllegalStateException("동영상 크기 확인 실패");
        }
    }

    @Override
    public SignedUrl signGet(String key) {
        if (!configured()) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        try {
            var link = signer.presignGetObject(request -> request.signatureDuration(Duration.ofHours(1))
                    .getObjectRequest(get -> get.bucket(bucket).key(key)));
            return new SignedUrl(link.url().toString(), link.expiration());
        } catch (SdkException failure) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    @PreDestroy
    void close() {
        if (configured()) {
            signer.close();
            client.close();
        }
    }
}
