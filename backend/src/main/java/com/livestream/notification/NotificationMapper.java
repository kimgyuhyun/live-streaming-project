package com.livestream.notification;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface NotificationMapper {
    LocalDateTime databaseNow();

    List<Long> findPending(LocalDateTime after);

    int insertNotice(long broadcastId);

    int insertNotifications(long broadcastId);

    NewNotification findNew(long broadcastId);

    List<Long> findRecipients(long broadcastId);

    List<NotificationItem> findPage(@Param("memberId") long memberId, @Param("before") Long before,
                                    @Param("limit") int limit);

    List<Long> findUnread(long memberId);

    int markRead(@Param("memberId") long memberId, @Param("ids") List<Long> ids,
                 @Param("readAt") LocalDateTime readAt);

    List<Long> findExpired(LocalDateTime cutoff);

    int deleteExpiredBatch(long broadcastId);

    void deleteNotice(long broadcastId);
}
