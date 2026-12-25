package com.livestream.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// 저장된 값과 횟수는 ChannelImageIntegrationTest가 실제 Oracle·Redis로 본다
class ChannelImageServiceTest {

    private static final long MEMBER_ID = 1L;
    private static final long CHANNEL_ID = 7L;

    @TempDir
    private Path directory;

    private final ChannelMapper channelMapper = mock(ChannelMapper.class);
    private final ChannelImageRateLimiter rateLimiter = mock(ChannelImageRateLimiter.class);
    private ChannelImageService service;

    @BeforeEach
    void setUp() {
        Channel channel = new Channel(MEMBER_ID, "방송채널", "");
        channel.setId(CHANNEL_ID);
        given(channelMapper.findByMemberId(MEMBER_ID)).willReturn(Optional.of(channel));
        service = new ChannelImageService(channelMapper, mock(ChannelService.class), rateLimiter,
                new ChannelImageFiles(directory));
    }

    private long storedFiles() throws Exception {
        try (var listed = Files.list(directory)) {
            return listed.count();
        }
    }

    private void assertRejected(ErrorCode code, String contentType, InputStream body) {
        assertThatThrownBy(() -> service.upload(MEMBER_ID, ChannelImageKind.PROFILE, contentType, body))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(code));
    }

    @Nested
    @DisplayName("ChannelImageService.upload")
    class Upload {

        @Test
        @DisplayName("should accept a body of 1048576 bytes but reject 1048577 bytes with IMAGE_TOO_LARGE")
        void bodyLimit() throws Exception {
            byte[] jpeg = ChannelImageSamples.jpeg(320, 320);

            service.upload(MEMBER_ID, ChannelImageKind.PROFILE, "image/jpeg",
                    new ByteArrayInputStream(Arrays.copyOf(jpeg, 1_048_576)));
            assertThat(storedFiles()).isEqualTo(1);

            assertRejected(ErrorCode.IMAGE_TOO_LARGE, "image/jpeg",
                    new ByteArrayInputStream(Arrays.copyOf(jpeg, 1_048_577)));
            assertThat(storedFiles()).isEqualTo(1);
        }

        @Test
        @DisplayName("should count the upload and reject with IMAGE_INVALID when the content type is not image/jpeg")
        void wrongContentType() throws Exception {
            for (String contentType : new String[] {"image/png", "application/json", "jpeg", null}) {
                assertRejected(ErrorCode.IMAGE_INVALID, contentType,
                        new ByteArrayInputStream(ChannelImageSamples.jpeg(320, 320)));
            }

            verify(rateLimiter, times(4)).check(CHANNEL_ID);
            assertThat(storedFiles()).isZero();
        }

        @Test
        @DisplayName("should not read the body when the upload limit is exceeded")
        void leavesBodyUnread() throws Exception {
            willThrow(new BusinessException(ErrorCode.IMAGE_RATE_LIMITED)).given(rateLimiter).check(CHANNEL_ID);
            InputStream body = mock(InputStream.class);

            assertRejected(ErrorCode.IMAGE_RATE_LIMITED, "image/jpeg", body);

            verifyNoInteractions(body);
            assertThat(storedFiles()).isZero();
        }
    }
}
