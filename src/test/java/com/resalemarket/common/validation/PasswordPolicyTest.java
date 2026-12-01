package com.resalemarket.common.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PasswordPolicyTest {

    private static Optional<String> check(String password) {
        return PasswordPolicy.violation(password, List.of());
    }

    @Test
    void aLongPhraseOfOnesOwnIsAccepted() {
        assertThat(check("correct horse battery")).isEmpty();
        assertThat(check("my cat sleeps on the roof")).isEmpty();
        assertThat(check("Resale@2026-Kathmandu-valley")).isEmpty();
    }

    @Test
    void noCompositionRulesArePushedOnPeople() {
        // Twelve plain lower-case letters are fine: length is what matters (NIST SP 800-63B).
        assertThat(check("ghostly river market")).isEmpty();
        assertThat(check("tabletopcarpenter")).isEmpty();
    }

    @Test
    void shorterThanTwelveCharactersIsRefusedWhateverItContains() {
        assertThat(check("Xq7#mP2$vL9")).contains("must be at least 12 characters");   // 11
        assertThat(check("Xq7#mP2$vL9z")).isEmpty();                                   // 12
        assertThat(check("")).contains("must be at least 12 characters");
        assertThat(check(null)).contains("must be at least 12 characters");
    }

    @Test
    void lengthIsCountedInCharactersNotBytes() {
        // Twelve Devanagari letters are 36 bytes but only 12 characters, and a distinct run of them is a fine password.
        assertThat(check("नमस्ते नेपाल काठमाडौं")).isEmpty();
        assertThat(check("नमस्ते नेपा")).contains("must be at least 12 characters");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "password1234", "Password12345", "PASSWORD123456", "p@ssw0rd2026!", "passw0rd!!!!!",
        "iloveyou1234", "qwerty123456", "Qwerty12345!!", "welcome12345!", "admin1234567",
        "letmein123456", "resalemarket2026", "Nepal@123456789", "kathmandu123456",
    })
    void wellKnownPasswordsAreRefusedEvenWhenDressedUp(String password) {
        assertThat(check(password)).contains(
                password.length() < 12 ? "must be at least 12 characters" : "is too common or too easy to guess; choose a longer phrase of your own");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "aaaaaaaaaaaa", "111111111111", "abababababab", "abcabcabcabc", "123123123123", "xyzxyzxyzxyz",
        "abcdefghijkl", "zyxwvutsrqpo", "qwertyuiopas", "asdfghjklzxc", "123456789012", "987654321098",
    })
    void repetitionsAndRunsAreRefused(String password) {
        assertThat(check(password)).contains("is too common or too easy to guess; choose a longer phrase of your own");
    }

    @Test
    void aCommonWordInsideALongerPhraseIsFine() {
        // Only the whole password (minus what is stuck on its ends) is compared, so ordinary phrases are not caught by accident.
        assertThat(check("the password manager is open")).isEmpty();
        assertThat(check("welcome to my kathmandu shop")).isEmpty();
    }

    @Test
    void thePasswordMustNotContainThePersonsAddressOrName() {
        List<String> personal = List.of("sita.sharma@example.com", "Sita Sharma");

        assertThat(PasswordPolicy.violation("sharma-loves-2026-tea", personal)).contains("must not contain your name or e-mail address");
        assertThat(PasswordPolicy.violation("S1ta!S1ta!S1ta!x", personal)).contains("must not contain your name or e-mail address");   // look-alike letters undone
        assertThat(PasswordPolicy.violation("my tea garden is far away", personal)).isEmpty();
        // Parts shorter than four letters ("com", a short name) would refuse far too much to be worth it.
        assertThat(PasswordPolicy.violation("a long phrase about commerce", List.of("ram@x.com"))).isEmpty();
    }

    @Test
    void unknownPeopleAndNullWordsAreHarmless() {
        assertThat(PasswordPolicy.violation("my tea garden is far away", java.util.Arrays.asList((String) null, ""))).isEmpty();
    }
}
