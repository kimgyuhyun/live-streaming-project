package com.livestream;

import java.util.concurrent.atomic.AtomicInteger;

// 테스트가 만드는 이메일·닉네임 뒤에 붙이는 번호. 난수는 회원을 많이 만들면 겹쳐 유니크 제약에 걸린다.
// 스키마는 테스트 JVM마다 새로 만들고(TestcontainersConfiguration) 이 카운터는 그 JVM에 하나라, 같은 스키마에서 같은 번호가 두 번 나오지 않는다.
// 테스트 클래스마다 카운터를 따로 두면 접두어가 같은 클래스끼리 겹치므로 여기 하나만 둔다.
public final class UniqueSuffix {

    // 여섯 자리에서 시작한다. 닉네임은 12자까지라 접두어는 여섯 자까지 붙일 수 있다
    private static final AtomicInteger NEXT = new AtomicInteger(100_000);

    private UniqueSuffix() {
    }

    public static String next() {
        return String.valueOf(NEXT.getAndIncrement());
    }
}
