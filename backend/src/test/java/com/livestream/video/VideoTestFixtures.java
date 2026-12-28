package com.livestream.video;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

final class VideoTestFixtures {
    private record Broadcast(long id, String setting) {}
    private final JdbcTemplate db;
    private final List<Broadcast> existing;

    VideoTestFixtures(JdbcTemplate db) {
        this.db = db;
        // 공유 테스트 스키마의 다른 방송이 녹화 대조 회차에서 자리를 차지하지 않게 한다.
        existing = db.query("""
                SELECT id,replay_setting FROM broadcast
                WHERE ended_at IS NULL AND replay_setting IN ('AUTO','REVIEW')
                """, (row, index) -> new Broadcast(row.getLong(1), row.getString(2)));
        db.update("""
                UPDATE broadcast SET replay_setting='NONE'
                WHERE ended_at IS NULL AND replay_setting IN ('AUTO','REVIEW')
                """);
    }

    void restore() {
        for (var broadcast : existing) {
            db.update("UPDATE broadcast SET replay_setting=? WHERE id=? AND replay_setting='NONE'",
                    broadcast.setting(), broadcast.id());
        }
    }
}
