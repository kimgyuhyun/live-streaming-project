package com.livestream.member;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Service;

@Service
public class MemberService {

    private static final String NICKNAME_KEY_PREFIX = "member:nickname:";
    // 채팅이 읽는 닉네임 캐시의 만료. 변경 뒤 Redis 쓰기가 실패해도 옛 닉네임이 이 시간을 넘겨 남지 않는다
    public static final Duration NICKNAME_CACHE_TTL = Duration.ofMinutes(10);

    private final MemberMapper memberMapper;
    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptLimiter loginAttemptLimiter;
    private final FindByIndexNameSessionRepository<? extends Session> sessionRepository;
    private final StringRedisTemplate redis;
    private final SignUpPolicy signUpPolicy;
    // 없는 이메일로 로그인할 때 비교할 해시. 어떤 비밀번호와도 맞지 않는다
    private final String dummyHash;

    @Autowired
    public MemberService(MemberMapper memberMapper, PasswordEncoder passwordEncoder,
                         LoginAttemptLimiter loginAttemptLimiter,
                         FindByIndexNameSessionRepository<? extends Session> sessionRepository,
                         StringRedisTemplate redis, SignUpPolicy signUpPolicy) {
        this.memberMapper = memberMapper;
        this.passwordEncoder = passwordEncoder;
        this.loginAttemptLimiter = loginAttemptLimiter;
        this.sessionRepository = sessionRepository;
        this.redis = redis;
        this.signUpPolicy = signUpPolicy;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    // 테스트용. 닉네임 캐시가 없고 가입을 연다
    MemberService(MemberMapper memberMapper, PasswordEncoder passwordEncoder,
                  LoginAttemptLimiter loginAttemptLimiter,
                  FindByIndexNameSessionRepository<? extends Session> sessionRepository) {
        this(memberMapper, passwordEncoder, loginAttemptLimiter, sessionRepository, null, new SignUpPolicy("true"));
    }

    // 미리 조회해서 중복을 막고, 동시에 들어와 조회를 함께 통과한 경우는 DB UNIQUE 제약이 막는다
    public MemberResponse signUp(SignUpRequest request) {
        signUpPolicy.requireOpen();
        String email = request.email().toLowerCase(Locale.ROOT);
        if (memberMapper.existsByEmail(email)) {
            throw new BusinessException(ErrorCode.MEMBER_EMAIL_DUPLICATED);
        }
        if (memberMapper.existsByNickname(request.nickname())) {
            throw new BusinessException(ErrorCode.MEMBER_NICKNAME_DUPLICATED);
        }

        Member member = new Member(email, passwordEncoder.encode(request.password()), request.nickname(), Role.MEMBER);
        try {
            memberMapper.insert(member);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(duplicateCodeOf(e));
        }
        return toResponse(member);
    }

    // 이메일을 소문자로 바꿔 찾는다. 없는 이메일이면 가짜 해시와 한 번 비교한 뒤 MEMBER_LOGIN_FAILED
    // 비교를 건너뛰면 응답이 빨라져 "이 이메일은 없다"가 응답 시간으로 드러나므로, 없을 때도 같은 비용을 낸다
    // 시도는 비교 전에 센다. 막혔으면 비교하지 않고 RetryLaterException이 그대로 나간다 (PRD member M3)
    public MemberResponse login(LoginRequest request, String clientIp) {
        String email = request.email().toLowerCase(Locale.ROOT);
        loginAttemptLimiter.acquire(email, clientIp);

        Optional<Member> member = memberMapper.findByEmail(email);
        String hash = member.map(Member::getPasswordHash).orElse(dummyHash);
        boolean matches = passwordEncoder.matches(request.password(), hash);
        if (member.isEmpty() || !matches) {
            throw new BusinessException(ErrorCode.MEMBER_LOGIN_FAILED);
        }
        // 비교하는 동안 비밀번호나 역할이 바뀌면, 그 변경이 지우는 세션에 이 로그인은 아직 없다. 그래서 한 번 더 읽는다.
        // 이 메서드에 @Transactional을 붙이면 MyBatis가 앞의 조회 결과를 다시 써서 바뀐 값을 보지 못한다
        Member current = memberMapper.findByEmail(email)
                .filter(found -> hash.equals(found.getPasswordHash()))
                .orElseThrow(() -> new BusinessException(ErrorCode.MEMBER_LOGIN_FAILED));
        loginAttemptLimiter.succeeded(email, clientIp);
        return toResponse(current);
    }

    public MyInfoResponse findMe(long memberId) {
        return memberMapper.findMyInfo(memberId).orElseThrow();
    }

    // 지금 닉네임과 같으면 그대로 돌려준다. 미리 조회만 하면 자기 닉네임도 "사용 중"으로 걸린다
    // 다른 회원과 동시에 바꿔 조회를 함께 통과한 경우는 DB UNIQUE 제약이 막는다 (가입과 같은 방식)
    public MemberResponse changeNickname(long memberId, ChangeNicknameRequest request) {
        Member member = memberMapper.findById(memberId).orElseThrow();
        String nickname = request.nickname();
        if (nickname.equals(member.getNickname())) {
            return toResponse(member);
        }
        if (memberMapper.existsByNickname(nickname)) {
            throw new BusinessException(ErrorCode.MEMBER_NICKNAME_DUPLICATED);
        }

        try {
            memberMapper.updateNickname(memberId, nickname);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(duplicateCodeOf(e));
        }
        member.setNickname(nickname);
        if (redis != null) {
            // 지우지 않고 덮어쓴다. 지우면 변경 전에 읽은 옛 닉네임을 채팅이 빈 캐시에 채울 수 있다
            redis.opsForValue().set(NICKNAME_KEY_PREFIX + memberId, nickname, NICKNAME_CACHE_TTL);
        }
        return toResponse(member);
    }

    // 현재 비밀번호 확인 → 새 해시 저장 → 이 회원의 다른 세션 삭제 (PRD member M2). 지금 세션은 남긴다.
    // DB와 Redis는 한 트랜잭션으로 묶을 수 없다. 세션 삭제가 실패해도 비밀번호는 이미 바뀌었고, 다시 바꾸면 그때 지워진다
    public void changePassword(long memberId, ChangePasswordRequest request, String currentSessionId,
                               String clientIp) {
        Member member = memberMapper.findById(memberId).orElseThrow();
        // 소셜 계정으로 가입한 회원. 시도 제한은 이메일로 세므로 그 전에 막는다
        if (member.getPasswordHash() == null) {
            throw new BusinessException(ErrorCode.MEMBER_PASSWORD_NOT_SET);
        }
        confirmPassword(member, request.currentPassword(), clientIp);

        // 확인한 뒤 다른 요청이 먼저 바꿨으면 입력한 현재 비밀번호는 이제 틀린 값이다. 그 변경을 덮지 않고 세션도 지우지 않는다
        int updated = memberMapper.updatePasswordHash(memberId, member.getPasswordHash(),
                passwordEncoder.encode(request.newPassword()));
        if (updated == 0) {
            throw new BusinessException(ErrorCode.MEMBER_PASSWORD_MISMATCH);
        }
        deleteOtherSessions(memberId, currentSessionId);
    }

    // 비밀번호가 있는 회원의 본인 확인. 비밀번호 변경과 소셜 계정 연결·해제가 함께 쓴다
    // 현재 비밀번호 확인에도 로그인과 같은 시도 제한을 건다. 안 걸면 로그인된 세션으로 비밀번호를 대입할 수 있다
    void confirmPassword(Member member, String currentPassword, String clientIp) {
        loginAttemptLimiter.acquire(member.getEmail(), clientIp);
        if (!passwordEncoder.matches(currentPassword, member.getPasswordHash())) {
            throw new BusinessException(ErrorCode.MEMBER_PASSWORD_MISMATCH);
        }
        loginAttemptLimiter.succeeded(member.getEmail(), clientIp);
    }

    // 이 회원의 세션을 지금 세션만 남기고 지운다 (PRD member M2)
    void deleteOtherSessions(long memberId, String currentSessionId) {
        sessionRepository.findByPrincipalName(String.valueOf(memberId)).keySet().stream()
                .filter(sessionId -> !sessionId.equals(currentSessionId))
                .forEach(sessionRepository::deleteById);
    }

    static MemberResponse toResponse(Member member) {
        return new MemberResponse(member.getId(), member.getEmail(), member.getNickname(), member.getRole());
    }

    // 제약 이름은 V1__create_member.sql 에서 정한다
    private static ErrorCode duplicateCodeOf(DuplicateKeyException e) {
        String message = String.valueOf(e.getMessage()).toUpperCase(Locale.ROOT);
        if (message.contains("UK_MEMBER_EMAIL")) {
            return ErrorCode.MEMBER_EMAIL_DUPLICATED;
        }
        if (message.contains("UK_MEMBER_NICKNAME")) {
            return ErrorCode.MEMBER_NICKNAME_DUPLICATED;
        }
        throw e;
    }
}
