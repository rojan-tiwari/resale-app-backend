package com.resalemarket.account;

import com.resalemarket.auth.PasswordResetTokens;
import com.resalemarket.auth.RefreshTokenService;
import com.resalemarket.auth.twostep.TwoStepService;
import com.resalemarket.favorite.FavoriteService;
import com.resalemarket.listing.ListingImageService;
import com.resalemarket.listing.ListingService;
import com.resalemarket.notification.NotificationService;
import com.resalemarket.user.UserService;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Closes an account at its owner's request. One transaction: either everything below happens, or the account is exactly as it was. */
@Service
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);

    private final TwoStepService twoStep;
    private final UserService userService;
    private final RefreshTokenService refreshTokens;
    private final PasswordResetTokens passwordResetTokens;
    private final FavoriteService favorites;
    private final NotificationService notifications;
    private final ListingService listings;
    private final ListingImageService listingImages;
    private final PasswordEncoder passwordEncoder;

    public AccountService(
            TwoStepService twoStep,
            UserService userService,
            RefreshTokenService refreshTokens,
            PasswordResetTokens passwordResetTokens,
            FavoriteService favorites,
            NotificationService notifications,
            ListingService listings,
            ListingImageService listingImages,
            PasswordEncoder passwordEncoder) {
        this.twoStep = twoStep;
        this.userService = userService;
        this.refreshTokens = refreshTokens;
        this.passwordResetTokens = passwordResetTokens;
        this.favorites = favorites;
        this.notifications = notifications;
        this.listings = listings;
        this.listingImages = listingImages;
        this.passwordEncoder = passwordEncoder;
    }

    /**
     * Deletes the account. Needs the password and, with two-step sign-in, a current code. Afterwards nobody can sign in with it, its sessions and
     * links are gone, its ads are archived with their photos and descriptions removed, what it saved and was notified about is gone, and the
     * e-mail address is free for a new account. An administrator must have their role removed by another administrator first.
     *
     * @throws com.resalemarket.common.exception.FieldValidationException if the password or the code is wrong
     * @throws com.resalemarket.common.exception.BusinessRuleException    if the account is an administrator's
     */
    @Transactional
    public void delete(UUID userId, String currentPassword, String code) {
        twoStep.requireIdentity(userId, currentPassword, code);
        // The account goes first: that is where "an administrator cannot delete itself" is decided, before anything else is touched.
        userService.close(userId, passwordEncoder.encode(UUID.randomUUID() + UUID.randomUUID().toString()));
        refreshTokens.deleteAll(userId);
        passwordResetTokens.deleteAll(userId);
        twoStep.reset(userId);
        favorites.removeAll(userId);
        notifications.deleteAll(userId);
        int photos = listingImages.eraseAllPhotosOf(userId);
        int ads = listings.archiveAndBlankAllOf(userId);
        log.info("User {} deleted their account ({} ad(s) archived, {} photo(s) removed)", userId, ads, photos);
    }
}
