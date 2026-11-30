package com.resalemarket.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.jayway.jsonpath.JsonPath;
import com.resalemarket.listing.ListingIntegrationSupportAccess;
import com.resalemarket.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Whatever a client does wrong, the answer has the one shape of the contract (RFC 9457, with a stable {@code code} and a time), and says nothing
 * about how the server works: no stack trace, no class or package name, no SQL, no constraint name.
 */
@IntegrationTest
class ErrorResponsesIntegrationTest extends ListingIntegrationSupportAccess {

    private record Case(String name, AbstractMockHttpServletRequestBuilder<?> request, Member who, int status, String code) {
    }

    private MvcResult run(Case c) throws Exception {
        return call(c.request(), c.who()).andReturn();
    }

    @Test
    void everyKindOfBadRequestGetsTheProblemShapeAndLeaksNothing() throws Exception {
        Member member = member("errorsmember");
        Member administrator = adminMember("errorsadmin");
        String missingUuid = "7c9e6679-7425-40de-944b-e07fc1f90ae7";
        String draft = createDraft(member);
        List<Case> cases = List.of(
                new Case("an address that does not exist", get("/api/v1/nothing-here"), member, 404, "NOT_FOUND"),
                new Case("an address under /admin that does not exist", get("/api/v1/admin/nothing-here"), administrator, 404, "NOT_FOUND"),
                new Case("the wrong method on a known address", delete("/api/v1/categories"), member, 405, "METHOD_NOT_ALLOWED"),
                new Case("a body that is not JSON", post("/api/v1/listings").contentType(MediaType.APPLICATION_JSON).content("{broken"), member, 400, "BAD_REQUEST"),
                new Case("a body of the wrong type", post("/api/v1/listings").contentType(MediaType.TEXT_PLAIN).content("x"), member, 415, "UNSUPPORTED_MEDIA_TYPE"),
                new Case("an id that is not an id", get("/api/v1/conversations/not-an-id"), member, 400, "BAD_REQUEST"),
                new Case("an enumeration value that does not exist", get("/api/v1/listings/mine?status=ALMOST"), member, 400, "BAD_REQUEST"),
                new Case("a number that is not a number", get("/api/v1/categories/abc"), null, 400, "BAD_REQUEST"),
                new Case("an upload that carries no photo", MockMvcRequestBuilders.multipart("/api/v1/listings/" + draft + "/images"), member, 400, "VALIDATION_FAILED"),
                new Case("a field the contract forbids", post("/api/v1/reports").contentType(MediaType.APPLICATION_JSON).content("{\"listingId\":\"x\"}"), member, 400, "BAD_REQUEST"),
                new Case("a listing that is not there", patch("/api/v1/listings/" + missingUuid + "/status").contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"SOLD\"}"), member, 404, "NOT_FOUND"),
                new Case("a record that is not there", put("/api/v1/admin/categories/999999").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Nothing here\"}"), administrator, 404, "NOT_FOUND"),
                new Case("no token", get("/api/v1/users/me"), null, 401, "UNAUTHORIZED"),
                new Case("a token without the role", get("/api/v1/admin/users"), member, 403, "FORBIDDEN"),
                new Case("a token that is not a token", get("/api/v1/users/me").header("Authorization", "Bearer not.a.token"), null, 401, "UNAUTHORIZED"));

        for (Case c : cases) {
            MvcResult result = run(c);
            String body = result.getResponse().getContentAsString();

            assertThat(result.getResponse().getStatus()).as(c.name() + " status, body " + body).isEqualTo(c.status());
            assertThat(result.getResponse().getContentType()).as(c.name() + " content type").startsWith("application/problem+json");
            assertThat((String) JsonPath.read(body, "$.code")).as(c.name() + " code").isEqualTo(c.code());
            assertThat((Integer) JsonPath.read(body, "$.status")).as(c.name() + " status in body").isEqualTo(c.status());
            assertThat((String) JsonPath.read(body, "$.timestamp")).as(c.name() + " timestamp").isNotBlank();
            assertThat((String) JsonPath.read(body, "$.detail")).as(c.name() + " detail").isNotBlank();
            for (String leak : List.of("Exception", "at com.", "at org.", "java.", "org.springframework", "com.resalemarket", "SQL", "constraint", "hibernate", "Caused by")) {
                assertThat(body).as(c.name() + " must not mention " + leak).doesNotContain(leak);
            }
        }
    }

    @Test
    void aValidationFailureListsEveryInvalidFieldAndNothingElse() throws Exception {
        Member member = member("errorsmember2");

        MvcResult result = postJson("/api/v1/listings", member, Map.of("title", "x", "description", "short", "price", -1)).andReturn();
        String body = result.getResponse().getContentAsString();

        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        assertThat((String) JsonPath.read(body, "$.code")).isEqualTo("VALIDATION_FAILED");
        List<String> fields = JsonPath.read(body, "$.errors[*].field");
        assertThat(fields).contains("title", "description", "price");
        assertThat(body).doesNotContain("com.resalemarket").doesNotContain("Exception");
    }

    @Test
    void theApiDocumentationIsNotPublishedInProductionButTheTestProfileIsNotDevelopment() throws Exception {
        // The production profile switches Swagger off (application-prod.yml). Here the point is that nothing under /v3 or /swagger-ui answers
        // an anonymous visitor with data about members: with springdoc enabled it is the contract only, never a record.
        MvcResult result = mockMvc.perform(get("/v3/api-docs")).andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain("password_hash").doesNotContain("passwordHash");
    }

    @Test
    void aTooLargeUploadAnswersTheContractNotAnErrorPage() throws Exception {
        Member seller = member("errorsseller");
        String listing = createDraft(seller);
        MockMultipartFile huge = new MockMultipartFile("images", "huge.jpg", "image/jpeg", new byte[6 * 1024 * 1024]);

        MvcResult result = call(MockMvcRequestBuilders.multipart("/api/v1/listings/" + listing + "/images").file(huge), seller).andReturn();

        assertThat(result.getResponse().getStatus()).isIn(400, 413);
        assertThat(result.getResponse().getContentType()).startsWith("application/problem+json");
    }
}
