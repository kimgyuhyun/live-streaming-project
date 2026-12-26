package com.livestream.member;

import java.util.List;

// 내가 연결한 회사. 지금 꺼져 있는 회사도 들어 있다
record LinkedSocialAccounts(List<SocialProvider> linked) {
}
