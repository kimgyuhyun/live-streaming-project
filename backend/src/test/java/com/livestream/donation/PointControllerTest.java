package com.livestream.donation;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
@WebMvcTest(PointController.class)
@AutoConfigureMockMvc(addFilters = false)
class PointControllerTest {

    private static final long MEMBER_ID = 1L;
    private static final String CHARGE_PATH = "/api/me/points/charges";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PointService pointService;

    // 필터를 껐으므로 SecurityContextHolder에 직접 올린다
    @BeforeEach
    void logIn() {
        TestSecurityContextHolder.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new LoginMember(MEMBER_ID, Role.MEMBER), null, List.of()));
    }

    @Nested
    @DisplayName("PointController")
    class Endpoints {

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

            mockMvc.perform(post(CHARGE_PATH).contentType(MediaType.APPLICATION_JSON).content("{\"amount\":5000}"))
                    .andExpect(status().isCreated())
                    .andExpect(content().json("{\"amount\":5000,\"balance\":17000}", JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should return 409 with code POINT_BALANCE_LIMIT when service rejects the charge over the limit")
        void returnsLimitConflict() throws Exception {
            given(pointService.charge(MEMBER_ID, 10_000))
                    .willThrow(new BusinessException(ErrorCode.POINT_BALANCE_LIMIT));

            mockMvc.perform(post(CHARGE_PATH).contentType(MediaType.APPLICATION_JSON).content("{\"amount\":10000}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("POINT_BALANCE_LIMIT"));
        }

        @Test
        @DisplayName("should return 400 with code INVALID_INPUT when the amount is not a number")
        void rejectsNonNumber() throws Exception {
            mockMvc.perform(post(CHARGE_PATH).contentType(MediaType.APPLICATION_JSON).content("{\"amount\":\"abc\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
    }
}
