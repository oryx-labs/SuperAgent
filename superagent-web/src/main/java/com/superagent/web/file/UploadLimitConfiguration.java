package com.superagent.web.file;

import jakarta.servlet.MultipartConfigElement;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * One per-file limit for Files and message attachments ({@code superagent.files.max-mb}); the request cap leaves
 * room for the multipart envelope.
 */
@Configuration
public class UploadLimitConfiguration {

    @Bean
    MultipartConfigElement multipartConfigElement(@Value("${superagent.files.max-mb:200}") long maxMb) {
        long maxBytes = Math.max(1, maxMb) * 1024 * 1024;
        return new MultipartConfigElement("", maxBytes, maxBytes + 1024 * 1024, 0);
    }
}
