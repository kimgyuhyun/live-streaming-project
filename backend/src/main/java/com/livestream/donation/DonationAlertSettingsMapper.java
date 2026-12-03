package com.livestream.donation;

import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface DonationAlertSettingsMapper {

    Optional<DonationAlertSettings> findByChannelId(long channelId);

    Optional<Long> findOwnedChannelForUpdate(long memberId);

    void merge(@Param("channelId") long channelId, @Param("settings") DonationAlertSettings settings);
}
