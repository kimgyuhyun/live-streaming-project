package com.livestream.notification;

import com.livestream.UniqueSuffix;
import com.livestream.member.LoginMember;
import com.livestream.member.Role;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;

// 앱 하나에 회원·채널·알림·로그인 세션을 만들어 준다
final class StreamTestData {

    private final JdbcTemplate db;
    private final SessionRepository<Session> sessions;
    final NotificationService service;
    final long channel;

    @SuppressWarnings("unchecked")
    StreamTestData(ApplicationContext app) {
        db = app.getBean(JdbcTemplate.class);
        sessions = (SessionRepository<Session>) app.getBean(SessionRepository.class);
        service = app.getBean(NotificationService.class);
        long owner = member();
        db.update("INSERT INTO channel(member_id, name) VALUES (?, '하늘')", owner);
        channel = number("SELECT id FROM channel WHERE member_id = ?", owner);
        db.update("UPDATE channel SET title = '첫 방송' WHERE id = ?", channel);
    }

    long member() {
        String name = "전달" + UniqueSuffix.next();
        db.update("INSERT INTO member(email, password_hash, nickname, role) VALUES (?, 'x', ?, 'MEMBER')",
                name + "@example.com", name);
        return number("SELECT id FROM member WHERE nickname = ?", name);
    }

    long follower() {
        long member = member();
        db.update("INSERT INTO follow(member_id, channel_id, notify_since) VALUES (?, ?, SYSTIMESTAMP - 1)", member, channel);
        return member;
    }

    // 방송을 하나 시작하고 끝낸 뒤 그 번호를 준다
    long broadcast() {
        db.update("INSERT INTO broadcast(channel_id, started_at, ended_at) VALUES (?, SYSTIMESTAMP, SYSTIMESTAMP)", channel);
        return number("SELECT MAX(id) FROM broadcast WHERE channel_id = ?", channel);
    }

    long notified() {
        long id = broadcast();
        service.create(id);
        return id;
    }

    Login login(long memberId) {
        Session session = sessions.createSession();
        session.setAttribute("SPRING_SECURITY_CONTEXT", new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(new LoginMember(memberId, Role.MEMBER), null, List.of())));
        sessions.save(session);
        return new Login(session.getId());
    }

    void logout(Login login) {
        sessions.deleteById(login.sessionId());
    }

    private long number(String sql, Object... args) {
        return db.queryForObject(sql, Long.class, args);
    }

    record Login(String sessionId) {
        String cookie() {
            return "SESSION=" + Base64.getEncoder().encodeToString(sessionId.getBytes(StandardCharsets.UTF_8));
        }
    }
}
