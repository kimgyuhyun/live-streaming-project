package com.livestream.member;

// 회사에서 돌아온 요청의 판정. SocialLoginController가 세션과 이동할 주소로 옮긴다
sealed interface SocialCallbackResult {

    record LoggedIn(MemberResponse member) implements SocialCallbackResult {
    }

    record NeedsNickname(PendingSocialSignUp pending) implements SocialCallbackResult {
    }

    // 연결을 시작한 회원에게 저장했다
    record Linked() implements SocialCallbackResult {
    }

    record Failed(SocialLoginFailure reason) implements SocialCallbackResult {
    }
}
