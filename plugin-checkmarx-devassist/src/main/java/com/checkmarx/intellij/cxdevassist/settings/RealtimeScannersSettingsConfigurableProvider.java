package com.checkmarx.intellij.cxdevassist.settings;

import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ConfigurableProvider;

/**
 * Provides the Realtime Scanners settings page before sign-in, and after sign-in with a One Assist or Dev Assist license.
 */
public class RealtimeScannersSettingsConfigurableProvider extends ConfigurableProvider {

    @Override
    public boolean canCreateConfigurable() {
        return isAvailable(GlobalSettingsState.getInstance());
    }

    /** Whether the Realtime Scanners page (and the parent page's link to it) is offered. */
    public static boolean isAvailable(GlobalSettingsState state) {
        return !state.isAuthenticated()
                || state.isOneAssistLicenseEnabled() || state.isDevAssistLicenseEnabled();
    }

    @Override
    public Configurable createConfigurable() {
        return new RealtimeScannersSettingsConfigurable();
    }
}
