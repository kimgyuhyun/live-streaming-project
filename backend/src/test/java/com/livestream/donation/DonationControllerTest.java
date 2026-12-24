package com.livestream.donation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.verifyNoInteractions;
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

// 로그인 필요(401)는 보안 필터가 정한다. DonationIntegrationTest에서 본다
@WebMvcTest(DonationController.class)
@AutoConfigureMockMvc(addFilters = false)
class DonationControllerTest {

    private static final long MEMBER_ID = 1L;
    private static final String DONATE_PATH = "/api/channels/10/donations";
    private static final String KEY_HEADER = "Idempotency-Key";
    private static final String KEY = "3f2b8c1e-9a4d-4e7b-b6c5-0d1e2f3a4b5c";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private DonationService donationService;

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
    @DisplayName("DonationController")
    class Endpoints {

        @Test
        @DisplayName("should send the stored status and JSON body as they are when the guard returns a stored response")
        void sendsStoredResponse() throws Exception {
            String stored = "{\"donationId\":900,\"amount\":300,\"balance\":700}";
            willReturn(new StoredResponse(201, stored)).given(pointRequestGuard).handle(any(), any());

            mockMvc.perform(post(DONATE_PATH).header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"amount\":300,\"message\":\"화이팅\"}"))
                    .andExpect(status().isCreated())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(content().string(stored));
        }

        @Test
        @DisplayName("should return 201 with donationId, amount and balance when a member donates")
        void returnsCreated() throws Exception {
            given(donationService.donate(MEMBER_ID, 10L, 300, "화이팅")).willReturn(new DonationResponse(900, 300, 700));

            mockMvc.perform(post(DONATE_PATH).header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"amount\":300,\"message\":\"화이팅\"}"))
                    .andExpect(status().isCreated())
                    .andExpect(content().json("{\"donationId\":900,\"amount\":300,\"balance\":700}", JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should return 400 with code INVALID_INPUT without donating when the amount has a fraction")
        void rejectsFraction() throws Exception {
            mockMvc.perform(post(DONATE_PATH).header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"amount\":1000.9,\"message\":\"\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
            verifyNoInteractions(donationService);
        }

        @Test
        @DisplayName("should return 409 with code POINT_INSUFFICIENT when service rejects the donation for insufficient points")
        void returnsInsufficient() throws Exception {
            given(donationService.donate(MEMBER_ID, 10L, 300, ""))
                    .willThrow(new BusinessException(ErrorCode.POINT_INSUFFICIENT));

            mockMvc.perform(post(DONATE_PATH).header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"amount\":300,\"message\":\"\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("POINT_INSUFFICIENT"));
        }
    }
}
