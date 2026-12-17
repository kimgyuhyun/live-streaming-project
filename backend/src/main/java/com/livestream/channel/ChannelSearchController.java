package com.livestream.channel;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ChannelSearchController {
    @GetMapping("/api/search/channels")
    ChannelSearchPage searchChannels(@RequestParam(required = false) String q,
                                     @RequestParam(defaultValue = "0") int offset) {
        throw new UnsupportedOperationException("not implemented");
    }
}
