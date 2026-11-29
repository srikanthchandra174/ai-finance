package com.example.aifinance.knowledge;

import java.util.List;

/** The only publishers the knowledge base accepts, each with the web domains it publishes on. */
public enum SourceIssuer {
    INCOME_TAX("incometax.gov.in", "incometaxindia.gov.in"),
    EPFO("epfindia.gov.in"),
    PFRDA("pfrda.org.in"),
    SEBI("sebi.gov.in"),
    RBI("rbi.org.in");

    private final List<String> domains;

    SourceIssuer(String... domains) {
        this.domains = List.of(domains);
    }

    /** True for the issuer's own domain or a subdomain of it (investor.sebi.gov.in). */
    boolean publishesOn(String host) {
        String h = host.toLowerCase();
        return domains.stream().anyMatch(d -> h.equals(d) || h.endsWith("." + d));
    }

    List<String> domains() {
        return domains;
    }
}
