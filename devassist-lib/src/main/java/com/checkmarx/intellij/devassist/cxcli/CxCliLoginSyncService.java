package com.checkmarx.intellij.devassist.cxcli;

import com.checkmarx.ast.wrapper.CxThinWrapper;
import com.checkmarx.intellij.common.settings.GlobalSettingsSensitiveState;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.settings.SettingsListener;
import com.checkmarx.intellij.common.utils.Utils;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.Nullable;
import org.slf4j.helpers.NOPLogger;

/**
 * Gives the cx CLI the same Checkmarx One login as the plugin, so cx-devassist (Claude Code, Codex) sees it, as the
 * VS Code extension does.
 * <ul>
 *   <li>Sign-in succeeds: {@link #shareAsync(String, boolean)} with the credential just entered or issued.</li>
 *   <li>IDE start and settings Apply: {@link #syncAsync()} from the stored credential.</li>
 *   <li>Logout: {@link #logoutAsync()} runs {@code cx auth logout}, which removes the stored cx_apikey.</li>
 * </ul>
 * Sharing writes {@code cx configure set --prop-name cx_apikey} (and, for OAuth, the base URI and tenant). It
 * is skipped when the credential was already shared in this session and the cx CLI still has a working
 * login. The credential is never logged: the cx CLI echoes what it sets, so only error class names are logged.
 */
@Service(Service.Level.APP)
public final class CxCliLoginSyncService implements Disposable {

    private static final Logger LOGGER = Utils.getLogger(CxCliLoginSyncService.class);

    private static final String PROP_API_KEY = "cx_apikey";
    private static final String PROP_BASE_URI = "cx_base_uri";
    private static final String PROP_BASE_AUTH_URI = "cx_base_auth_uri";
    private static final String PROP_TENANT = "cx_tenant";

    /** The credential last shared in this session; null before the first share. Guarded by {@code this}. */
    private String lastSharedCredential;

    public static CxCliLoginSyncService getInstance() {
        return ApplicationManager.getApplication().getService(CxCliLoginSyncService.class);
    }

    public CxCliLoginSyncService() {
        ApplicationManager.getApplication().getMessageBus()
                .connect(this)
                .subscribe(SettingsListener.SETTINGS_APPLIED, this::syncAsync);
    }

    /** Syncs from the stored credential on a pooled thread (IDE start, settings Apply). */
    public void syncAsync() {
        Application application = ApplicationManager.getApplication();
        if (application == null) {
            sync();
            return;
        }
        application.executeOnPooledThread(this::sync);
    }

    /**
     * Shares a login that has just succeeded, with the credential the sign-in used. Needed because the stored
     * API key is only written on Apply, so at sign-in time the stored value may still be missing or old.
     * Runs on a pooled thread; never throws.
     */
    public void shareAsync(@Nullable String credential, boolean apiKeyLogin) {
        if (credential == null || credential.isBlank()) {
            return;
        }
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                shareIfNeeded(credential, apiKeyLogin, GlobalSettingsState.getInstance());
            } catch (Exception e) {
                LOGGER.warn("Could not share the Checkmarx login with the cx CLI: " + e.getClass().getSimpleName());
            }
        });
    }

    /**
     * Signs the cx CLI out when the user logs out, as the VS Code extension does with {@code cx auth logout}.
     * It does not set an empty key. Runs on a pooled thread; never throws.
     */
    public void logoutAsync() {
        ApplicationManager.getApplication().executeOnPooledThread(this::logout);
    }

    /** Shares the stored credential when needed. Never throws. */
    public void sync() {
        try {
            GlobalSettingsState state = GlobalSettingsState.getInstance();
            if (!state.isAuthenticated()) {
                return;
            }
            String credential = credentialOf(state, GlobalSettingsSensitiveState.getInstance());
            if (credential == null) {
                return;
            }
            shareIfNeeded(credential, state.isApiKeyEnabled(), state);
        } catch (Exception e) {
            LOGGER.warn("Could not share the Checkmarx login with the cx CLI: " + e.getClass().getSimpleName());
        }
    }

    private void shareIfNeeded(String credential, boolean apiKeyLogin, GlobalSettingsState state) throws Exception {
        synchronized (this) {
            // Only a credential that changed since this session's last share counts as new. At IDE start
            // nothing was shared yet, so the cx CLI's own login decides, as in VS Code's startup sync.
            boolean newCredential = lastSharedCredential != null && !credential.equals(lastSharedCredential);
            CxThinWrapper cx = newWrapper();
            if (!newCredential && isCliSignedIn(cx)) {
                return; // already shared, and the cx CLI still has a working login
            }
            if (!apiKeyLogin) {
                // OAuth: the cx CLI also needs the server and tenant the refresh token belongs to
                setProperty(cx, PROP_BASE_URI, state.getBaseUrl());
                setProperty(cx, PROP_BASE_AUTH_URI, state.getBaseUrl());
                setProperty(cx, PROP_TENANT, state.getTenant());
            }
            setProperty(cx, PROP_API_KEY, credential);
            lastSharedCredential = credential;
            LOGGER.info("Shared the Checkmarx login with the cx CLI");
        }
    }

    private void logout() {
        try {
            synchronized (this) {
                newWrapper().run("auth logout");
                lastSharedCredential = null;
            }
            LOGGER.info("Signed the cx CLI out with the Checkmarx login");
        } catch (Exception e) {
            LOGGER.warn("Could not sign the cx CLI out: " + e.getClass().getSimpleName());
        }
    }

    /** The API key, or the stored refresh token for OAuth; null when there is none. */
    static @Nullable String credentialOf(GlobalSettingsState state, GlobalSettingsSensitiveState sensitive) {
        String credential = state.isApiKeyEnabled() ? sensitive.getApiKey() : sensitive.getRefreshToken();
        return credential == null || credential.isBlank() ? null : credential;
    }

    private static void setProperty(CxThinWrapper cx, String name, String value) throws Exception {
        cx.run("configure set --prop-name " + name + " --prop-value " + value);
    }

    /** True when {@code cx auth validate} succeeds, i.e. the cx CLI already has a working login. */
    private static boolean isCliSignedIn(CxThinWrapper cx) {
        try {
            cx.run("auth validate");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * A wrapper that logs nothing: the wrapper would otherwise log the command line, which carries the
     * credential. Our own warnings above still say what failed.
     */
    private static CxThinWrapper newWrapper() throws Exception {
        return new CxThinWrapper(NOPLogger.NOP_LOGGER);
    }

    @Override
    public void dispose() {
        // Nothing to release: the message bus connection is disposed with this service
    }
}
