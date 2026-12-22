package com.nextora.workspace.job;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SourceQuoteVerifierTest {
    private static final String SOURCE = "標題：軟件工程師 😀\r\n職責：開發系統。\r\n入職要求：流利英語。\r\n\r\n流利英語。";

    @Test
    void findsTheFirstExactSpanUsingUtf16Offsets() {
        var result = SourceQuoteVerifier.verify(SOURCE, "流利英語。");
        assertThat(result.status()).isEqualTo("verified");
        assertThat(result.span()).isNotNull();
        String quote = "流利英語。";
        int first = SOURCE.indexOf(quote);
        assertThat(result.span().start()).isEqualTo(first);
        assertThat(result.span().end()).isEqualTo(first + quote.length());
        assertThat(SOURCE.substring(result.span().start(), result.span().end())).isEqualTo(quote);
        assertThat(SOURCE.indexOf("😀")).isLessThan(SOURCE.indexOf("流利英語。"));
        assertThat(SourceQuoteVerifier.verify("a😀b", "😀").span().end()).isEqualTo(3);
    }

    @Test
    void rejectsChangedScriptsCaseWhitespaceAndSanitizedOnlyText() {
        String raw = "Must​ speak English.  Fluent in English.\r\n";
        assertThat(SourceQuoteVerifier.verify(raw, "Must speak English.").status()).isEqualTo("unverified");
        assertThat(SourceQuoteVerifier.verify(raw, "流利英語。").status()).isEqualTo("unverified");
        assertThat(SourceQuoteVerifier.verify("Fluent English.", "fluent english.").status()).isEqualTo("unverified");
        assertThat(SourceQuoteVerifier.verify("Fluent English.", "Fluent  English.").status()).isEqualTo("unverified");
        assertThat(SourceQuoteVerifier.verify(raw, "fluent in English.").status()).isEqualTo("unverified");
    }

    @Test
    void reportsMissingQuoteAsNoneAndNeverManufacturesASpan() {
        assertThat(SourceQuoteVerifier.verify(SOURCE, null).status()).isEqualTo("none");
        assertThat(SourceQuoteVerifier.verify(SOURCE, " \r\n\t").status()).isEqualTo("none");
        assertThat(SourceQuoteVerifier.verify(SOURCE, "not present").span()).isNull();
        assertThat(SourceQuoteVerifier.verify(null, "anything").status()).isEqualTo("unverified");
    }
}
