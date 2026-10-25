package com.example.platform;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.context.i18n.LocaleContextHolder;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@Import({LocalizationIntegrationTests.LocalizationProbeController.class, TestProbeSecurityConfiguration.class})
@ActiveProfiles("test")
class LocalizationIntegrationTests {

    private static final String MESSAGE_CODE = "app.greeting";

    @Autowired
    private MessageSource messageSource;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void loadsEnglishMessage() {
        assertEquals("Welcome to the platform.",
                messageSource.getMessage(MESSAGE_CODE, null, Locale.ENGLISH));
    }

    @Test
    void loadsArabicMessage() {
        assertEquals("مرحباً بك في المنصة.",
                messageSource.getMessage(MESSAGE_CODE, null, Locale.forLanguageTag("ar")));
    }

    @Test
    void acceptLanguageSelectsArabicMessage() throws Exception {
        mockMvc.perform(get("/__test/localized-message").header("Accept-Language", "ar"))
                .andExpect(status().isOk())
                .andExpect(content().string("مرحباً بك في المنصة."));
    }

    @Test
    void acceptLanguageSelectsEnglishMessage() throws Exception {
        mockMvc.perform(get("/__test/localized-message").header("Accept-Language", "en"))
                .andExpect(status().isOk())
                .andExpect(content().string("Welcome to the platform."));
    }

    @Test
    void defaultsToEnglishWhenAcceptLanguageIsMissing() throws Exception {
        mockMvc.perform(get("/__test/localized-message"))
                .andExpect(status().isOk())
                .andExpect(content().string("Welcome to the platform."));
    }

    @Test
    void unsupportedLocaleFallsBackToEnglish() throws Exception {
        mockMvc.perform(get("/__test/localized-message").header("Accept-Language", "fr-FR"))
                .andExpect(status().isOk())
                .andExpect(content().string("Welcome to the platform."));
    }

    @Test
    void regionalArabicLocaleFallsBackToArabicLanguageBundle() throws Exception {
        mockMvc.perform(get("/__test/localized-message").header("Accept-Language", "ar-EG"))
                .andExpect(status().isOk())
                .andExpect(content().string("مرحباً بك في المنصة."));
    }

    @Test
    void missingTranslationFallsBackToStableMessageCode() {
        assertEquals("app.missing.translation",
                messageSource.getMessage("app.missing.translation", null, Locale.forLanguageTag("ar")));
    }

    @RestController
    static class LocalizationProbeController {

        private final MessageSource messageSource;

        LocalizationProbeController(MessageSource messageSource) {
            this.messageSource = messageSource;
        }

        @GetMapping("/__test/localized-message")
        String localizedMessage() {
            return messageSource.getMessage(MESSAGE_CODE, null, LocaleContextHolder.getLocale());
        }
    }
}
