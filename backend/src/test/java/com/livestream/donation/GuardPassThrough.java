package com.livestream.donation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorResponse;
import java.util.function.Supplier;

// 컨트롤러 테스트(@WebMvcTest)용. 목으로 바꾼 PointRequestGuard가 처리를 그대로 부르고,
// 성공은 201, 업무 오류는 그 상태 코드와 {code, message}로 싸서 돌려주게 한다(선점·재생은 하지 않는다)
final class GuardPassThrough {

    private GuardPassThrough() {
    }

    static void install(PointRequestGuard guard, ObjectMapper objectMapper) {
        given(guard.handle(any(), any())).willAnswer(invocation -> {
            Supplier<?> work = invocation.getArgument(1);
            try {
                return new StoredResponse(201, objectMapper.writeValueAsString(work.get()));
            } catch (BusinessException e) {
                return new StoredResponse(e.getCode().getStatus().value(),
                        objectMapper.writeValueAsString(ErrorResponse.of(e.getCode())));
            }
        });
    }
}
