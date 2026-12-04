package com.checkmarx.intellij.cxdevassist.settings;

import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.cxdevassist.utils.CxDevAssistConstants;
import com.checkmarx.intellij.devassist.ui.settings.AssistPageTexts;
import com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent;

/**
 * The Developer Assist plugin's realtime scanners settings page: the shared
 * {@link AssistSettingsComponent} with this plugin's scanner titles and popup title.
 */
public class RealtimeScannersSettingsComponent extends AssistSettingsComponent {

    public RealtimeScannersSettingsComponent() {
        super(AssistPageTexts.of(Resource.DEVASSIST_PLUGIN_REALTIME_SCANNERS_ASCA_TITLE,
                Resource.DEVASSIST_PLUGIN_REALTIME_SCANNERS_OSS_TITLE,
                Resource.DEVASSIST_PLUGIN_REALTIME_SCANNERS_SECRETS_TITLE,
                Resource.DEVASSIST_PLUGIN_REALTIME_SCANNERS_CONTAINERS_TITLE,
                Resource.DEVASSIST_PLUGIN_REALTIME_SCANNERS_IAC_TITLE,
                Resource.DEVASSIST_PLUGIN_REALTIME_SCANNERS_IAC_PREFIX));
    }

    @Override
    protected String popupTitle() {
        return CxDevAssistConstants.CXONE_ASSIST_PLUGIN_NAME;
    }
}
