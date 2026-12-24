package com.livestream.donation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.member.LoginMember;
import com.livestream.member.Role;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

// 로그인 필요(401)는 보안 필터가 정한다. PointIntegrationTest에서 본다
@WebMvcTest(controllers = PointController.class, properties = "APP_FREE_CHARGE_ENABLED=true")
@AutoConfigureMockMvc(addFilters = false)
class PointControllerTest {

    private static final long MEMBER_ID = 1L;
    private static final String CHARGE_PATH = "/api/me/points/charges";
    private static final String KEY_HEADER = "Idempotency-Key";
    private static final String KEY = "3f2b8c1e-9a4d-4e7b-b6c5-0d1e2f3a4b5c";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private PointService pointService;

    // 같은 요청 판별(선점·재생)은 PointRequestIntegrationTest에서 본다. 여기서는 처리를 그대로 부르게 한다
    @MockitoBean
    private PointRequestGuard pointRequestGuard;

    // 필터를 껐으므로 SecurityContextHolder에 직접 올린다
    @BeforeEach
    void logIn() {
        TestSecurityContextHolder.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new LoginMember(MEMBER_ID, Role.MEMBER), null, List.of()));
        GuardPassThrough.install(pointRequestGuard, objectMapper);
    }

    @Nested
    @DisplayName("chargeOptions")
    class ChargeOptions {

        @Test
        @DisplayName("should return freeCharge true when free charging is enabled")
        void showsEnabledFreeCharging() throws Exception {
            mockMvc.perform(get("/api/me/points/charge-options"))
                    .andExpect(status().isOk())
                    .andExpect(content().json("{\"methods\":[],\"freeCharge\":true}", JsonCompareMode.STRICT));
        }
    }

    @Nested
    @DisplayName("PointController")
    class Endpoints {

        @Test
        @DisplayName("should send the stored status and JSON body as they are when the guard returns a stored response")
        void sendsStoredResponse() throws Exception {
            String stored = "{\"code\":\"POINT_BALANCE_LIMIT\",\"message\":\"보유 포인트는 1,000,000포인트를 넘을 수 없습니다\"}";
            willReturn(new StoredResponse(409, stored)).given(pointRequestGuard).handle(any(), any());

            mockMvc.perform(post(CHARGE_PATH).header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"amount\":5000}"))
                    .andExpect(status().isConflict())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(content().string(stored));
        }

        @Test
        @DisplayName("should return 200 with the balance when a member reads their points")
        void returnsBalance() throws Exception {
            given(pointService.balance(MEMBER_ID)).willReturn(12_000L);

            mockMvc.perform(get("/api/me/points"))
                    .andExpect(status().isOk())
                    .andExpect(content().json("{\"balance\":12000}", JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should return 201 with amount and balance when a member charges points")
        void returnsCreatedCharge() throws Exception {
            given(pointService.charge(MEMBER_ID, 5_000)).willReturn(new ChargeResponse(5_000, 17_000));

            mockMvc.perform(post(CHARGE_PATH).header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON).content("{\"amount\":5000}"))
                    .andExpect(status().isCreated())
                    .andExpect(content().json("{\"amount\":5000,\"balance\":17000}", JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should return 409 with code POINT_BALANCE_LIMIT when service rejects the charge over the limit")
        void returnsLimitConflict() throws Exception {
            given(pointService.charge(MEMBER_ID, 10_000))
                    .willThrow(new BusinessException(ErrorCode.POINT_BALANCE_LIMIT));

            mockMvc.perform(post(CHARGE_PATH).header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON).content("{\"amount\":10000}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("POINT_BALANCE_LIMIT"));
        }

        @Test
        @DisplayName("should return 400 with code INVALID_INPUT without charging when the amount has a fraction")
        void rejectsFraction() throws Exception {
            mockMvc.perform(post(CHARGE_PATH).header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON).content("{\"amount\":1000.9}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
            verifyNoInteractions(pointService);
        }

        @Test
        @DisplayName("should return 400 with code INVALID_INPUT when the amount is not a number")
        void rejectsNonNumber() throws Exception {
            mockMvc.perform(post(CHARGE_PATH).header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON).content("{\"amount\":\"abc\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
    }
}
