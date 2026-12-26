-- 소셜 로그인(#180, PRD member M5). 소셜 계정으로 가입한 회원은 이메일과 비밀번호가 없다
ALTER TABLE member MODIFY (email NULL, password_hash NULL);
-- 이메일이 없으면 비밀번호도 없다
ALTER TABLE member ADD CONSTRAINT ck_member_credentials CHECK (
    (email IS NULL AND password_hash IS NULL) OR (email IS NOT NULL AND password_hash IS NOT NULL)
);

-- subject는 회사가 준 회원 번호다. 이메일·이름·사진은 받지 않는다
CREATE TABLE social_account (
    provider   VARCHAR2(20)  NOT NULL,
    subject    VARCHAR2(255) NOT NULL,
    member_id  NUMBER        NOT NULL,
    created_at TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    -- 같은 소셜 계정으로 동시에 가입해도 회원은 하나만 생긴다(SocialLoginService)
    CONSTRAINT uk_social_account_subject UNIQUE (provider, subject),
    -- 회원 한 명은 회사마다 계정 하나. member_id가 앞이라 외래 키 색인을 겸한다
    CONSTRAINT uk_social_account_member UNIQUE (member_id, provider),
    CONSTRAINT fk_social_account_member FOREIGN KEY (member_id) REFERENCES member (id),
    CONSTRAINT ck_social_account_provider CHECK (provider IN ('GOOGLE', 'KAKAO', 'NAVER'))
);
