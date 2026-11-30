package com.resalemarket.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.resalemarket.common.exception.BusinessRuleException;
import com.resalemarket.common.exception.ConflictException;
import com.resalemarket.common.exception.FieldValidationException;
import com.resalemarket.common.exception.ResourceNotFoundException;
import com.resalemarket.location.LocationService;
import com.resalemarket.support.MutableClock;
import com.resalemarket.user.dto.AdminUserSummary;
import com.resalemarket.user.dto.AdminUserView;
import com.resalemarket.user.entity.Role;
import com.resalemarket.user.entity.User;
import com.resalemarket.user.entity.UserProfile;
import com.resalemarket.user.entity.UserStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

/** What an administrator may do to an account, and what they may not. */
@ExtendWith(MockitoExtension.class)
class UserAdminServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");

    @Mock
    private UserRepository userRepository;

    @Mock
    private UserProfileRepository profileRepository;

    @Mock
    private RoleRepository roleRepository;

    @Mock
    private UserAdminRepository adminRepository;

    @Mock
    private LocationService locationService;

    private final MutableClock clock = new MutableClock(NOW);
    private final UUID administrator = UUID.randomUUID();
    private final UUID target = UUID.randomUUID();
    private UserService service;

    @BeforeEach
    void setUp() {
        service = new UserService(userRepository, profileRepository, roleRepository, adminRepository, new UserMapperImpl(), locationService, clock);
    }

    private User account(UUID id, UserStatus status, Role... roles) {
        return UserFixtures.withIdAndStatus(UserFixtures.user("member@example.com", roles), id, status);
    }

    private UserProfile profileOf(User user, String name) {
        UserProfile profile = UserProfile.create(user, name, null);
        ReflectionTestUtils.setField(profile, "id", user.getId());
        return profile;
    }

    // --- suspending ----------------------------------------------------------------------------------------------------

    @Test
    void suspendingMarksTheAccountWithTheTimeAndTheReason() {
        User member = account(target, UserStatus.ACTIVE, UserFixtures.role(Role.USER));
        when(userRepository.findWithLockById(target)).thenReturn(Optional.of(member));
        when(profileRepository.findById(target)).thenReturn(Optional.of(profileOf(member, "Sita")));

        AdminUserView suspended = service.suspend(administrator, target, "  Repeated scam listings ");

        assertThat(member.getStatus()).isEqualTo(UserStatus.SUSPENDED);
        assertThat(member.getSuspendedAt()).isEqualTo(NOW);
        assertThat(member.getSuspensionReason()).isEqualTo("Repeated scam listings");
        verify(userRepository).saveAndFlush(member);
        assertThat(suspended.status()).isEqualTo(UserStatus.SUSPENDED);
        assertThat(suspended.suspensionReason()).isEqualTo("Repeated scam listings");
        assertThat(suspended.suspendedAt()).isEqualTo(NOW);
        assertThat(suspended.displayName()).isEqualTo("Sita");
    }

    @Test
    void aReasonIsRequired() {
        assertThatThrownBy(() -> service.suspend(administrator, target, "   ")).isInstanceOf(FieldValidationException.class);
        assertThatThrownBy(() -> service.suspend(administrator, target, null)).isInstanceOf(FieldValidationException.class);

        verifyNoInteractions(userRepository);
    }

    @Test
    void anAdministratorCannotSuspendTheirOwnAccount() {
        assertThatThrownBy(() -> service.suspend(administrator, administrator, "Testing"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("own account");

        verifyNoInteractions(userRepository);
    }

    @Test
    void anAdministratorsAccountCannotBeSuspendedByAnother() {
        User other = account(target, UserStatus.ACTIVE, UserFixtures.role(Role.USER), UserFixtures.role(Role.ADMIN));
        when(userRepository.findWithLockById(target)).thenReturn(Optional.of(other));

        assertThatThrownBy(() -> service.suspend(administrator, target, "Because")).isInstanceOf(BusinessRuleException.class).hasMessageContaining("administrator");

        assertThat(other.getStatus()).isEqualTo(UserStatus.ACTIVE);
        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void aDeletedAccountCannotBeSuspendedAndASuspendedOneIsAConflict() {
        when(userRepository.findWithLockById(target)).thenReturn(Optional.of(account(target, UserStatus.DELETED)));
        assertThatThrownBy(() -> service.suspend(administrator, target, "Because")).isInstanceOf(BusinessRuleException.class);

        when(userRepository.findWithLockById(target)).thenReturn(Optional.of(account(target, UserStatus.SUSPENDED)));
        assertThatThrownBy(() -> service.suspend(administrator, target, "Because")).isInstanceOf(ConflictException.class);

        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void anUnknownAccountIsNotFound() {
        when(userRepository.findWithLockById(target)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.suspend(administrator, target, "Because")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.reactivate(administrator, target)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.getForAdmin(target)).isInstanceOf(ResourceNotFoundException.class);
    }

    // --- reactivating --------------------------------------------------------------------------------------------------

    @Test
    void reactivatingClearsTheSuspensionAndAnyLockOut() {
        User member = account(target, UserStatus.ACTIVE);
        member.suspend(NOW.minusSeconds(3600), "Spam");
        ReflectionTestUtils.setField(member, "lockedUntil", NOW.plusSeconds(600));
        ReflectionTestUtils.setField(member, "failedLoginAttempts", 3);
        when(userRepository.findWithLockById(target)).thenReturn(Optional.of(member));
        when(profileRepository.findById(target)).thenReturn(Optional.of(profileOf(member, "Sita")));

        AdminUserView reactivated = service.reactivate(administrator, target);

        assertThat(member.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(member.getSuspendedAt()).isNull();
        assertThat(member.getSuspensionReason()).isNull();
        assertThat(member.getLockedUntil()).isNull();
        assertThat(member.getFailedLoginAttempts()).isZero();
        assertThat(reactivated.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(reactivated.suspensionReason()).isNull();
        verify(userRepository).saveAndFlush(member);
    }

    @Test
    void onlyASuspendedAccountCanBeReactivated() {
        when(userRepository.findWithLockById(target)).thenReturn(Optional.of(account(target, UserStatus.ACTIVE)));
        assertThatThrownBy(() -> service.reactivate(administrator, target)).isInstanceOf(ConflictException.class);

        when(userRepository.findWithLockById(target)).thenReturn(Optional.of(account(target, UserStatus.DELETED)));
        assertThatThrownBy(() -> service.reactivate(administrator, target)).isInstanceOf(BusinessRuleException.class);

        verify(userRepository, never()).saveAndFlush(any());
    }

    // --- looking up ----------------------------------------------------------------------------------------------------

    @Test
    void theListKeepsTheOrderOfTheQueryAndTheTotal() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        User a = account(first, UserStatus.ACTIVE);
        User b = account(second, UserStatus.SUSPENDED);
        AdminUserCriteria criteria = new AdminUserCriteria("  sita ", null, null);
        when(adminRepository.count(criteria)).thenReturn(42L);
        when(adminRepository.ids(criteria, 2, 4L)).thenReturn(List.of(second, first));
        when(userRepository.findAllById(List.of(second, first))).thenReturn(List.of(a, b));   // the database does not keep the order
        when(profileRepository.findAllById(List.of(second, first))).thenReturn(List.of(profileOf(a, "First"), profileOf(b, "Second")));

        var page = service.searchForAdmin(criteria, PageRequest.of(2, 2));

        assertThat(criteria.query()).isEqualTo("sita");
        assertThat(page.totalElements()).isEqualTo(42);
        assertThat(page.content()).extracting(AdminUserView::displayName).containsExactly("Second", "First");
        assertThat(page.content().getFirst().status()).isEqualTo(UserStatus.SUSPENDED);
    }

    @Test
    void summariesNameEveryAccountWhateverItsStandingAndSkipUnknownOnes() {
        UUID known = UUID.randomUUID();
        UUID unknown = UUID.randomUUID();
        User suspended = account(known, UserStatus.SUSPENDED);
        when(profileRepository.findAllById(List.of(known, unknown))).thenReturn(List.of(profileOf(suspended, "Suspended Sita")));
        when(userRepository.findAllById(List.of(known, unknown))).thenReturn(List.of(suspended));

        var summaries = service.adminSummaries(List.of(known, unknown));

        assertThat(summaries).containsOnlyKeys(known);
        assertThat(summaries.get(known)).isEqualTo(new AdminUserSummary(known, "Suspended Sita", "member@example.com", UserStatus.SUSPENDED));
        assertThat(service.adminSummaries(List.of())).isEmpty();
    }
}
