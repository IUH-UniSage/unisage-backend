package com.unisage.backend.exception;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Client mistakes that Spring MVC raises before reaching a controller method (wrong method, wrong
 * Content-Type, missing parameter) must answer 4xx, not the catch-all 500 of
 * {@link GlobalExceptionHandler}. Runs through a real DispatcherServlet so the exceptions are the
 * ones Spring actually throws.
 */
class ClientErrorMappingTest {

    @RestController
    static class AuthLikeController {
        @PostMapping("/auth/login")
        Map<String, String> login(@RequestBody Map<String, String> body) {
            return Map.of("ok", "true");
        }

        @GetMapping("/documents")
        Map<String, String> documents(@RequestParam("page") int page) {
            return Map.of("page", String.valueOf(page));
        }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ReflectionTestUtils.setField(handler, "maxFileSize", "10MB");
        mvc = MockMvcBuilders.standaloneSetup(new AuthLikeController())
                .setControllerAdvice(handler)
                .build();
    }

    @Test
    void wrongMethod_returns405WithAllowHeader_notServerError() throws Exception {
        mvc.perform(get("/auth/login"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", "POST"))
                .andExpect(jsonPath("$.code").value(ErrorCode.METHOD_NOT_ALLOWED.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.METHOD_NOT_ALLOWED.getMessage()));
    }

    @Test
    void unsupportedContentType_returns415() throws Exception {
        mvc.perform(post("/auth/login").contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value(ErrorCode.UNSUPPORTED_MEDIA_TYPE.getCode()));
    }

    @Test
    void missingRequiredParameter_returns400NamingIt() throws Exception {
        mvc.perform(get("/documents"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.VALIDATION_ERROR.getCode()))
                .andExpect(jsonPath("$.errors.page").exists());
    }

    @Test
    void correctCall_stillWorks() throws Exception {
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"a\":\"b\"}"))
                .andExpect(status().isOk());
    }
}
