package com.livestream.broadcast;

import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class BroadcastExploreController {
    @GetMapping("/api/broadcasts/explore")
    BroadcastSearchPage explore(@RequestParam MultiValueMap<String, String> params) {
        throw new UnsupportedOperationException("not implemented");
    }
}
