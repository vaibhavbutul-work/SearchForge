package com.searchforge.config;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * When the built web UI is bundled into the backend (demo image), deep links such as /search?q=... and
 * /admin must load the single-page app instead of returning 404. "/" is served by Spring's welcome page.
 * Without a bundled UI these routes simply 404, as before.
 */
@Controller
public class SpaRoutesController {

    @GetMapping({"/search", "/admin"})
    public String forwardToApp() {
        return "forward:/index.html";
    }
}
