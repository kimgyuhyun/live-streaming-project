package com.livestream.member;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class SocialLoginService {

    private static final Logger log = LoggerFactory.getLogger(SocialLoginService.class);
    // 회사에 다녀오는 시간과 닉네임을 정하는 시간이 각각 이만큼이다
    static final Duration PENDING_LIMIT = Duration.ofMinutes(10);

    private final SocialClients clients;
    private final SocialIdentityVerifier verifier;
    private final SocialAccountMapper socialAccountMapper;
    private final MemberMapper memberMapper;
    private final SignUpPolicy signUpPolicy;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    @Autowired
    SocialLoginService(SocialClients clients, SocialIdentityVerifier verifier, SocialAccountMapper socialAccountMapper,
                       MemberMapper memberMapper, SignUpPolicy signUpPolicy, TransactionTemplate transactionTemplate) {
        this(clients, verifier, socialAccountMapper, memberMapper, signUpPolicy, transactionTemplate, Clock.systemUTC());
    }

    SocialLoginService(SocialClients clients, SocialIdentityVerifier verifier, SocialAccountMapper socialAccountMapper,
                       MemberMapper memberMapper, SignUpPolicy signUpPolicy, TransactionTemplate transactionTemplate,
                       Clock clock) {
        this.clients = clients;
        this.verifier = verifier;
        this.socialAccountMapper = socialAccountMapper;
        this.memberMapper = memberMapper;
        this.signUpPolicy = signUpPolicy;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    SocialLoginOptions options() {
        return new SocialLoginOptions(clients.enabledProviders(), signUpPolicy.isOpen());
    }

    PendingSocialLogin begin(SocialProvider provider, OAuth2AuthorizationRequest request) {
        return new PendingSocialLogin(provider, request, clock.instant(), null);
    }

    // 회사와 state가 맞는 것은 컨트롤러가 먼저 본다. 회사를 부르는 동안 DB 트랜잭션을 열지 않는다
    SocialCallbackResult complete(PendingSocialLogin pending, String code, String state, String error) {
        if (isOver(pending.startedAt())) {
            return new SocialCallbackResult.Failed(SocialLoginFailure.EXPIRED);
        }
        if (error != null) {
            return new SocialCallbackResult.Failed(
                    error.equals("access_denied") ? SocialLoginFailure.CANCELLED : SocialLoginFailure.FAILED);
        }
        if (code == null || code.isBlank()) {
            return new SocialCallbackResult.Failed(SocialLoginFailure.FAILED);
        }

        SocialProvider provider = pending.provider();
        String subject;
        try {
            subject = verifier.verify(clients.get(provider), pending.request(), code, state);
        } catch (SocialLoginFailedException e) {
            log.warn("소셜 로그인을 확인하지 못했다: {}", e.getMessage());
            return new SocialCallbackResult.Failed(SocialLoginFailure.FAILED);
        }

        if (pending.linkMemberId() != null) {
            return link(pending.linkMemberId(), provider, subject);
        }
        Optional<Member> member = socialAccountMapper.findMember(provider, subject);
        if (member.isPresent()) {
            return new SocialCallbackResult.LoggedIn(MemberService.toResponse(member.get()));
        }
        if (!signUpPolicy.isOpen()) {
            return new SocialCallbackResult.Failed(SocialLoginFailure.SIGNUP_CLOSED);
        }
        return new SocialCallbackResult.NeedsNickname(new PendingSocialSignUp(provider, subject, clock.instant()));
    }

    // 겹치면 DB의 UNIQUE 제약 둘이 막는다. 이미 내 계정이면 다른 브라우저에서 먼저 연결한 것이라 성공이다.
    // 아니면 그 계정이 다른 회원의 것이거나, 이 회사의 다른 계정을 먼저 연결했다
    private SocialCallbackResult link(long memberId, SocialProvider provider, String subject) {
        try {
            socialAccountMapper.insert(memberId, provider, subject);
            return new SocialCallbackResult.Linked();
        } catch (DuplicateKeyException e) {
            boolean mine = socialAccountMapper.findMember(provider, subject)
                    .filter(owner -> owner.getId() == memberId).isPresent();
            return mine ? new SocialCallbackResult.Linked()
                    : new SocialCallbackResult.Failed(SocialLoginFailure.ALREADY_LINKED);
        }
    }

    // 회원과 소셜 계정을 함께 넣는다. 중복이면 되돌린 뒤 그 소셜 계정의 회원을 먼저 찾는다.
    // 있으면 다른 브라우저에서 먼저 가입한 것이라 그 회원을 주고, 없으면 닉네임이 겹친 것이다
    // pending이 없는데 이미 로그인했으면 두 번 누른 요청 중 늦게 온 것이라 지금 회원을 준다
    MemberResponse signUp(PendingSocialSignUp pending, Long loggedInMemberId, String nickname) {
        if (pending == null && loggedInMemberId != null) {
            return MemberService.toResponse(memberMapper.findById(loggedInMemberId).orElseThrow());
        }
        if (pending == null || isOver(pending.startedAt())) {
            throw new BusinessException(ErrorCode.SOCIAL_SIGNUP_EXPIRED);
        }
        signUpPolicy.requireOpen();

        Member member = new Member(null, null, nickname, Role.MEMBER);
        try {
            transactionTemplate.executeWithoutResult(status -> {
                memberMapper.insert(member);
                socialAccountMapper.insert(member.getId(), pending.provider(), pending.subject());
            });
            return MemberService.toResponse(member);
        } catch (DuplicateKeyException e) {
            return socialAccountMapper.findMember(pending.provider(), pending.subject())
                    .map(MemberService::toResponse)
                    .orElseThrow(() -> new BusinessException(ErrorCode.MEMBER_NICKNAME_DUPLICATED));
        }
    }

    private boolean isOver(Instant startedAt) {
        return !clock.instant().isBefore(startedAt.plus(PENDING_LIMIT));
    }
}
