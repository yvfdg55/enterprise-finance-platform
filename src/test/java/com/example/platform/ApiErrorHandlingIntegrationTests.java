package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.example.platform.api.error.ApiErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({ApiErrorHandlingIntegrationTests.ErrorProbeController.class, TestProbeSecurityConfiguration.class})
class ApiErrorHandlingIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void validationErrorUsesLocalizedJsonAndTraceId() throws Exception {
        MvcResult result = mockMvc.perform(post("/__test/errors/validation")
                        .header("Accept-Language", "ar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requiredValue\":\"present\",\"text\":\" \",\"shortText\":\"ok\",\"email\":\"user@example.org\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value("حقل واحد أو أكثر من حقول الطلب غير صالح."))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andReturn();
        assertTraceIdMatchesHeader(result);
    }

    @Test
    void validationErrorCodeIsStableAcrossSupportedLocales() throws Exception {
        String invalidBody = "{\"text\":\" \",\"shortText\":\"ok\",\"email\":\"user@example.org\"}";
        ApiErrorResponse english = objectMapper.readValue(mockMvc.perform(post("/__test/errors/validation")
                        .header("Accept-Language", "en")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString(), ApiErrorResponse.class);
        ApiErrorResponse arabic = objectMapper.readValue(mockMvc.perform(post("/__test/errors/validation")
                        .header("Accept-Language", "ar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString(), ApiErrorResponse.class);

        assertEquals("VALIDATION_ERROR", english.code());
        assertEquals(english.code(), arabic.code());
        assertFalse(english.message().equals(arabic.message()));
    }

    @Test
    void validRequestPassesValidation() throws Exception {
        mockMvc.perform(post("/__test/errors/validation")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requiredValue\":\"present\",\"text\":\"hello\",\"shortText\":\"brief\",\"email\":\"user@example.org\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string("ok"));
    }

    @Test
    void nullRequiredFieldIsRejected() throws Exception {
        MvcResult result = mockMvc.perform(post("/__test/errors/validation")
                        .header("Accept-Language", "en")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"hello\",\"shortText\":\"brief\",\"email\":\"user@example.org\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value("One or more request fields are invalid."))
                .andReturn();
        assertTraceIdMatchesHeader(result);
    }

    @Test
    void sizeAndEmailConstraintsAreAppliedWithoutEchoingValues() throws Exception {
        String invalidEmail = "not-an-email";
        String invalidBody = "{\"requiredValue\":\"present\",\"text\":\"hello\",\"shortText\":\"value-exceeds-limit\",\"email\":\""
                + invalidEmail + "\"}";
        MvcResult result = mockMvc.perform(post("/__test/errors/validation")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andReturn();
        String responseBody = result.getResponse().getContentAsString();
        assertFalse(responseBody.contains(invalidEmail));
        assertFalse(responseBody.contains("value-exceeds-limit"));
        assertTraceIdMatchesHeader(result);
    }

    @Test
    void missingResourceReturnsLocalizedNotFoundError() throws Exception {
        MvcResult result = mockMvc.perform(get("/__test/errors/missing")
                        .header("Accept-Language", "en"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("The requested resource was not found."))
                .andExpect(jsonPath("$.status").value(404))
                .andReturn();
        assertTraceIdMatchesHeader(result);
    }

    @Test
    void malformedRequestReturnsBadRequestError() throws Exception {
        MvcResult result = mockMvc.perform(post("/__test/errors/validation")
                        .header("Accept-Language", "en")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value("The request is invalid."))
                .andExpect(jsonPath("$.status").value(400))
                .andReturn();
        assertTraceIdMatchesHeader(result);
    }

    @Test
    void unsupportedMethodReturnsMethodNotAllowedError() throws Exception {
        MvcResult result = mockMvc.perform(post("/__test/errors/internal"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.status").value(405))
                .andReturn();
        assertTraceIdMatchesHeader(result);
    }

    @Test
    void unsupportedMediaTypeReturnsUnsupportedMediaTypeError() throws Exception {
        MvcResult result = mockMvc.perform(post("/__test/errors/validation")
                        .contentType(MediaType.APPLICATION_XML)
                        .content("<request/>"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"))
                .andExpect(jsonPath("$.status").value(415))
                .andReturn();
        assertTraceIdMatchesHeader(result);
    }

    @Test
    void internalErrorDoesNotExposeExceptionDetails() throws Exception {
        MvcResult result = mockMvc.perform(get("/__test/errors/internal")
                        .header("Accept-Language", "en"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value("An unexpected server error occurred."))
                .andExpect(jsonPath("$.status").value(500))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertFalse(body.contains("INTERNAL_SENTINEL"));
        assertFalse(body.contains("IllegalStateException"));
        assertFalse(body.contains(" at "));
        assertTraceIdMatchesHeader(result);
    }

    @Test
    void dataAccessErrorUsesSafeUnifiedResponse() throws Exception {
        MvcResult result = mockMvc.perform(get("/__test/errors/database")
                        .header("Accept-Language", "ar"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("DATA_ACCESS_ERROR"))
                .andExpect(jsonPath("$.message").value("حدث خطأ غير متوقع أثناء الوصول إلى البيانات."))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertFalse(body.contains("DATABASE_SECRET_SENTINEL"));
        assertFalse(body.contains("DataAccessResourceFailureException"));
        assertTraceIdMatchesHeader(result);
    }

    private void assertTraceIdMatchesHeader(MvcResult result) throws Exception {
        ApiErrorResponse error = objectMapper.readValue(result.getResponse().getContentAsString(), ApiErrorResponse.class);
        String headerTraceId = result.getResponse().getHeader("X-Trace-Id");
        assertNotNull(headerTraceId);
        assertEquals(headerTraceId, error.traceId());
        assertEquals(headerTraceId, UUID.fromString(headerTraceId).toString());
    }

    @RestController
    @Validated
    static class ErrorProbeController {

        @PostMapping("/__test/errors/validation")
        String validation(@Valid @RequestBody ValidationRequest request) {
            return "ok";
        }

        @GetMapping("/__test/errors/internal")
        String internal() {
            throw new IllegalStateException("INTERNAL_SENTINEL must never be returned");
        }

        @GetMapping("/__test/errors/database")
        String databaseFailure() {
            throw new DataAccessResourceFailureException("DATABASE_SECRET_SENTINEL must never be returned");
        }
    }

    public record ValidationRequest(
            @NotNull String requiredValue,
            @NotBlank String text,
            @Size(max = 12) String shortText,
            @Email String email) {
    }
}
