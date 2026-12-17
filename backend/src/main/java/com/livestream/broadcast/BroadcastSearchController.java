package com.livestream.broadcast;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class BroadcastSearchController {
    private final BroadcastSearchService searchService;

    BroadcastSearchController(BroadcastSearchService searchService) {
        this.searchService = searchService;
    }

    @GetMapping("/api/search/broadcasts")
    BroadcastSearchPage searchBroadcasts(@RequestParam(required = false) String q,
                                         @RequestParam(required = false) String cursor) {
        throw new UnsupportedOperationException("not implemented");
    }
}
