package com.livestream.video;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ChatArchive {
    private final ChatReplayMapper mapper;
    private final JdbcTemplate db;

    ChatArchive(ChatReplayMapper mapper, JdbcTemplate db) {
        this.mapper = mapper;
        this.db = db;
    }

    @Transactional
    void save(long videoId, List<StoredChat> messages) {
        if (messages.isEmpty() || mapper.lockForSave(videoId) == null) return;
        db.batchUpdate("""
                INSERT INTO chat_message(video_id,sent_ms,seq,member_id,nickname,text,streamer)
                VALUES(?,?,?,?,?,?,?)
                """, messages, 500, (statement, message) -> {
            statement.setLong(1, videoId);
            statement.setLong(2, message.sentMs());
            statement.setLong(3, message.seq());
            statement.setLong(4, message.memberId());
            statement.setString(5, message.nickname());
            statement.setString(6, message.text());
            statement.setInt(7, message.streamer() ? 1 : 0);
        });
    }

    void delete(long videoId) {
        while (mapper.deleteBatch(videoId) == 1000) {
            // 한 번에 지우는 행 수를 제한한다.
        }
    }
}
