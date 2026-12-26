package com.livestream.member;

import java.util.List;

public record SocialLoginOptions(List<SocialProvider> providers, boolean signupEnabled) {
}
