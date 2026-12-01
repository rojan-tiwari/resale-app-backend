package com.resalemarket.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.resalemarket.auth.dto.RegisterRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RegisterRequestValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeFactory() {
        factory.close();
    }

    private static Set<String> invalidFields(RegisterRequest request) {
        return validator.validate(request).stream()
                .map(violation -> violation.getPropertyPath().toString())
                .collect(Collectors.toSet());
    }

    private static RegisterRequest withPassword(String password) {
        return new RegisterRequest("sita@example.com", password, "Sita Sharma", null, true);
    }

    @Test
    void aCompleteRequestIsValid() {
        assertThat(validator.validate(new RegisterRequest("sita@example.com", "correct horse", "Sita Sharma", "9812345678", true)))
                .isEmpty();
    }

    @Test
    void thePhoneNumberIsOptional() {
        assertThat(validator.validate(new RegisterRequest("sita@example.com", "correct horse", "Sita Sharma", null, true)))
                .isEmpty();
    }

    @Test
    void theTermsMustBeAccepted() {
        assertThat(invalidFields(new RegisterRequest("sita@example.com", "correct horse", "Sita Sharma", null, false))).containsExactly("acceptTerms");
        assertThat(invalidFields(new RegisterRequest("sita@example.com", "correct horse", "Sita Sharma", null, null))).containsExactly("acceptTerms");
        assertThat(invalidFields(new RegisterRequest("sita@example.com", "correct horse", "Sita Sharma", null, true))).isEmpty();
    }

    @Test
    void everyRequiredFieldIsReportedWhenMissing() {
        assertThat(invalidFields(new RegisterRequest(null, null, null, null, true)))
                .containsExactlyInAnyOrder("email", "password", "displayName");
    }

    @ParameterizedTest
    @ValueSource(strings = {"plain", "a@b", "@example.com", "sita@", "two words@example.com"})
    void rejectsMalformedEmailAddresses(String email) {
        assertThat(invalidFields(new RegisterRequest(email, "correct horse", "Sita", null, true))).contains("email");
    }

    @Test
    void rejectsAnEmailLongerThan254Characters() {
        String email = "a".repeat(250) + "@b.co";

        assertThat(invalidFields(new RegisterRequest(email, "correct horse", "Sita", null, true))).contains("email");
    }

    @Test
    void passwordsNeedAtLeastTwelveCharacters() {
        assertThat(invalidFields(withPassword("Xq7#mP2$vL9"))).containsExactly("password");     // 11
        assertThat(invalidFields(withPassword("12345678"))).containsExactly("password");        // the old minimum is no longer enough
        assertThat(invalidFields(withPassword("Xq7#mP2$vL9z"))).isEmpty();                      // 12
    }

    @Test
    void wellKnownPasswordsAndPatternsAreRejectedHoweverLongTheyAre() {
        assertThat(invalidFields(withPassword("password12345"))).containsExactly("password");
        assertThat(invalidFields(withPassword("aaaaaaaaaaaaaaaa"))).containsExactly("password");
        assertThat(invalidFields(withPassword("qwertyuiopasdf"))).containsExactly("password");
    }

    @Test
    void aPasswordOfOnlySpacesIsRejected() {
        assertThat(invalidFields(withPassword("        "))).containsExactly("password");
    }

    @Test
    void passwordsAreLimitedToBcryptsSeventyTwoBytes() {
        String phrase = "correct horse battery staple ".repeat(3);
        assertThat(invalidFields(withPassword(phrase.substring(0, 72)))).isEmpty();
        assertThat(invalidFields(withPassword(phrase.substring(0, 73)))).containsExactly("password");
    }

    @Test
    void theLimitCountsBytesSoLongNepaliPasswordsAreRejectedCleanlyInsteadOfFailingInTheEncoder() {
        String twentyFourLetters = "नेपालकोराजधानीकाठमाडौंहो"; // 3 bytes each = 72 bytes
        String twentyFiveLetters = "नेपालकोराजधानीकाठमाडौंहोम"; // 75 bytes

        assertThat(invalidFields(withPassword(twentyFourLetters))).isEmpty();
        assertThat(invalidFields(withPassword(twentyFiveLetters))).containsExactly("password");
    }

    @Test
    void thePasswordIsKeptExactlyAsTyped() {
        assertThat(withPassword("  spaces kept  ").password()).isEqualTo("  spaces kept  ");
    }

    @Test
    void surroundingWhitespaceIsDroppedBeforeValidation() {
        RegisterRequest request = new RegisterRequest("  sita@example.com ", "correct horse", "  Sita Sharma ", " 9812345678 ", true);

        assertThat(request.email()).isEqualTo("sita@example.com");
        assertThat(request.displayName()).isEqualTo("Sita Sharma");
        assertThat(request.phone()).isEqualTo("9812345678");
        assertThat(validator.validate(request)).isEmpty();
    }

    @Test
    void aDisplayNameThatIsTooShortOnceTrimmedIsRejected() {
        assertThat(invalidFields(new RegisterRequest("sita@example.com", "correct horse", " A ", null, true)))
                .containsExactly("displayName");
        assertThat(invalidFields(new RegisterRequest("sita@example.com", "correct horse", "A".repeat(81), null, true)))
                .containsExactly("displayName");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "123", "9512345678", "98123456789", "+9769812345678", "98 12345678"})
    void rejectsPhoneNumbersThatAreNotNepaliMobileNumbers(String phone) {
        Set<ConstraintViolation<RegisterRequest>> violations =
                validator.validate(new RegisterRequest("sita@example.com", "correct horse", "Sita", phone, true));

        assertThat(violations).extracting(violation -> violation.getPropertyPath().toString()).containsExactly("phone");
    }

    @Test
    void toStringNeverContainsThePassword() {
        assertThat(withPassword("correct horse").toString()).doesNotContain("correct horse");
    }
}
