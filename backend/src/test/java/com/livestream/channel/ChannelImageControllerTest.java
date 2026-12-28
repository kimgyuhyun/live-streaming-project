package com.livestream.channel;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.livestream.member.LoginMember;
import com.livestream.member.Role;
import java.io.InputStream;
import java.util.List;
import org.hamcrest.Matchers;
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
import org.springframework.test.web.servlet.MockMvc;

// 권한과 약관은 ChannelImageIntegrationTest가 실제 보안 필터로 본다
@WebMvcTest(ChannelImageController.class)
@AutoConfigureMockMvc(addFilters = false)
class ChannelImageControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ChannelImageService channelImageService;

    @MockitoBean
    private StudioTermsService studioTermsService;

    @Nested
    @DisplayName("PUT /api/studio/images/{kind}")
    class Upload {

        // 서비스가 받은 본문의 길이를 이미지 이름으로 돌려줘, 본문이 읽히지 않은 채 서비스까지 갔는지 본다
        @Test
        @DisplayName("should answer 200 with the images of the channel when a streamer sends a JPEG")
        void answersImages() throws Exception {
            given(studioTermsService.hasAgreed(anyLong())).willReturn(true);
            given(channelImageService.upload(eq(1L), eq(ChannelImageKind.PROFILE), eq("image/jpeg"), any()))
                    .willAnswer(call -> new ChannelResponse(7, "방송채널", "", false, "방송채널의 방송", false, 0, 0, null,
                            List.of(), List.of(), new ChannelImages(
                                    "bytes-" + call.<InputStream>getArgument(3).readAllBytes().length, null, null), ReplaySetting.AUTO));
            TestSecurityContextHolder.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                    new LoginMember(1L, Role.STREAMER), null, List.of()));

            mockMvc.perform(put("/api/studio/images/profile").contentType(MediaType.IMAGE_JPEG).content(new byte[123]))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.images.profile").value("bytes-123"))
                    .andExpect(jsonPath("$.images.banner").value(Matchers.nullValue()));
        }
    }
}
