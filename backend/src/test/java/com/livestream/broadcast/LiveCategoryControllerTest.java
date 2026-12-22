package com.livestream.broadcast;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.livestream.channel.StudioTermsService;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

// 비로그인 허용은 LiveCategoryIntegrationTest에서 본다
@WebMvcTest(LiveCategoryController.class)
@AutoConfigureMockMvc(addFilters = false)
class LiveCategoryControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private LiveCategoryService liveCategoryService;

    // 스튜디오 경로에 끼는 약관 인터셉터(#35)가 쓴다
    @MockitoBean
    private StudioTermsService studioTermsService;

    @Nested
    @DisplayName("GET /api/broadcasts/categories")
    class LiveCategories {

        @Test
        @DisplayName("should answer 503 with code VIEWER_COUNT_UNAVAILABLE to a guest when viewer counts cannot be read")
        void answersUnavailable() throws Exception {
            given(liveCategoryService.findLiveCategories())
                    .willThrow(new BusinessException(ErrorCode.VIEWER_COUNT_UNAVAILABLE));

            mockMvc.perform(get("/api/broadcasts/categories"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("VIEWER_COUNT_UNAVAILABLE"));
        }
    }
}
