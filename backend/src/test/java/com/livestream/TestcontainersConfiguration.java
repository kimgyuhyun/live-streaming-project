package com.livestream;

import com.github.dockerjava.api.command.InspectContainerResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.oracle.OracleContainer;
import org.testcontainers.utility.DockerImageName;

// 오라클 컨테이너는 시작이 느리다(이 PC에서 60~90초). 두 가지로 줄인다.
// 1) 컨테이너를 static으로 두어 설정이 다른 Spring 컨텍스트끼리도 테스트 JVM 하나에서 Oracle·Redis를 하나씩만
//    띄운다(빈 메서드가 새로 만들면 컨텍스트마다 새로 뜬다). 이미 시작한 컨테이너의 start()는 아무것도 하지 않는다.
// 2) Oracle은 Gradle 실행끼리도 같이 쓴다(withReuse). ~/.testcontainers.properties에
//    testcontainers.reuse.enable=true가 있을 때만 켜진다. 없으면 지금처럼 실행마다 새로 띄우고 JVM이 끝날 때 Ryuk이 지운다.
//    같이 쓰는 컨테이너에는 앞 실행의 데이터와 다른 브랜치의 마이그레이션이 남아 있으므로, 실행마다 빈 사용자(스키마)를
//    새로 만들어 그 사용자로 접속한다(RunSchemaOracleContainer). Redis는 몇 초면 떠서 실행마다 새로 띄운다.
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    // 기본 대기 시간은 60초다. 다른 컨테이너와 함께 돌면 이 PC에서 준비까지 80초를 넘겨 테스트가 통째로 실패한다
    private static final OracleContainer ORACLE = new RunSchemaOracleContainer()
            .withStartupTimeout(Duration.ofMinutes(3))
            .withReuse(true);

    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:8.8.4-alpine")).withExposedPorts(6379);

    @Bean
    @ServiceConnection
    OracleContainer oracleContainer() {
        return ORACLE;
    }

    @Bean
    @ServiceConnection(name = "redis")
    GenericContainer<?> redisContainer() {
        return REDIS;
    }

    // 시작(또는 재사용) 직후 이번 실행의 사용자를 만들고, 그 뒤로 getUsername()이 그 이름을 돌려준다.
    // @ServiceConnection과 앱 인스턴스를 하나 더 띄우는 테스트가 getUsername()·getPassword()로 접속하므로 이것만 바꾸면 된다.
    // 비밀번호는 컨테이너 것과 같게 둬서 system 계정 접속(getPassword())도 그대로 된다
    static final class RunSchemaOracleContainer extends OracleContainer {

        // 앞 실행이 남긴 사용자는 만든 지 2시간이 지난 것만 지운다. 다른 worktree에서 동시에 도는 실행의 사용자를 지우지 않게
        private static final String STALE_USERS = "SELECT username FROM dba_users"
                + " WHERE oracle_maintained = 'N' AND username <> UPPER(?) AND created < SYSDATE - 2/24";

        // 접속 중인 사용자는 지울 수 없다(ORA-01940). 그 실행이 끝나면 다음 실행이 지운다
        private static final int USER_CONNECTED = 1940;

        private final String runUser =
                "T_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        private volatile boolean runUserReady;

        RunSchemaOracleContainer() {
            super(DockerImageName.parse("gvenzl/oracle-free:23.26.4-slim-faststart"));
        }

        @Override
        protected void containerIsStarted(InspectContainerResponse containerInfo, boolean reused) {
            super.containerIsStarted(containerInfo, reused);
            try (Connection connection = DriverManager.getConnection(getJdbcUrl(), "system", getPassword());
                    Statement statement = connection.createStatement()) {
                dropStaleUsers(connection, statement);
                statement.execute("CREATE USER " + runUser + " IDENTIFIED BY \"" + getPassword() + "\""
                        + " DEFAULT TABLESPACE users QUOTA UNLIMITED ON users");
                statement.execute("GRANT CONNECT, RESOURCE, CREATE VIEW, CREATE MATERIALIZED VIEW TO " + runUser);
            } catch (SQLException e) {
                throw new IllegalStateException("테스트 실행용 Oracle 사용자를 만들지 못했다", e);
            }
            runUserReady = true;
        }

        private void dropStaleUsers(Connection connection, Statement statement) throws SQLException {
            List<String> stale = new ArrayList<>();
            try (var query = connection.prepareStatement(STALE_USERS)) {
                query.setString(1, super.getUsername());
                try (ResultSet rows = query.executeQuery()) {
                    while (rows.next()) {
                        stale.add(rows.getString(1));
                    }
                }
            }
            for (String user : stale) {
                try {
                    statement.execute("DROP USER \"" + user + "\" CASCADE");
                } catch (SQLException e) {
                    if (e.getErrorCode() != USER_CONNECTED) {
                        throw e;
                    }
                }
            }
        }

        @Override
        public String getUsername() {
            return runUserReady ? runUser : super.getUsername();
        }
    }
}
