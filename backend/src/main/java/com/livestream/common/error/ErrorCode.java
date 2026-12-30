package com.livestream.common.error;

import org.springframework.http.HttpStatus;

public enum ErrorCode {

    // 메시지는 처음 걸린 필드의 메시지로 바꿔 보낸다
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "입력값이 올바르지 않습니다"),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다"),
    FORBIDDEN_ORIGIN(HttpStatus.FORBIDDEN, "허용되지 않은 출처의 요청입니다"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "권한이 없습니다"),
    // 세션 등 요청 처리에 필요한 Redis에 닿지 못했다(RedisUnavailableFilter)
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "잠시 후 다시 시도해 주세요"),
    MEMBER_LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 맞지 않습니다"),
    // %d는 남은 분. RetryLaterException으로만 던진다
    MEMBER_LOGIN_BLOCKED(HttpStatus.TOO_MANY_REQUESTS, "로그인 시도가 너무 많습니다. %d분 후 다시 시도해 주세요"),
    MEMBER_EMAIL_DUPLICATED(HttpStatus.CONFLICT, "이미 가입된 이메일입니다"),
    MEMBER_NICKNAME_DUPLICATED(HttpStatus.CONFLICT, "이미 사용 중인 닉네임입니다"),
    // 401이 아니라 400. 401이면 화면이 "로그인이 풀렸다"로 읽는다
    MEMBER_PASSWORD_MISMATCH(HttpStatus.BAD_REQUEST, "현재 비밀번호가 맞지 않습니다"),
    // 소셜 계정으로 가입한 회원이다. 비밀번호가 없다
    MEMBER_PASSWORD_NOT_SET(HttpStatus.CONFLICT, "비밀번호가 없는 계정입니다"),
    // 이메일 가입과 소셜 첫 가입을 함께 막는다(SignUpPolicy)
    SIGNUP_CLOSED(HttpStatus.FORBIDDEN, "지금은 회원가입을 받지 않습니다"),
    SOCIAL_SIGNUP_EXPIRED(HttpStatus.CONFLICT, "이미 끝났거나 시간이 지난 요청입니다"),
    // 모르는 회사이거나 등록 값이 없어 켜지 않은 회사다
    SOCIAL_PROVIDER_NOT_FOUND(HttpStatus.NOT_FOUND, "지원하지 않는 소셜 로그인입니다"),
    SOCIAL_PROVIDER_LINKED(HttpStatus.CONFLICT, "이미 연결한 소셜 로그인입니다"),
    // 비밀번호도 없고 켜진 회사의 다른 연결도 없다
    SOCIAL_LAST_LOGIN_METHOD(HttpStatus.CONFLICT, "로그인할 방법이 하나뿐이라 해제할 수 없습니다"),
    // 비밀번호가 없는 회원의 본인 확인. 로그인한 지 10분이 지났다
    RECENT_LOGIN_REQUIRED(HttpStatus.FORBIDDEN, "다시 로그인한 뒤 바꿀 수 있습니다"),
    CHANNEL_APPLICATION_PENDING(HttpStatus.CONFLICT, "이미 대기 중인 스트리머 신청이 있습니다"),
    CHANNEL_APPLICATION_NOT_MEMBER(HttpStatus.CONFLICT, "회원만 스트리머 신청을 할 수 있습니다"),
    CHANNEL_APPLICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "스트리머 신청을 찾을 수 없습니다"),
    CHANNEL_APPLICATION_ALREADY_DECIDED(HttpStatus.CONFLICT, "이미 처리된 스트리머 신청입니다"),
    VIDEO_TOO_LARGE(HttpStatus.BAD_REQUEST, "300MB, 30분 이하 영상만 올릴 수 있습니다"),
    VIDEO_STORAGE_FULL(HttpStatus.CONFLICT, "저장 공간이 부족합니다. 올린 동영상을 지우고 다시 시도해 주세요"),
    VIDEO_UPLOAD_IN_PROGRESS(HttpStatus.CONFLICT, "이미 올리는 중인 동영상이 있습니다"),
    VIDEO_UPLOAD_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "오늘은 더 올릴 수 없습니다. 내일 다시 시도해 주세요"),
    VIDEO_STORE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "동영상 저장소 설정을 확인해 주세요"),
    VIDEO_BUSY(HttpStatus.CONFLICT, "처리 중인 동영상입니다"),
    VIDEO_NOT_RETRYABLE(HttpStatus.CONFLICT, "다시 시도할 수 없는 동영상입니다"),
    VIDEO_NOT_FOUND(HttpStatus.NOT_FOUND, "볼 수 없는 동영상입니다"),
    COMMUNITY_POST_NOT_FOUND(HttpStatus.NOT_FOUND, "게시글을 찾을 수 없습니다"),
    COMMUNITY_POST_CONFLICT(HttpStatus.CONFLICT, "다른 창에서 수정했습니다. 최신 게시글을 확인해 주세요"),
    COMMUNITY_POST_KEY_REUSED(HttpStatus.UNPROCESSABLE_ENTITY, "이미 처리한 요청과 내용이 다릅니다"),
    COMMUNITY_POST_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "게시글은 1분에 5번까지 등록하거나 수정할 수 있습니다"),
    COMMUNITY_COMMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "댓글을 찾을 수 없습니다"),
    COMMUNITY_COMMENT_PARENT_DELETED(HttpStatus.CONFLICT, "삭제된 댓글에는 답글을 쓸 수 없습니다"),
    COMMUNITY_COMMENT_CONFLICT(HttpStatus.CONFLICT, "다른 창에서 수정했습니다. 최신 댓글을 확인해 주세요"),
    COMMUNITY_COMMENT_KEY_REUSED(HttpStatus.UNPROCESSABLE_ENTITY, "이미 처리한 요청과 내용이 다릅니다"),
    COMMUNITY_COMMENT_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 시도해 주세요"),
    VIDEO_COMMENT_CLOSED(HttpStatus.FORBIDDEN, "비공개 동영상에는 댓글을 쓰거나 수정할 수 없습니다"),
    VIDEO_COMMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "댓글을 찾을 수 없습니다"),
    VIDEO_COMMENT_PARENT_DELETED(HttpStatus.CONFLICT, "삭제된 댓글에는 답글을 쓸 수 없습니다"),
    VIDEO_COMMENT_CONFLICT(HttpStatus.CONFLICT, "다른 창에서 수정했습니다. 최신 댓글을 확인해 주세요"),
    VIDEO_COMMENT_KEY_REUSED(HttpStatus.UNPROCESSABLE_ENTITY, "이미 처리한 요청과 내용이 다릅니다"),
    VIDEO_COMMENT_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 시도해 주세요"),
    CHANNEL_NOT_FOUND(HttpStatus.NOT_FOUND, "채널을 찾을 수 없습니다"),
    CHANNEL_NOT_OWNER(HttpStatus.FORBIDDEN, "내 채널만 고칠 수 있습니다"),
    CATEGORY_NOT_FOUND(HttpStatus.BAD_REQUEST, "카테고리를 찾을 수 없습니다"),
    FOLLOW_CATEGORY_NOT_FOUND(HttpStatus.NOT_FOUND, "카테고리를 찾을 수 없습니다"),
    TAG_DUPLICATED(HttpStatus.BAD_REQUEST, "같은 태그가 있습니다"),
    IMAGE_INVALID(HttpStatus.BAD_REQUEST, "이미지를 읽을 수 없습니다. 다른 파일을 골라 주세요"),
    IMAGE_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "이미지가 너무 큽니다"),
    IMAGE_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "이미지를 너무 자주 올렸습니다. 잠시 후 다시 시도해 주세요"),
    // 이미지를 두는 폴더가 없거나 쓸 수 없다
    IMAGE_STORE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "잠시 후 다시 시도해 주세요"),
    // 시청자 수가 있는 Redis에 닿지 못했다
    VIEWER_COUNT_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "시청자 수를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요"),
    CANNOT_FOLLOW_OWN_CHANNEL(HttpStatus.BAD_REQUEST, "내 채널은 팔로우할 수 없습니다"),
    NOT_FOLLOWING(HttpStatus.CONFLICT, "팔로우한 채널이 아닙니다"),
    MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "회원을 찾을 수 없습니다"),
    CANNOT_RESTRICT_SELF(HttpStatus.BAD_REQUEST, "자기 자신은 제한할 수 없습니다"),
    // 막힌 회원의 후원. 기간이 있으면 풀리는 때를 붙인 문구로 바꿔 보낸다(ChannelRestrictedException)
    CHANNEL_RESTRICTED(HttpStatus.FORBIDDEN, "이 채널에서 활동이 제한되었습니다"),
    // 채팅이 읽는 사본에 "변경 중"을 적지 못해 DB도 바꾸지 않았다(PRD chat C4)
    CHAT_CONTROL_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "잠시 후 다시 시도해 주세요"),
    // 어떤 단어인지는 알려 주지 않는다
    BANNED_WORD(HttpStatus.BAD_REQUEST, "사용할 수 없는 단어가 있습니다"),
    BANNED_WORD_DUPLICATED(HttpStatus.CONFLICT, "이미 등록된 금칙어입니다"),
    BANNED_WORD_LIMIT(HttpStatus.CONFLICT, "금칙어는 100개까지 등록할 수 있습니다"),
    STUDIO_TERMS_NOT_AGREED(HttpStatus.FORBIDDEN, "스튜디오 약관에 동의해야 합니다"),
    STUDIO_TERMS_REQUIRED(HttpStatus.BAD_REQUEST, "필수 약관에 모두 동의해 주세요"),
    FREE_CHARGE_DISABLED(HttpStatus.NOT_FOUND, "지금은 충전할 수 없습니다"),
    PAYMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "결제 내역을 찾을 수 없습니다"),
    CHARGE_CANCEL_POINTS_USED(HttpStatus.CONFLICT, "이미 사용한 포인트가 있어 취소할 수 없습니다"),
    CHARGE_CANCEL_EXPIRED(HttpStatus.CONFLICT, "충전한 지 7일이 지나 취소할 수 없습니다"),
    CHARGE_CANCEL_NOT_ALLOWED(HttpStatus.CONFLICT, "취소할 수 없는 충전입니다"),
    CHARGE_CANCEL_REJECTED(HttpStatus.CONFLICT, "충전을 취소하지 못했습니다. 잠시 후 다시 시도해 주세요"),
    PAYMENT_METHOD_UNAVAILABLE(HttpStatus.BAD_REQUEST, "지금은 사용할 수 없는 결제수단입니다"),
    PAYMENT_GATEWAY_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "지금은 결제할 수 없습니다. 잠시 후 다시 시도해 주세요"),
    WEBHOOK_SIGNATURE_INVALID(HttpStatus.BAD_REQUEST, "결제 알림 서명을 확인할 수 없습니다"),
    POINT_BALANCE_LIMIT(HttpStatus.CONFLICT, "보유 포인트는 1,000,000포인트를 넘을 수 없습니다"),
    POINT_INSUFFICIENT(HttpStatus.CONFLICT, "보유 포인트가 부족합니다"),
    DONATION_NOT_LIVE(HttpStatus.CONFLICT, "방송 중인 채널에만 후원할 수 있습니다"),
    // 401·403이 아니라 400. 401이면 화면이 "로그인이 풀렸다"로 읽는다
    DONATION_OWN_CHANNEL(HttpStatus.BAD_REQUEST, "내 채널에는 후원할 수 없습니다"),
    // 충전·후원 POST의 Idempotency-Key가 없거나 UUID가 아니다(#74)
    POINT_REQUEST_KEY_REQUIRED(HttpStatus.BAD_REQUEST, "잘못된 요청입니다. 다시 시도해 주세요"),
    // 같은 키의 처음 요청이 아직 처리 중이다. RetryLaterException(Retry-After: 1)으로만 던진다
    POINT_REQUEST_IN_PROGRESS(HttpStatus.CONFLICT, "처리 중입니다. 잠시 후 다시 시도해 주세요"),
    // 같은 키로 경로·본문이 다른 요청이 왔다
    POINT_REQUEST_KEY_REUSED(HttpStatus.UNPROCESSABLE_ENTITY, "이미 처리한 요청과 내용이 다릅니다. 다시 시도해 주세요"),
    POINT_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 시도해 주세요");

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }
}
