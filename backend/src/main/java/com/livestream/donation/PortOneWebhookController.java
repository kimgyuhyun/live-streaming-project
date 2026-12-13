package com.livestream.donation;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PortOneWebhookController {

    @PostMapping("/api/webhooks/portone")
    ResponseEntity<Void> receive(HttpServletRequest request) throws IOException {
        throw new UnsupportedOperationException("not implemented");
    }
}
