package com.livestream.donation;

import static com.livestream.donation.DonationAlertSettings.TtsRate.FAST;
import static com.livestream.donation.DonationAlertSettings.TtsRate.FASTER;
import static com.livestream.donation.DonationAlertSettings.TtsRate.NORMAL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.livestream.TestcontainersConfiguration;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.test.autoconfigure.MybatisTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@MybatisTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TestcontainersConfiguration.class, DonationAlertSettingsService.class})
class DonationAlertSettingsMapperTest {

    private static final DonationAlertSettings FIRST = new DonationAlertSettings(false, 30, true, 100, FASTER);
    private static final DonationAlertSettings SECOND = new DonationAlertSettings(true, 0, false, 50, FAST);

    @Autowired JdbcTemplate jdbc;
    @Autowired DonationAlertSettingsMapper mapper;
    @Autowired DonationAlertSettingsService service;

    private record Owner(long memberId, long channelId) {}

    private Owner createChannel() {
        String nickname = UUID.randomUUID().toString().substring(0, 12);
        jdbc.update("INSERT INTO member (email, password_hash, nickname, role) VALUES (?, 'test', ?, 'STREAMER')",
                nickname + "@example.com", nickname);
        long memberId = jdbc.queryForObject("SELECT id FROM member WHERE nickname = ?", Long.class, nickname);
        jdbc.update("INSERT INTO channel (member_id, name) VALUES (?, ?)", memberId, nickname);
        long channelId = jdbc.queryForObject("SELECT id FROM channel WHERE member_id = ?", Long.class, memberId);
        return new Owner(memberId, channelId);
    }

    @Nested
    class Get {
        @Test
        @DisplayName("should return default settings when an Oracle channel has no alert settings row")
        void defaultsWithoutSavedSettings() {
            Owner owner = createChannel();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM donation_alert_setting WHERE channel_id = ?",
                    Integer.class, owner.channelId())).isZero();

            assertThat(service.get(owner.channelId())).isEqualTo(new DonationAlertSettings(true, 70, true, 70, NORMAL));
        }
    }

    @Nested
    class Save {
        @Test
        @DisplayName("should replace existing settings while keeping one row for the channel")
        void secondSaveOverwritesOneRow() {
            Owner owner = createChannel();
            service.save(owner.memberId(), FIRST);
            service.save(owner.memberId(), SECOND);

            assertThat(mapper.findByChannelId(owner.channelId())).contains(SECOND);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM donation_alert_setting WHERE channel_id = ?",
                    Integer.class, owner.channelId())).isEqualTo(1);
        }

        @Test
        @DisplayName("should leave the other channel settings intact when the owner saves")
        void channelIsolation() {
            Owner first = createChannel();
            Owner second = createChannel();
            service.save(second.memberId(), SECOND);
            service.save(first.memberId(), FIRST);

            assertThat(service.get(first.channelId())).isEqualTo(FIRST);
            assertThat(service.get(second.channelId())).isEqualTo(SECOND);
        }
    }

    @Nested
    class Database {
        @Test
        @DisplayName("should reject an SQL update that sets either volume above 100")
        void enforcedVolumeChecks() {
            Owner owner = createChannel();
            service.save(owner.memberId(), FIRST);

            assertThatThrownBy(() -> jdbc.update(
                    "UPDATE donation_alert_setting SET sound_volume = 101 WHERE channel_id = ?", owner.channelId()))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasCauseInstanceOf(SQLIntegrityConstraintViolationException.class)
                    .hasMessageContaining("ORA-02290")
                    .hasMessageContaining("CK_DONATION_ALERT_SOUND_VOLUME");
            assertThatThrownBy(() -> jdbc.update(
                    "UPDATE donation_alert_setting SET tts_volume = 101 WHERE channel_id = ?", owner.channelId()))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasCauseInstanceOf(SQLIntegrityConstraintViolationException.class)
                    .hasMessageContaining("ORA-02290")
                    .hasMessageContaining("CK_DONATION_ALERT_TTS_VOLUME");
        }
    }
}
