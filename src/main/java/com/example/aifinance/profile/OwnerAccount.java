package com.example.aifinance.profile;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * This is a single-owner application. The owner is configured by FINAI_OWNER_USERNAME and
 * created on first start.
 *
 * <p>Why not read the user from the SecurityContext? Spring AI may run tool calls on a different
 * thread from the HTTP request, where the SecurityContext is empty. Resolving the single owner
 * from configuration is simpler and cannot leak another user's data, because there is no other user.
 * Revisit this if you ever add a second login.
 */
@Component
public class OwnerAccount {

    private final AppUserRepository users;
    private final String username;
    private volatile Long ownerId;

    public OwnerAccount(AppUserRepository users, @Value("${finai.owner.username}") String username) {
        this.users = users;
        this.username = username;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void ensureOwnerExists() {
        AppUser user = users.findByUsername(username).orElseGet(() -> users.save(new AppUser(username)));
        ownerId = user.getId();
    }

    public Long id() {
        if (ownerId == null) {
            ensureOwnerExists();
        }
        return ownerId;
    }
}
