package com.resalemarket.admin;

import com.resalemarket.audit.AuditAction;
import com.resalemarket.audit.AuditLogService;
import com.resalemarket.audit.AuditTarget;
import com.resalemarket.user.UserService;
import com.resalemarket.user.dto.NewUser;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates the first administrator at start-up, from {@code ADMIN_EMAIL} and {@code ADMIN_PASSWORD}.
 *
 * <p>Nobody can register as an administrator through the API, so there has to be one way in. It is the environment of whoever runs
 * the server: when both values are set and no account has that address, the account is created (member and administrator, active,
 * the password hashed with the application's encoder). Starting again changes nothing, an existing account is never promoted or
 * given another password, and nothing about the account (not even its address) is written to the log. Two instances starting
 * together settle on one account through the unique e-mail constraint.
 */
@Component
class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final AdminProperties properties;
    private final UserService userService;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogService auditLog;
    private final TransactionTemplate transaction;

    AdminBootstrap(
            AdminProperties properties,
            UserService userService,
            PasswordEncoder passwordEncoder,
            AuditLogService auditLog,
            TransactionTemplate transaction) {
        this.properties = properties;
        this.userService = userService;
        this.passwordEncoder = passwordEncoder;
        this.auditLog = auditLog;
        this.transaction = transaction;
    }

    @Override
    public void run(ApplicationArguments args) {
        AdminProperties.Bootstrap bootstrap = properties.bootstrap();
        if (!bootstrap.enabled()) {
            return;
        }
        NewUser administrator = new NewUser(bootstrap.email(), passwordEncoder.encode(bootstrap.password()), bootstrap.displayName(), null);
        Optional<UUID> created;
        try {
            // The account and its audit record are one transaction: both exist or neither does.
            created = transaction.execute(status -> {
                Optional<UUID> id = userService.createAdministrator(administrator);
                id.ifPresent(userId -> auditLog.record(null, AuditAction.ADMIN_BOOTSTRAPPED, AuditTarget.USER, userId, Map.of()));
                return id;
            });
        } catch (DataIntegrityViolationException raced) {
            created = Optional.empty();   // another instance created it at the same moment
        }
        if (created != null && created.isPresent()) {
            log.info("Created the first administrator account {}", created.get());
        } else {
            log.info("The bootstrap administrator account already exists; nothing was changed");
        }
    }
}
