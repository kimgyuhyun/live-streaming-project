package com.livestream.notification;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class NotificationService {
    private static final int PAGE_SIZE = 20;
    private static final int READ_BATCH_SIZE = 1000;
    private final NotificationMapper mapper;

    NotificationService(NotificationMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional
    int create(long broadcastId) {
        if (mapper.insertNotice(broadcastId) == 0) {
            return 0;
        }
        return mapper.insertNotifications(broadcastId);
    }

    NotificationPage list(long memberId, Long before) {
        if (before != null && before < 1) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        List<NotificationItem> items = new ArrayList<>();
        List<Long> unread = new ArrayList<>();
        for (NotificationItem row : mapper.findPage(memberId, before, PAGE_SIZE + 1)) {
            // 같은 SELECT의 두 번째 묶음은 방송 번호만 담는다.
            if (row.startedAt() == null) {
                unread.add(row.broadcastId());
            } else {
                items.add(row);
            }
        }
        boolean hasMore = items.size() > PAGE_SIZE;
        if (hasMore) {
            items.removeLast();
        }
        return new NotificationPage(items, hasMore, unread);
    }

    UnreadResponse unread(long memberId) {
        return new UnreadResponse(mapper.findUnread(memberId));
    }

    @Transactional
    ReadResponse markRead(long memberId, List<Long> broadcastIds) {
        LocalDateTime readAt = mapper.databaseNow();
        int changed = 0;
        for (int i = 0; i < broadcastIds.size(); i += READ_BATCH_SIZE) {
            int end = Math.min(i + READ_BATCH_SIZE, broadcastIds.size());
            changed += mapper.markRead(memberId, broadcastIds.subList(i, end), readAt);
        }
        return new ReadResponse(changed == 0 ? null : readAt.atOffset(ZoneOffset.UTC));
    }
}
