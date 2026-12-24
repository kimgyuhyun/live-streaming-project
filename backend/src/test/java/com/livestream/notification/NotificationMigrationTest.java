package com.livestream.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.oracle.OracleContainer;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class NotificationMigrationTest {
    @Autowired OracleContainer oracle;

    @Nested
    class Migration {
        @Test
        @DisplayName("should enable existing follows from migration time when upgrading from V30")
        void upgrade() throws Exception {
            String schema = "V31_" + ProcessHandle.current().pid() + "_" + UniqueSuffix.next();
            String url = oracle.getJdbcUrl();
            var system = new JdbcTemplate(new DriverManagerDataSource(url, "system", oracle.getPassword()));
            system.execute("CREATE USER " + schema + " IDENTIFIED BY v31test DEFAULT TABLESPACE users QUOTA UNLIMITED ON users");
            try {
                system.execute("GRANT CREATE SESSION, CREATE TABLE, CREATE SEQUENCE TO " + schema);
                var source = new DriverManagerDataSource(url, schema, "v31test");
                Flyway.configure().dataSource(source).target("30").load().migrate();
                var db = new JdbcTemplate(source);
                db.update("INSERT INTO member(email,password_hash,nickname,role) VALUES ('one@test.com','x','one','MEMBER')");
                db.update("INSERT INTO member(email,password_hash,nickname,role) VALUES ('two@test.com','x','two','STREAMER')");
                db.update("INSERT INTO channel(member_id,name) SELECT id,'two' FROM member WHERE nickname='two'");
                db.update("""
                        INSERT INTO follow(member_id,channel_id,created_at)
                        SELECT m.id,c.id,SYSTIMESTAMP - INTERVAL '1' DAY FROM member m CROSS JOIN channel c WHERE m.nickname='one'
                        """);
                var before = db.queryForObject("SELECT CAST(SYSTIMESTAMP AS TIMESTAMP) FROM dual", java.time.LocalDateTime.class);
                var pending = Flyway.configure().dataSource(source).load().info().pending();
                assertThat(pending).extracting(info -> info.getVersion().toString()).contains("31");
                assertThat(Flyway.configure().dataSource(source).target("31").load().migrate().migrationsExecuted).isOne();
                // Docker의 시계는 1초 안팎씩 뒤로 갈 수 있어 앞뒤로 1분을 더 본다. 팔로우한 때(하루 전)로 채우면 여전히 걸린다.
                // SYSTIMESTAMP를 그대로 비교하면 notify_since를 세션 시간대로 읽어 한국에서는 9시간 뒤까지 통과한다
                String filledNow = """
                        SELECT COUNT(*) FROM follow
                        WHERE notify_since BETWEEN ? AND CAST(SYSTIMESTAMP AS TIMESTAMP) + INTERVAL '1' MINUTE
                        """;
                assertThat(db.queryForObject(filledNow, Integer.class, before.minusMinutes(1))).isOne();
            } finally {
                system.execute("DROP USER " + schema + " CASCADE");
            }
        }
    }
}
