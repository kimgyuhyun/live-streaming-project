package com.livestream.broadcast;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.List;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class BroadcastExploreController {
    private final BroadcastSearchService service;

    BroadcastExploreController(BroadcastSearchService service) {
        this.service = service;
    }

    @GetMapping("/api/broadcasts/explore")
    BroadcastSearchPage explore(@RequestParam MultiValueMap<String, String> params) {
        for (String key : List.of("categoryId", "sort", "cursor")) {
            if (params.getOrDefault(key, List.of()).size() > 1) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
        }
        return service.exploreBroadcasts(new BroadcastExploreRequest(
                params.getFirst("categoryId"), params.getOrDefault("tag", List.of()),
                params.getFirst("sort"), params.getFirst("cursor")));
    }
}
