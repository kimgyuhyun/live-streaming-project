package com.livestream.member;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

// 비밀번호가 없는 회원은 보내지 않는다. 필요한지는 회원을 읽어야 알아서 SocialLinkService가 본다.
// 형식 제한은 ChangePasswordRequest의 현재 비밀번호와 같다
record SocialLinkRequest(
        @Size(max = 64, message = "비밀번호는 64자 이하입니다")
        @Pattern(regexp = "^[!-~]*$", message = "비밀번호는 영문·숫자·특수문자만 쓸 수 있습니다") String currentPassword) {
}
