package com.resalemarket.user;

import com.resalemarket.common.exception.BusinessRuleException;
import com.resalemarket.common.exception.ForbiddenException;
import com.resalemarket.common.exception.ConflictException;
import com.resalemarket.common.exception.FieldValidationException;
import com.resalemarket.common.exception.ResourceNotFoundException;
import com.resalemarket.common.exception.UnauthorizedException;
import com.resalemarket.common.response.PageResponse;
import com.resalemarket.location.LocationService;
import com.resalemarket.location.dto.LocationNames;
import com.resalemarket.user.dto.AdminUserSummary;
import com.resalemarket.user.dto.AdminUserView;
import com.resalemarket.user.dto.NewUser;
import com.resalemarket.user.dto.PublicUserResponse;
import com.resalemarket.user.dto.UpdateProfileRequest;
import com.resalemarket.user.dto.UserResponse;
import com.resalemarket.user.entity.Role;
import com.resalemarket.user.entity.User;
import com.resalemarket.user.entity.UserProfile;
import com.resalemarket.user.entity.UserStatus;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Accounts and profiles. Other modules (such as {@code auth}) use this service, never the repositories. */
@Service
@Transactional(readOnly = true)
public class UserService {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);

    private final UserRepository userRepository;
    private final UserProfileRepository profileRepository;
    private final RoleRepository roleRepository;
    private final UserAdminRepository adminRepository;
    private final UserMapper mapper;
    private final LocationService locationService;
    private final Clock clock;

    public UserService(
            UserRepository userRepository,
            UserProfileRepository profileRepository,
            RoleRepository roleRepository,
            UserAdminRepository adminRepository,
            UserMapper mapper,
            LocationService locationService,
            Clock clock) {
        this.userRepository = userRepository;
        this.profileRepository = profileRepository;
        this.roleRepository = roleRepository;
        this.adminRepository = adminRepository;
        this.mapper = mapper;
        this.locationService = locationService;
        this.clock = clock;
    }

    /**
     * Creates an active account with the {@code ROLE_USER} role and its profile, in one transaction.
     *
     * @throws ConflictException if the e-mail address is already registered (compared case-insensitively)
     */
    @Transactional
    public UserResponse createUser(NewUser newUser) {
        String email = User.normaliseEmail(newUser.email());
        if (userRepository.existsByEmail(email)) {
            throw new ConflictException("An account with this email address already exists.");
        }
        Role role = requireRole(Role.USER);

        // Flushing makes two things happen inside this call: the database-generated timestamps are read back for the
        // response, and a concurrent registration of the same e-mail fails on uq_users_email (HTTP 409) right here.
        User registered = User.register(email, newUser.passwordHash(), role);
        if (newUser.acceptedTermsVersion() != null) {
            registered.acceptTerms(clock.instant(), newUser.acceptedTermsVersion());
        }
        User user = userRepository.saveAndFlush(registered);
        UserProfile profile = profileRepository.saveAndFlush(
                UserProfile.create(user, newUser.displayName(), NepalPhone.normalise(newUser.phone())));
        return mapper.toResponse(user, profile);
    }

    /**
     * Creates an active account that is both a member and an administrator, unless the address is already registered: an existing
     * account is left exactly as it is (never promoted, its password never replaced), so this cannot be used to take one over.
     *
     * @return the new account's id, or empty when the address was already registered
     */
    @Transactional
    public Optional<UUID> createAdministrator(NewUser newUser) {
        String email = User.normaliseEmail(newUser.email());
        if (userRepository.existsByEmail(email)) {
            return Optional.empty();
        }
        Role member = requireRole(Role.USER);
        Role administrator = requireRole(Role.ADMIN);
        User user = userRepository.saveAndFlush(User.register(email, newUser.passwordHash(), member, administrator));
        profileRepository.saveAndFlush(UserProfile.create(user, newUser.displayName(), NepalPhone.normalise(newUser.phone())));
        return Optional.of(user.getId());
    }

    /** The account with this e-mail address if it exists and may sign in (not suspended or deleted). */
    public Optional<UserResponse> findActiveByEmail(String email) {
        return userRepository.findByEmail(User.normaliseEmail(email)).filter(UserService::isActive).map(this::toResponse);
    }

    /** The account with this id if it exists and may sign in. Used to decide whether a session may continue. */
    public Optional<UserResponse> findActiveById(UUID id) {
        return userRepository.findWithRolesById(id).filter(UserService::isActive).map(this::toResponse);
    }

    /**
     * The signed-in person's own account, with the private fields.
     *
     * @throws UnauthorizedException if the account was suspended or deleted after the access token was issued: the token is
     *     still valid by signature, but the session must end (the client renews the token, is refused, and signs out)
     */
    public UserResponse getActiveAccount(UUID id) {
        return findActiveById(id).orElseThrow(UserService::sessionEnded);
    }

    /**
     * Saves the profile form. The whole editable profile is replaced, so an optional field left empty is cleared.
     *
     * @throws FieldValidationException if the location ids do not belong together, or the phone number is to be shown
     *     but there is none
     * @throws UnauthorizedException    if the account may no longer be used
     */
    @Transactional
    public UserResponse updateProfile(UUID userId, UpdateProfileRequest request) {
        User user = userRepository.findWithRolesById(userId).filter(UserService::isActive).orElseThrow(UserService::sessionEnded);
        UserProfile profile = profileRepository.findById(userId).orElseThrow(() -> missingProfile(userId));

        String phone = NepalPhone.normalise(request.phone());
        if (request.showPhone() && phone == null) {
            throw new FieldValidationException("showPhone", "Add a phone number to show it on your profile.");
        }
        locationService.resolve(request.provinceId(), request.districtId(), request.municipalityId());

        profile.update(
                request.displayName(),
                phone,
                request.showPhone(),
                request.bio(),
                request.provinceId(),
                request.districtId(),
                request.municipalityId());
        // Flushed here so a concurrent edit (optimistic lock) fails inside this call and the database timestamps are read back.
        profileRepository.saveAndFlush(profile);
        return mapper.toResponse(user, profile);
    }

    /**
     * What anyone may see about a person. Only accounts in good standing have a public profile: a suspended or deleted one is
     * answered like an unknown id, so the response does not reveal that the account exists.
     *
     * @throws ResourceNotFoundException if there is no such active account
     */
    public PublicUserResponse getPublicProfile(UUID id) {
        return findPublicProfile(id).orElseThrow(() -> new ResourceNotFoundException("User", id));
    }

    /** Like {@link #getPublicProfile}, but an unknown, suspended or deleted account is an empty result instead of a 404. */
    public Optional<PublicUserResponse> findPublicProfile(UUID id) {
        return userRepository.findById(id).filter(UserService::isActive).map(user -> {
            UserProfile profile = profileRepository.findById(id).orElseThrow(() -> missingProfile(id));
            LocationNames location = locationService.resolve(
                    profile.getProvinceId(), profile.getDistrictId(), profile.getMunicipalityId());
            // The number is public only with its owner's explicit consent.
            String phone = profile.isShowPhone() ? profile.getPhone() : null;
            return new PublicUserResponse(user.getId(), profile.getDisplayName(), profile.getBio(), user.getCreatedAt(), location, phone);
        });
    }

    /**
     * The display names of the accounts in good standing among {@code ids}, keyed by id; a suspended, deleted or unknown id is
     * left out, so a name never outlives the account's standing and the caller shows a neutral label instead. Two queries, however
     * many ids: this is what a list of conversations needs, where asking for each person in turn would be one query per row.
     */
    public Map<UUID, String> displayNames(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<UUID> inGoodStanding = userRepository.findAllById(ids).stream().filter(UserService::isActive).map(User::getId).toList();
        return profileRepository.findAllById(inGoodStanding).stream()
                .collect(Collectors.toMap(UserProfile::getId, UserProfile::getDisplayName));
    }

    /**
     * Closes an account at its owner's request: status {@code DELETED}, the e-mail address replaced by a placeholder, the password by a hash
     * nobody knows, and the name, phone number, text and place of the profile cleared. What other modules keep about the person is theirs to
     * remove (see {@code AccountService}).
     *
     * @throws BusinessRuleException if the account is an administrator's (the role must be removed first)
     */
    @Transactional
    public void close(UUID userId, String unusableHash) {
        User user = userRepository.findWithLockById(userId).orElseThrow(() -> new ResourceNotFoundException("User", userId));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw sessionEnded();
        }
        if (user.hasRole(Role.ADMIN)) {
            throw new BusinessRuleException("An administrator's account cannot be deleted. Another administrator must remove your administrator role first.");
        }
        user.close("deleted-" + userId + "@deleted.invalid", unusableHash);
        userRepository.saveAndFlush(user);
        UserProfile profile = profileRepository.findById(userId).orElseThrow(() -> missingProfile(userId));
        profile.update("Deleted member", null, false, null, null, null, null);
        profileRepository.saveAndFlush(profile);
        log.info("User {} closed their account", userId);
    }

    /** Whether wrong passwords (or codes) have locked the account for the moment. */
    public boolean isLockedOut(UUID userId) {
        return userRepository.findById(userId).map(user -> user.isLockedAt(clock.instant())).orElse(false);
    }

    /** Whether the account exists and may sign in (not suspended or deleted): one row, no profile, for callers that only need to know. */
    public boolean isActive(UUID userId) {
        return userRepository.findById(userId).filter(UserService::isActive).isPresent();
    }

    /**
     * Makes sure the account may still act. An access token stays valid for up to 15 minutes after an account is suspended, so
     * actions that publish something call this instead of trusting the token alone.
     *
     * @throws UnauthorizedException if the account was suspended or deleted (the web app then signs the person out)
     */
    public void requireActive(UUID userId) {
        userRepository.findById(userId).filter(UserService::isActive).orElseThrow(UserService::sessionEnded);
    }

    /**
     * Counts a wrong password for the account with this e-mail address, and locks it when there have been too many in a row.
     * An unknown address is ignored. This runs in its own transaction so the count is kept even though the sign-in then fails.
     */
    @Transactional
    public void recordFailedLogin(String email, int maxAttempts, Duration lockout) {
        userRepository.findWithLockByEmail(User.normaliseEmail(email)).ifPresent(user -> {
            if (user.registerFailedLogin(clock.instant(), maxAttempts, lockout)) {
                log.warn("User {} locked for {} after {} wrong passwords in a row", user.getId(), lockout, maxAttempts);
            }
        });
    }

    /** Forgets earlier wrong passwords and records when the person signed in. */
    @Transactional
    public void recordSuccessfulLogin(UUID userId) {
        userRepository.findWithLockById(userId).ifPresent(user -> user.registerSuccessfulLogin(clock.instant()));
    }

    /**
     * Stores a new password hash (the caller hashed it; the plain password never reaches this module). Also lifts a lock-out,
     * because whoever got here proved they own the account. Ending the sessions that used the old password is the caller's job.
     *
     * @throws UnauthorizedException if the account may no longer be used
     */
    @Transactional
    public void replacePassword(UUID userId, String newPasswordHash) {
        User user = userRepository.findWithLockById(userId).filter(UserService::isActive).orElseThrow(UserService::sessionEnded);
        user.replacePasswordHash(newPasswordHash);
    }

    /**
     * Ids of the members whose ads must not be shown to the public: suspended and deleted accounts. Search and the home page
     * leave their listings out. The list is empty almost always and short otherwise, so it is passed to the search as an
     * exclusion; if suspensions ever become numerous, a visibility flag on the listing replaces it.
     */
    public List<UUID> inactiveUserIds() {
        return userRepository.findIdsByStatusIn(List.of(UserStatus.SUSPENDED, UserStatus.DELETED));
    }

    // ------------------------------------------------------------------------------------------ for administrators

    /** One page of accounts for the administrator's list, newest first (only {@code page} and {@code size} of the pageable are used). */
    public PageResponse<AdminUserView> searchForAdmin(AdminUserCriteria criteria, Pageable pageable) {
        long total = adminRepository.count(criteria);
        List<UUID> ids = adminRepository.ids(criteria, pageable.getPageSize(), pageable.getOffset());
        Map<UUID, UserProfile> profiles = profileRepository.findAllById(ids).stream().collect(Collectors.toMap(UserProfile::getId, profile -> profile));
        Map<UUID, User> users = userRepository.findAllById(ids).stream().collect(Collectors.toMap(User::getId, user -> user));
        List<AdminUserView> rows = ids.stream().map(id -> mapper.toAdminView(users.get(id), profiles.get(id))).toList();   // the order of the query
        return PageResponse.from(new PageImpl<>(rows, pageable, total));
    }

    /**
     * One account, whatever its standing.
     *
     * @throws ResourceNotFoundException if there is no such account
     */
    public AdminUserView getForAdmin(UUID id) {
        User user = userRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("User", id));
        return toAdminView(user);
    }

    /** Names and addresses of the given accounts, whatever their standing, for an administrator's lists; unknown ids are left out. */
    public Map<UUID, AdminUserSummary> adminSummaries(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, UserProfile> profiles = profileRepository.findAllById(ids).stream().collect(Collectors.toMap(UserProfile::getId, profile -> profile));
        return userRepository.findAllById(ids).stream()
                .filter(user -> profiles.containsKey(user.getId()))
                .collect(Collectors.toMap(User::getId, user ->
                        new AdminUserSummary(user.getId(), profiles.get(user.getId()).getDisplayName(), user.getEmail(), user.getStatus())));
    }

    /**
     * Suspends an account: it can no longer sign in, its listings leave the public pages, and nothing can be sent to it. Ending the
     * sessions that are open and writing the audit record are the caller's job (they belong to other modules).
     *
     * @throws FieldValidationException  if no reason is given
     * @throws ResourceNotFoundException if there is no such account
     * @throws BusinessRuleException     if it is the administrator's own account, another administrator's, or a deleted account
     * @throws ConflictException         if it is suspended already
     */
    @Transactional
    public AdminUserView suspend(UUID actorId, UUID targetId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new FieldValidationException("reason", "Say why the account is suspended.");
        }
        if (actorId.equals(targetId)) {
            throw new BusinessRuleException("You cannot suspend your own account.");
        }
        User user = userRepository.findWithLockById(targetId).orElseThrow(() -> new ResourceNotFoundException("User", targetId));
        if (user.getRoles().stream().anyMatch(role -> Role.ADMIN.equals(role.getName()))) {
            throw new BusinessRuleException("An administrator's account cannot be suspended.");
        }
        if (user.getStatus() == UserStatus.DELETED) {
            throw new BusinessRuleException("A deleted account cannot be suspended.");
        }
        if (user.getStatus() == UserStatus.SUSPENDED) {
            throw new ConflictException("This account is already suspended.");
        }
        user.suspend(clock.instant(), reason.strip());
        userRepository.saveAndFlush(user);
        log.info("User {} suspended by administrator {}", targetId, actorId);
        return toAdminView(user);
    }

    /**
     * Lifts a suspension. The account can sign in again and its listings return to the public pages (the ones that were live).
     *
     * @throws ResourceNotFoundException if there is no such account
     * @throws BusinessRuleException     if the account was deleted
     * @throws ConflictException         if it is not suspended
     */
    @Transactional
    public AdminUserView reactivate(UUID actorId, UUID targetId) {
        User user = userRepository.findWithLockById(targetId).orElseThrow(() -> new ResourceNotFoundException("User", targetId));
        if (user.getStatus() == UserStatus.DELETED) {
            throw new BusinessRuleException("A deleted account cannot be reactivated.");
        }
        if (user.getStatus() != UserStatus.SUSPENDED) {
            throw new ConflictException("This account is not suspended.");
        }
        user.reactivate();
        userRepository.saveAndFlush(user);
        log.info("User {} reactivated by administrator {}", targetId, actorId);
        return toAdminView(user);
    }

    /**
     * Makes an active member an administrator. Takes effect in the person's token at their next renewal (at most 15 minutes), but the
     * administration area itself already lets them in, because it reads the role afresh ({@link #isAdministrator}).
     *
     * @throws ResourceNotFoundException if there is no such account
     * @throws BusinessRuleException     if the account is suspended or deleted
     * @throws ConflictException         if it is an administrator already
     */
    @Transactional
    public AdminUserView grantAdministrator(UUID actorId, UUID targetId) {
        User user = userRepository.findWithLockById(targetId).orElseThrow(() -> new ResourceNotFoundException("User", targetId));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessRuleException("Only an active account can become an administrator.");
        }
        if (user.hasRole(Role.ADMIN)) {
            throw new ConflictException("This account is an administrator already.");
        }
        user.grantRole(requireRole(Role.ADMIN));
        userRepository.saveAndFlush(user);
        log.info("User {} made an administrator by administrator {}", targetId, actorId);
        return toAdminView(user);
    }

    /**
     * Takes the administrator role from another administrator. Their next request to the administration area is refused at once.
     *
     * <p>You cannot remove your own role, so the last administrator can never be removed. Two administrators removing each other at the
     * same moment must not both succeed, so both accounts are locked, in the order of their ids, and the caller is checked again once
     * the lock is held: the second one finds that they are no longer an administrator.
     *
     * @throws BusinessRuleException     if it is the caller's own account
     * @throws ForbiddenException        if the caller lost the role while this request was waiting
     * @throws ResourceNotFoundException if there is no such account
     * @throws ConflictException         if the account is not an administrator
     */
    @Transactional
    public AdminUserView revokeAdministrator(UUID actorId, UUID targetId) {
        if (actorId.equals(targetId)) {
            throw new BusinessRuleException("You cannot remove your own administrator role. Ask another administrator to do it.");
        }
        UUID first = actorId.compareTo(targetId) < 0 ? actorId : targetId;
        UUID second = first.equals(actorId) ? targetId : actorId;
        Optional<User> lockedFirst = userRepository.findWithLockById(first);
        Optional<User> lockedSecond = userRepository.findWithLockById(second);
        Optional<User> actor = first.equals(actorId) ? lockedFirst : lockedSecond;
        Optional<User> target = first.equals(actorId) ? lockedSecond : lockedFirst;
        if (actor.isEmpty() || actor.get().getStatus() != UserStatus.ACTIVE || !actor.get().hasRole(Role.ADMIN)) {
            throw new ForbiddenException("You are no longer an administrator.");
        }
        User user = target.orElseThrow(() -> new ResourceNotFoundException("User", targetId));
        if (!user.hasRole(Role.ADMIN)) {
            throw new ConflictException("This account is not an administrator.");
        }
        user.revokeRole(Role.ADMIN);
        userRepository.saveAndFlush(user);
        log.info("Administrator role of user {} removed by administrator {}", targetId, actorId);
        return toAdminView(user);
    }

    /** Whether the account is active and holds the administrator role <em>now</em>, whatever its access token says. */
    public boolean isAdministrator(UUID userId) {
        return userRepository.existsActiveWithRole(userId, Role.ADMIN);
    }

    private AdminUserView toAdminView(User user) {
        UserProfile profile = profileRepository.findById(user.getId()).orElseThrow(() -> missingProfile(user.getId()));
        return mapper.toAdminView(user, profile);
    }

    private Role requireRole(String name) {
        return roleRepository.findByName(name)
                .orElseThrow(() -> new IllegalStateException(
                        "Role " + name + " does not exist; the Flyway seed migration V8 has not been applied."));
    }

    private static boolean isActive(User user) {
        return user.getStatus() == UserStatus.ACTIVE;
    }

    private static UnauthorizedException sessionEnded() {
        return new UnauthorizedException("Your session has expired. Please sign in again.");
    }

    private static IllegalStateException missingProfile(UUID userId) {
        return new IllegalStateException("User " + userId + " has no profile.");
    }

    private UserResponse toResponse(User user) {
        UserProfile profile = profileRepository.findById(user.getId()).orElseThrow(() -> missingProfile(user.getId()));
        return mapper.toResponse(user, profile);
    }
}
