package com.livestream.broadcast;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// 메인 화면 방송 목록(#41). 누구나 본다
@RestController
class BroadcastListController {

    private final BroadcastListService broadcastListService;

    BroadcastListController(BroadcastListService broadcastListService) {
        this.broadcastListService = broadcastListService;
    }

    @GetMapping("/api/broadcasts")
    BroadcastListResponse list(@RequestParam(required = false) Long snapshot,
                               @RequestParam(defaultValue = "0") int offset) {
        throw new UnsupportedOperationException("not implemented");
    }
}
