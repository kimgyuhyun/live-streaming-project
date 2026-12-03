package com.livestream.donation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.livestream.channel.Channel;
import com.livestream.channel.ChannelMapper;
import com.livestream.channel.StudioTermsService;
import com.livestream.member.LoginMember;
import com.livestream.member.Role;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(controllers = DonationAlertSettingsController.class, includeFilters = @Filter(
        type = FilterType.REGEX, pattern = "com\\.livestream\\.common\\.security\\.SecurityConfig"))
@Import(DonationAlertSettingsService.class)
class DonationAlertSettingsControllerTest {

    private static final long MEMBER_ID = 19;
    private static final long CHANNEL_ID = 7;
    private static final String PUBLIC_PATH = "/api/channels/" + CHANNEL_ID + "/alert-settings";
    private static final String STUDIO_PATH = "/api/studio/alert-settings";
    private static final String DEFAULT = """
            {"soundEnabled":true,"soundVolume":70,"ttsEnabled":true,"ttsVolume":70,"ttsRate":"NORMAL"}
            """;
    private static final String EDITED = """
            {"soundEnabled":false,"soundVolume":30,"ttsEnabled":true,"ttsVolume":100,"ttsRate":"FASTER"}
            """;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean ChannelMapper channelMapper;
    @MockitoBean DonationAlertSettingsMapper settingsMapper;
    @MockitoBean StudioTermsService studioTerms;

    private final AtomicReference<DonationAlertSettings> stored = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        given(channelMapper.findById(CHANNEL_ID)).willReturn(Optional.of(new Channel(MEMBER_ID, "채널", "")));
        given(settingsMapper.findOwnedChannelForUpdate(MEMBER_ID)).willReturn(Optional.of(CHANNEL_ID));
        given(settingsMapper.findByChannelId(CHANNEL_ID)).willAnswer(call -> Optional.ofNullable(stored.get()));
        willAnswer(call -> {
            stored.set(call.getArgument(1));
            return null;
        }).given(settingsMapper).merge(eq(CHANNEL_ID), any());
        given(studioTerms.hasAgreed(MEMBER_ID)).willReturn(true);
    }

    private MockHttpServletRequestBuilder saveRequest(String body) {
        return put(STUDIO_PATH).header("Origin", "http://localhost:8000")
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MockHttpServletRequestBuilder saveRequest(String body, Role role) {
        return saveRequest(body).with(authentication(UsernamePasswordAuthenticationToken.authenticated(
                new LoginMember(MEMBER_ID, role), null, List.of(new SimpleGrantedAuthority("ROLE_" + role.name())))));
    }

    private void assertInvalidWithoutSaving(ObjectNode body) throws Exception {
        mvc.perform(saveRequest(body.toString(), Role.STREAMER))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        mvc.perform(get(PUBLIC_PATH))
                .andExpect(status().isOk())
                .andExpect(content().json(EDITED, JsonCompareMode.STRICT));
    }

    private ObjectNode input() throws Exception {
        return (ObjectNode) json.readTree(DEFAULT);
    }

    private void saveBaseline() throws Exception {
        mvc.perform(saveRequest(EDITED, Role.STREAMER)).andExpect(status().isOk());
    }

    @Nested
    class Get {
        @Test
        @DisplayName("should return default settings for an existing channel without a settings row")
        void defaults() throws Exception {
            mvc.perform(get(PUBLIC_PATH))
                    .andExpect(status().isOk())
                    .andExpect(content().json(DEFAULT, JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should return CHANNEL_NOT_FOUND when the channel does not exist")
        void missingChannel() throws Exception {
            mvc.perform(get("/api/channels/404/alert-settings"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("CHANNEL_NOT_FOUND"));
        }
    }

    @Nested
    class Put {
        @Test
        @DisplayName("should return the submitted settings and expose them through a public lookup")
        void saveAndRead() throws Exception {
            mvc.perform(saveRequest(EDITED, Role.STREAMER))
                    .andExpect(status().isOk())
                    .andExpect(content().json(EDITED, JsonCompareMode.STRICT));
            mvc.perform(get(PUBLIC_PATH))
                    .andExpect(status().isOk())
                    .andExpect(content().json(EDITED, JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should return 401 when an anonymous viewer saves settings")
        void anonymous() throws Exception {
            mvc.perform(saveRequest(EDITED)).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("should return 403 when a member without studio access saves settings")
        void nonStreamer() throws Exception {
            mvc.perform(saveRequest(EDITED, Role.MEMBER)).andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("should reject out of bounds volumes without changing saved settings")
        void invalidBounds() throws Exception {
            saveBaseline();
            for (String volume : List.of("soundVolume", "ttsVolume")) {
                for (int invalid : new int[] {-1, 101}) {
                    assertInvalidWithoutSaving(input().put(volume, invalid));
                }
            }
        }

        @Test
        @DisplayName("should reject fractional and nonnumeric volumes without changing saved settings")
        void invalidNumberTypes() throws Exception {
            saveBaseline();
            for (String volume : List.of("soundVolume", "ttsVolume")) {
                assertInvalidWithoutSaving(input().put(volume, 40.5));
                assertInvalidWithoutSaving(input().put(volume, "40"));
            }
        }

        @Test
        @DisplayName("should reject an unknown rate without changing saved settings")
        void invalidRate() throws Exception {
            saveBaseline();
            assertInvalidWithoutSaving(input().put("ttsRate", "SLOW"));
        }

        @Test
        @DisplayName("should reject a body missing any required setting without changing saved settings")
        void missingField() throws Exception {
            saveBaseline();
            for (String field : List.of("soundEnabled", "soundVolume", "ttsEnabled", "ttsVolume", "ttsRate")) {
                ObjectNode without = input();
                without.remove(field);
                assertInvalidWithoutSaving(without);
            }
        }

        @Test
        @DisplayName("should accept both volume limits and their valid neighbors")
        void validBounds() throws Exception {
            for (int volume : new int[] {0, 1, 99, 100}) {
                String input = input().put("soundVolume", volume).put("ttsVolume", volume).toString();
                mvc.perform(saveRequest(input, Role.STREAMER))
                        .andExpect(status().isOk())
                        .andExpect(content().json(input, JsonCompareMode.STRICT));
            }
        }
    }
}
