package com.livestream.notification;

import java.util.List;
import org.springframework.stereotype.Service;

@Service
class NotificationService {
    int create(long broadcastId) { throw new UnsupportedOperationException("not implemented"); }
    NotificationPage list(long memberId, Long before) { throw new UnsupportedOperationException("not implemented"); }
    UnreadResponse unread(long memberId) { throw new UnsupportedOperationException("not implemented"); }
    ReadResponse markRead(long memberId, List<Long> broadcastIds) { throw new UnsupportedOperationException("not implemented"); }
}
