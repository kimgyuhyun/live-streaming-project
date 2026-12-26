package com.livestream.member;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 소셜 계정 연결의 시작과 해제(PRD member M5). 돌아온 뒤의 저장은 SocialLoginService가 한다
@Service
class SocialLinkService {

    // 비밀번호가 없는 회원은 로그인한 지 이 시간 안에만 연결하고 해제한다
    static final Duration RECENT_LOGIN_LIMIT = Duration.ofMinutes(10);

    private final SocialClients clients;
    private final SocialAccountMapper socialAccountMapper;
    private final MemberMapper memberMapper;
    private final MemberService memberService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    @Autowired
    SocialLinkService(SocialClients clients, SocialAccountMapper socialAccountMapper, MemberMapper memberMapper,
                      MemberService memberService, TransactionTemplate transactionTemplate) {
        this(clients, socialAccountMapper, memberMapper, memberService, transactionTemplate, Clock.systemUTC());
    }

    SocialLinkService(SocialClients clients, SocialAccountMapper socialAccountMapper, MemberMapper memberMapper,
                      MemberService memberService, TransactionTemplate transactionTemplate, Clock clock) {
        this.clients = clients;
        this.socialAccountMapper = socialAccountMapper;
        this.memberMapper = memberMapper;
        this.memberService = memberService;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    LinkedSocialAccounts linked(long memberId) {
        return new LinkedSocialAccounts(socialAccountMapper.findProviders(memberId));
    }

    PendingSocialLogin begin(long memberId, SocialProvider provider, OAuth2AuthorizationRequest request,
                             IdentityProof proof) {
        confirmIdentity(memberId, proof);
        if (socialAccountMapper.findProviders(memberId).contains(provider)) {
            throw new BusinessException(ErrorCode.SOCIAL_PROVIDER_LINKED);
        }
        return new PendingSocialLogin(provider, request, clock.instant(), memberId);
    }

    // 회원 행을 잠그고 남는 로그인 방법을 센다. 잠그지 않으면 두 연결을 동시에 해제할 때 둘 다 통과해 들어올 방법이 없어진다.
    // 다른 세션은 커밋하기 전에 지운다. 커밋한 뒤 Redis가 실패하면 다시 눌러도 연결이 없어 204로 끝나고, 다른 기기의 로그인을
    // 지울 기회가 없다.
    // 커밋한 뒤 한 번 더 지운다. 처음 지운 뒤 커밋하기 전까지는 해제할 계정으로 로그인할 수 있다
    void unlink(long memberId, SocialProvider provider, String currentSessionId, IdentityProof proof) {
        confirmIdentity(memberId, proof);
        boolean removed = transactionTemplate.execute(status -> {
            Member member = memberMapper.findByIdForUpdate(memberId).orElseThrow();
            List<SocialProvider> linked = socialAccountMapper.findProviders(memberId);
            if (!linked.contains(provider)) {
                return false;
            }
            if (!canLogInWithout(provider, member, linked)) {
                throw new BusinessException(ErrorCode.SOCIAL_LAST_LOGIN_METHOD);
            }
            socialAccountMapper.delete(memberId, provider);
            memberService.deleteOtherSessions(memberId, currentSessionId);
            return true;
        });
        if (removed) {
            memberService.deleteOtherSessions(memberId, currentSessionId);
        }
    }

    // 꺼진 회사로는 로그인할 수 없어 세지 않는다
    private boolean canLogInWithout(SocialProvider removed, Member member, List<SocialProvider> linked) {
        return member.getPasswordHash() != null || linked.stream()
                .anyMatch(provider -> provider != removed && clients.enabledProviders().contains(provider));
    }

    // 비밀번호가 있으면 현재 비밀번호를, 없으면 로그인한 지 10분이 지나지 않았는지를 본다
    private void confirmIdentity(long memberId, IdentityProof proof) {
        Member member = memberMapper.findById(memberId).orElseThrow();
        if (member.getPasswordHash() == null) {
            Instant loggedInAt = proof.loggedInAt();
            if (loggedInAt == null || !clock.instant().isBefore(loggedInAt.plus(RECENT_LOGIN_LIMIT))) {
                throw new BusinessException(ErrorCode.RECENT_LOGIN_REQUIRED);
            }
            return;
        }
        // 빠진 것은 시도로 세지 않는다
        if (proof.currentPassword() == null || proof.currentPassword().isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        memberService.confirmPassword(member, proof.currentPassword(), proof.clientIp());
    }
}
