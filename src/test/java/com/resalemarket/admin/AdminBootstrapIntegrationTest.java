package com.resalemarket.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.resalemarket.audit.AuditLogService;
import com.resalemarket.support.IntegrationTest;
import com.resalemarket.support.TestAccounts;
import com.resalemarket.user.UserService;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** The first administrator, created the way the server does it at start-up, against PostgreSQL. */
@IntegrationTest
class AdminBootstrapIntegrationTest {

    private static final String DOMAIN = "admin-itest.example";
    private static final String ADDRESS = "first-admin@" + DOMAIN;
    private static final String PASSWORD = "a-long-enough-password";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private UserService userService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private AuditLogService auditLog;

    @Autowired
    private TransactionTemplate transaction;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM admin_audit_logs WHERE action = 'ADMIN_BOOTSTRAPPED' AND target_id IN (SELECT id::text FROM users WHERE email LIKE ?)", "%@" + DOMAIN);
        jdbc.update("DELETE FROM users WHERE email LIKE ?", "%@" + DOMAIN);
    }

    private void startUp(String email, String password) {
        new AdminBootstrap(
                new AdminProperties(new AdminProperties.Bootstrap(email, password, "First Admin")), userService, passwordEncoder, auditLog, transaction)
                .run(null);
    }

    @Test
    void theFirstAdministratorCanSignInAndUseTheAdministrationArea() throws Exception {
        startUp(ADDRESS, PASSWORD);

        var login = TestAccounts.signIn(mockMvc, json, ADDRESS, PASSWORD);

        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE email = ?", String.class, ADDRESS)).isEqualTo("ACTIVE");
        mockMvc.perform(get("/api/v1/users/me").header("Authorization", TestAccounts.bearer(login)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles", containsInAnyOrder("ROLE_ADMIN", "ROLE_USER")))
                .andExpect(jsonPath("$.displayName").value("First Admin"));
        mockMvc.perform(get("/api/v1/admin/audit-logs").header("Authorization", TestAccounts.bearer(login))).andExpect(status().isOk());
    }

    @Test
    void thePasswordIsStoredOnlyAsAHashAndTheCreationIsOnTheAuditTrailWithNoActor() {
        startUp(ADDRESS, PASSWORD);

        String stored = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, ADDRESS);
        assertThat(stored).startsWith("{bcrypt}").doesNotContain(PASSWORD);
        List<String> audited = jdbc.queryForList(
                "SELECT action || ':' || coalesce(actor_id::text, 'none') FROM admin_audit_logs WHERE action = 'ADMIN_BOOTSTRAPPED' "
                        + "AND target_id = (SELECT id::text FROM users WHERE email = ?)", String.class, ADDRESS);
        assertThat(audited).containsExactly("ADMIN_BOOTSTRAPPED:none");
    }

    @Test
    void startingAgainChangesNothingNotEvenWithAnotherPassword() throws Exception {
        startUp(ADDRESS, PASSWORD);
        startUp(ADDRESS, "a-different-password");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, ADDRESS)).isEqualTo(1);
        TestAccounts.signIn(mockMvc, json, ADDRESS, PASSWORD);
        TestAccounts.login(mockMvc, json, ADDRESS, "a-different-password").andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM admin_audit_logs WHERE action = 'ADMIN_BOOTSTRAPPED' AND target_id = (SELECT id::text FROM users WHERE email = ?)",
                Integer.class, ADDRESS)).as("audited once").isEqualTo(1);
    }

    @Test
    void anExistingMemberWithThatAddressIsNeverPromotedNorGivenANewPassword() throws Exception {
        TestAccounts.register(mockMvc, json, ADDRESS, "the-members-own-password", "A Member");

        startUp(ADDRESS, PASSWORD);

        var login = TestAccounts.signIn(mockMvc, json, ADDRESS, "the-members-own-password");
        mockMvc.perform(get("/api/v1/users/me").header("Authorization", TestAccounts.bearer(login)))
                .andExpect(jsonPath("$.roles", containsInAnyOrder("ROLE_USER")));
        TestAccounts.login(mockMvc, json, ADDRESS, PASSWORD).andExpect(status().isUnauthorized());
    }

    @Test
    void withNothingConfiguredNoAccountIsCreated() {
        int before = jdbc.queryForObject("SELECT count(*) FROM users", Integer.class);

        startUp("", "");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Integer.class)).isEqualTo(before);
    }
}
