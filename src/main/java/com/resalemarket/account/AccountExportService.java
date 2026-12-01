package com.resalemarket.account;

import com.resalemarket.auth.twostep.TwoStepService;
import com.resalemarket.user.UserService;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Puts everything held about one person into one document they can keep. */
@Service
public class AccountExportService {

    private static final List<String> NOTES = List.of(
            "This file holds what ResaleMarket keeps about your account.",
            "Messages are limited to the ones you sent; the other person's words and details are theirs. The other person in a conversation is not named.",
            "Photos are not in this file: they are listed with their size and place on each ad. Ask the contact address of the terms page if you need the images.",
            "Secrets are never included: not your password, not the key of your authenticator app, not the tokens of your sessions.");

    private final AccountExportRepository repository;
    private final TwoStepService twoStep;
    private final UserService userService;
    private final Clock clock;

    public AccountExportService(AccountExportRepository repository, TwoStepService twoStep, UserService userService, Clock clock) {
        this.repository = repository;
        this.twoStep = twoStep;
        this.userService = userService;
        this.clock = clock;
    }

    /**
     * @throws com.resalemarket.common.exception.UnauthorizedException if the account was suspended or deleted after the access token was issued
     */
    @Transactional(readOnly = true)
    public Map<String, Object> export(UUID userId) {
        userService.requireActive(userId);
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("generatedAt", clock.instant().toString());
        document.put("notes", NOTES);
        document.put("account", repository.account(userId));
        TwoStepService.Status status = twoStep.status(userId);
        document.put("twoStepSignIn", Map.of("enabled", status.enabled(), "recoveryCodesLeft", status.recoveryCodesLeft()));
        document.put("ads", repository.listings(userId));
        document.put("adPhotos", repository.listingPhotos(userId));
        document.put("savedAds", repository.favourites(userId));
        document.put("conversations", repository.conversations(userId));
        document.put("messagesYouSent", repository.messagesSent(userId));
        document.put("notifications", repository.notifications(userId));
        document.put("reportsYouFiled", repository.reportsFiled(userId));
        document.put("signIns", repository.sessions(userId));
        return document;
    }
}
