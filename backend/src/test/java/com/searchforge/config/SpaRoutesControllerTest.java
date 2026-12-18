package com.searchforge.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SpaRoutesControllerTest {

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new SpaRoutesController()).build();

    @Test
    @DisplayName("Deep links into the bundled web UI load the single-page app")
    void forwardsAppRoutesToIndex() throws Exception {
        mvc.perform(get("/search").param("q", "bm25")).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/admin")).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
    }
}
