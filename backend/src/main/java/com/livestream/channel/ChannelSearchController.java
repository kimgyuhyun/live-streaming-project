package com.livestream.channel;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ChannelSearchController {
    private final ChannelSearchService searchService;

    ChannelSearchController(ChannelSearchService searchService) {
        this.searchService = searchService;
    }

    @GetMapping("/api/search/channels")
    ChannelSearchPage searchChannels(@RequestParam(required = false) String q,
                                     @RequestParam(defaultValue = "0") int offset) {
        return searchService.searchChannels(q, offset);
    }
}
