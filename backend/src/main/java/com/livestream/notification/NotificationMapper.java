package com.livestream.notification;

import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface NotificationMapper {
    LocalDateTime databaseNow();
    int deleteExpiredBatch(long broadcastId);
}
