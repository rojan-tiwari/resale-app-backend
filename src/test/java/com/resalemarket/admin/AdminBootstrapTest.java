package com.resalemarket.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.resalemarket.audit.AuditAction;
import com.resalemarket.audit.AuditLogService;
import com.resalemarket.audit.AuditTarget;
import com.resalemarket.user.UserService;
import com.resalemarket.user.dto.NewUser;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class AdminBootstrapTest {

    @Mock
    private UserService userService;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private AuditLogService auditLog;

    @Mock
    private TransactionTemplate transaction;

    private AdminBootstrap bootstrap(String email, String password) {
        return new AdminBootstrap(
                new AdminProperties(new AdminProperties.Bootstrap(email, password, "Chief Admin")), userService, passwordEncoder, auditLog, transaction);
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void transactionsRunTheirWork() {
        org.mockito.Mockito.lenient().when(transaction.execute(any())).thenAnswer(call -> ((TransactionCallback<Object>) call.getArgument(0)).doInTransaction(null));
    }

    @Test
    void withNothingConfiguredNothingHappens() {
        bootstrap("", "").run(null);

        verifyNoInteractions(userService, passwordEncoder, auditLog, transaction);
    }

    @Test
    void theAccountIsCreatedWithAHashedPasswordAndTheCreationIsAudited() {
        UUID id = UUID.randomUUID();
        when(passwordEncoder.encode("a-long-enough-password")).thenReturn("{bcrypt}hash");
        when(userService.createAdministrator(any())).thenReturn(Optional.of(id));

        bootstrap("admin@example.com", "a-long-enough-password").run(null);

        ArgumentCaptor<NewUser> created = ArgumentCaptor.forClass(NewUser.class);
        verify(userService).createAdministrator(created.capture());
        assertThat(created.getValue().email()).isEqualTo("admin@example.com");
        assertThat(created.getValue().passwordHash()).isEqualTo("{bcrypt}hash");
        assertThat(created.getValue().displayName()).isEqualTo("Chief Admin");
        verify(auditLog).record(isNull(), eq(AuditAction.ADMIN_BOOTSTRAPPED), eq(AuditTarget.USER), eq(id), eq(Map.of()));
    }

    @Test
    void anExistingAccountIsLeftAloneAndNothingIsAudited() {
        when(passwordEncoder.encode(any())).thenReturn("{bcrypt}hash");
        when(userService.createAdministrator(any())).thenReturn(Optional.empty());

        bootstrap("admin@example.com", "a-long-enough-password").run(null);

        verify(auditLog, never()).record(any(), any(), any(), any(), any());
    }

    @Test
    void anotherInstanceCreatingItAtTheSameMomentIsNotAnError() {
        when(passwordEncoder.encode(any())).thenReturn("{bcrypt}hash");
        doThrow(new DataIntegrityViolationException("uq_users_email")).when(transaction).execute(any());

        bootstrap("admin@example.com", "a-long-enough-password").run(null);   // does not throw
    }
}
