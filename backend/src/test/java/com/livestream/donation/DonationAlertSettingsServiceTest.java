package com.livestream.donation;

import static com.livestream.donation.DonationAlertSettings.TtsRate.NORMAL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.livestream.channel.Channel;
import com.livestream.channel.ChannelMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class DonationAlertSettingsServiceTest {

    private final ChannelMapper channels = mock(ChannelMapper.class);
    private final DonationAlertSettingsMapper mapper = mock(DonationAlertSettingsMapper.class);
    private final DonationAlertSettingsService service = new DonationAlertSettingsService(channels, mapper);

    @Nested
    class Get {
        @Test
        @DisplayName("should use the default values when the settings mapper has no saved row")
        void defaults() {
            given(channels.findById(7)).willReturn(Optional.of(new Channel(19, "채널", "")));
            given(mapper.findByChannelId(7)).willReturn(Optional.empty());

            assertThat(service.get(7)).isEqualTo(new DonationAlertSettings(true, 70, true, 70, NORMAL));
        }
    }

    @Nested
    class Save {
        @Test
        @DisplayName("should reject invalid settings before touching persistence")
        void validateBeforePersistence() {
            var invalid = List.of(
                    new DonationAlertSettings(null, 70, true, 70, NORMAL),
                    new DonationAlertSettings(true, null, true, 70, NORMAL),
                    new DonationAlertSettings(true, 70, null, 70, NORMAL),
                    new DonationAlertSettings(true, 70, true, null, NORMAL),
                    new DonationAlertSettings(true, 70, true, 70, null),
                    new DonationAlertSettings(true, -1, true, 70, NORMAL),
                    new DonationAlertSettings(true, 70, true, 101, NORMAL));
            for (DonationAlertSettings input : invalid) {
                assertThatThrownBy(() -> service.save(19, input))
                        .isInstanceOfSatisfying(BusinessException.class,
                                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_INPUT));
            }
            verifyNoInteractions(channels, mapper);
        }
    }
}
