package com.example.aifinance.knowledge;

import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Properties;

/** Where a document came from. Every field is required: an undated or unattributed rule is not trusted. */
public record SourceMetadata(SourceIssuer source, String title, String url, LocalDate sourceDate,
                             LocalDate effectiveDate) {

    /** Reads the sidecar file's keys: source, title, url, source-date, effective-date. */
    static SourceMetadata from(Properties p) {
        String issuerName = required(p, "source");
        SourceIssuer issuer = Arrays.stream(SourceIssuer.values())
                .filter(i -> i.name().equalsIgnoreCase(issuerName))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "source must be one of " + Arrays.toString(SourceIssuer.values())));
        String title = required(p, "title");
        if (title.length() > 300) {
            throw new IllegalArgumentException("title is longer than 300 characters");
        }
        String url = required(p, "url");
        URI uri = URI.create(url);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || !issuer.publishesOn(uri.getHost())
                || url.length() > 1000) {
            throw new IllegalArgumentException("url must be an https address on " + issuer.domains());
        }
        return new SourceMetadata(issuer, title, url, date(p, "source-date"), date(p, "effective-date"));
    }

    private static String required(Properties p, String key) {
        String v = p.getProperty(key);
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException("missing " + key);
        }
        return v.strip();
    }

    private static LocalDate date(Properties p, String key) {
        String value = required(p, key);
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(key + " must look like 2026-04-01");
        }
    }
}
