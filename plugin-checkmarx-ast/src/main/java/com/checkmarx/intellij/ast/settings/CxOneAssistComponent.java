package com.checkmarx.intellij.ast.settings;

import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.devassist.ui.settings.AssistPageTexts;
import com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent;
import com.checkmarx.intellij.devassist.utils.DevAssistConstants;

/**
 * The Checkmarx One plugin's CxOne Assist settings page: the shared {@link AssistSettingsComponent}
 * with this plugin's scanner titles and popup title.
 */
public class CxOneAssistComponent extends AssistSettingsComponent {

    public CxOneAssistComponent() {
        super(AssistPageTexts.of(Resource.ASCA_DESCRIPTION, Resource.OSS_REALTIME_TITLE,
                Resource.SECRETS_REALTIME_TITLE, Resource.CONTAINERS_REALTIME_TITLE,
                Resource.IAC_REALTIME_TITLE, Resource.IAC_REALTIME_SCANNER_PREFIX));
    }

    @Override
    protected String popupTitle() {
        return DevAssistConstants.CX_AGENT_NAME;
    }
}
