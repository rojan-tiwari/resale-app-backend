package com.resalemarket.auth.twostep;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class Base32Test {

    private static String encode(String text) {
        return Base32.encode(text.getBytes(StandardCharsets.US_ASCII));
    }

    @Test
    void matchesTheTestVectorsOfRfc4648WithoutPadding() {
        assertThat(encode("")).isEmpty();
        assertThat(encode("f")).isEqualTo("MY");
        assertThat(encode("fo")).isEqualTo("MZXQ");
        assertThat(encode("foo")).isEqualTo("MZXW6");
        assertThat(encode("foob")).isEqualTo("MZXW6YQ");
        assertThat(encode("fooba")).isEqualTo("MZXW6YTB");
        assertThat(encode("foobar")).isEqualTo("MZXW6YTBOI");
    }

    @Test
    void decodingIsTheInverseAndForgivesWhatPeopleTypeOrCopy() {
        assertThat(new String(Base32.decode("MZXW6YTBOI"), StandardCharsets.US_ASCII)).isEqualTo("foobar");
        assertThat(new String(Base32.decode("mzxw 6ytb-oi"), StandardCharsets.US_ASCII)).isEqualTo("foobar");
        assertThat(new String(Base32.decode("MZXW6YQ="), StandardCharsets.US_ASCII)).isEqualTo("foob");
    }

    @Test
    void aCharacterOutsideTheAlphabetMakesTheWholeValueInvalid() {
        assertThat(Base32.decode("MZXW6!TBOI")).isNull();
        assertThat(Base32.decode("0189")).isNull();
    }

    @Test
    void aTwentyByteSecretSurvivesTheRoundTrip() {
        byte[] secret = new byte[20];
        for (int i = 0; i < secret.length; i++) {
            secret[i] = (byte) (i * 37 + 11);
        }

        assertThat(Base32.encode(secret)).hasSize(32).matches("[A-Z2-7]+");
        assertThat(Base32.decode(Base32.encode(secret))).isEqualTo(secret);
    }
}
