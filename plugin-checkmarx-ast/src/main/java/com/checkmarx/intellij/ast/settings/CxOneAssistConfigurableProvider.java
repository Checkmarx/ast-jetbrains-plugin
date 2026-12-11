package com.checkmarx.intellij.ast.settings;

import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ConfigurableProvider;

/**
 * Provides the CxOne Assist settings page before sign-in, and after sign-in with a One Assist or Dev Assist license.
 */
public class CxOneAssistConfigurableProvider extends ConfigurableProvider {

    @Override
    public boolean canCreateConfigurable() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        return isAvailable(state);
    }

    /** Whether the CxOne Assist page (and the parent page's link to it) is offered. */
    public static boolean isAvailable(GlobalSettingsState state) {
        return !state.isAuthenticated()
                || state.isOneAssistLicenseEnabled() || state.isDevAssistLicenseEnabled();
    }

    @Override
    public Configurable createConfigurable() {
        return new CxOneAssistConfigurable();
    }
}
