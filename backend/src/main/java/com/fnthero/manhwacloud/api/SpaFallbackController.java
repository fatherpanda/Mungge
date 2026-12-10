package com.fnthero.manhwacloud.api;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Forwards non-API, non-asset SPA routes to index.html so Vue Router history mode works seamlessly.
 */
@Controller
public class SpaFallbackController {

    @GetMapping(value = {
            "/{p1:^(?!api|actuator|opds|assets)[^\\.]*}",
            "/{p1:^(?!api|actuator|opds|assets)[^\\.]*}/{p2:[^\\.]*}",
            "/{p1:^(?!api|actuator|opds|assets)[^\\.]*}/{p2:[^\\.]*}/{p3:[^\\.]*}",
            "/{p1:^(?!api|actuator|opds|assets)[^\\.]*}/{p2:[^\\.]*}/{p3:[^\\.]*}/{p4:[^\\.]*}"
    })
    public String forwardToIndex() {
        return "forward:/index.html";
    }
}
