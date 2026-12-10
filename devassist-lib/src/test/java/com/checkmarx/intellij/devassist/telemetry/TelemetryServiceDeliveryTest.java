package com.checkmarx.intellij.devassist.telemetry;

import com.checkmarx.ast.telemetry.TelemetryEvent;
import com.checkmarx.ast.wrapper.CxException;
import com.checkmarx.ast.wrapper.CxWrapper;
import com.checkmarx.intellij.common.wrapper.CxWrapperFactory;
import com.checkmarx.intellij.devassist.aiagents.AiAgent;
import com.checkmarx.intellij.devassist.model.ScanIssue;
import com.checkmarx.intellij.devassist.utils.ScanEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@DisplayName("TelemetryService delivery unit tests")
class TelemetryServiceDeliveryTest {

    private static final String UNKNOWN_FLAG_OUTPUT = "Error: unknown flag: --agent-version\n";

    @BeforeEach
    @AfterEach
    void resetLegacyFormat() {
        TelemetryService.resetLegacyFormat();
    }

    private static TelemetryEvent event() {
        return TelemetryEvent.builder().eventType("scan").subType("scantriggered").build();
    }

    @Test
    @DisplayName("deliver_cliAcceptsEvent_returnsTrueAndDoesNotUseLegacy")
    void deliver_cliAcceptsEvent() throws Exception {
        CxWrapper wrapper = mock(CxWrapper.class);
        TelemetryService.LegacySender legacy = mock(TelemetryService.LegacySender.class);

        try (MockedStatic<CxWrapperFactory> factory = mockStatic(CxWrapperFactory.class)) {
            factory.when(CxWrapperFactory::build).thenReturn(wrapper);

            assertTrue(TelemetryService.deliver(event(), legacy));

            verify(wrapper).telemetryAIEvent(any(TelemetryEvent.class));
            verifyNoInteractions(legacy);
            assertFalse(TelemetryService.isLegacyFormat());
        }
    }

    @Test
    @DisplayName("deliver_unknownFlag_resendsInLegacyFormatAndRemembersIt")
    void deliver_unknownFlag_resendsInLegacyFormat() throws Exception {
        CxWrapper wrapper = mock(CxWrapper.class);
        when(wrapper.telemetryAIEvent(any(TelemetryEvent.class))).thenThrow(new CxException(1, UNKNOWN_FLAG_OUTPUT));
        TelemetryService.LegacySender legacy = mock(TelemetryService.LegacySender.class);

        try (MockedStatic<CxWrapperFactory> factory = mockStatic(CxWrapperFactory.class)) {
            factory.when(CxWrapperFactory::build).thenReturn(wrapper);

            assertTrue(TelemetryService.deliver(event(), legacy));
            assertTrue(TelemetryService.isLegacyFormat());
            verify(legacy).send(wrapper);

            assertTrue(TelemetryService.deliver(event(), legacy));
            verify(wrapper, times(1)).telemetryAIEvent(any(TelemetryEvent.class));
            verify(legacy, times(2)).send(wrapper);
        }
    }

    @Test
    @DisplayName("deliver_unknownFlagAndNoLegacyFormat_returnsFalseWithoutStartingTheCliAgain")
    void deliver_unknownFlagAndNoLegacyFormat() throws Exception {
        CxWrapper wrapper = mock(CxWrapper.class);
        when(wrapper.telemetryAIEvent(any(TelemetryEvent.class))).thenThrow(new CxException(1, UNKNOWN_FLAG_OUTPUT));

        try (MockedStatic<CxWrapperFactory> factory = mockStatic(CxWrapperFactory.class)) {
            factory.when(CxWrapperFactory::build).thenReturn(wrapper);

            assertFalse(TelemetryService.deliver(event(), null));
            assertFalse(TelemetryService.deliver(event(), null));

            verify(wrapper, times(1)).telemetryAIEvent(any(TelemetryEvent.class));
            assertTrue(TelemetryService.isLegacyFormat());
        }
    }

    @Test
    @DisplayName("deliver_unknownNonAnalyticsFlag_returnsFalseAndKeepsNewFormat")
    void deliver_unknownNonAnalyticsFlag() throws Exception {
        CxWrapper wrapper = mock(CxWrapper.class);
        when(wrapper.telemetryAIEvent(any(TelemetryEvent.class)))
                .thenThrow(new CxException(1, "Error: unknown flag: --scan-types\n"));
        TelemetryService.LegacySender legacy = mock(TelemetryService.LegacySender.class);

        try (MockedStatic<CxWrapperFactory> factory = mockStatic(CxWrapperFactory.class)) {
            factory.when(CxWrapperFactory::build).thenReturn(wrapper);

            assertFalse(TelemetryService.deliver(event(), legacy));
            assertFalse(TelemetryService.deliver(event(), legacy));

            verify(wrapper, times(2)).telemetryAIEvent(any(TelemetryEvent.class));
            verifyNoInteractions(legacy);
            assertFalse(TelemetryService.isLegacyFormat());
        }
    }

    @Test
    @DisplayName("deliver_unknownFlagForEachAnalyticsFlag_switchesToLegacyFormat")
    void deliver_unknownFlagForEachAnalyticsFlag() throws Exception {
        for (String flag : TelemetryConstants.ANALYTICS_FLAGS) {
            TelemetryService.resetLegacyFormat();
            CxWrapper wrapper = mock(CxWrapper.class);
            when(wrapper.telemetryAIEvent(any(TelemetryEvent.class)))
                    .thenThrow(new CxException(1, "Error: unknown flag: " + flag + "\n"));

            try (MockedStatic<CxWrapperFactory> factory = mockStatic(CxWrapperFactory.class)) {
                factory.when(CxWrapperFactory::build).thenReturn(wrapper);

                TelemetryService.deliver(event(), null);

                assertTrue(TelemetryService.isLegacyFormat(), flag);
            }
        }
    }

    @Test
    @DisplayName("deliver_otherCliError_returnsFalseAndKeepsNewFormat")
    void deliver_otherCliError() throws Exception {
        CxWrapper wrapper = mock(CxWrapper.class);
        when(wrapper.telemetryAIEvent(any(TelemetryEvent.class))).thenThrow(new CxException(1, "Failed logging the data"));
        TelemetryService.LegacySender legacy = mock(TelemetryService.LegacySender.class);

        try (MockedStatic<CxWrapperFactory> factory = mockStatic(CxWrapperFactory.class)) {
            factory.when(CxWrapperFactory::build).thenReturn(wrapper);

            assertFalse(TelemetryService.deliver(event(), legacy));

            verifyNoInteractions(legacy);
            assertFalse(TelemetryService.isLegacyFormat());
        }
    }

    @Test
    @DisplayName("deliver_wrapperCannotBeBuilt_returnsFalseWithoutThrowing")
    void deliver_wrapperCannotBeBuilt() {
        try (MockedStatic<CxWrapperFactory> factory = mockStatic(CxWrapperFactory.class)) {
            factory.when(CxWrapperFactory::build).thenThrow(new RuntimeException("no credentials"));

            assertFalse(TelemetryService.deliver(event(), null));
        }
    }

    @Test
    @DisplayName("deliver_legacySenderFails_returnsFalseWithoutThrowing")
    void deliver_legacySenderFails() throws Exception {
        CxWrapper wrapper = mock(CxWrapper.class);
        when(wrapper.telemetryAIEvent(any(TelemetryEvent.class))).thenThrow(new CxException(1, UNKNOWN_FLAG_OUTPUT));
        TelemetryService.LegacySender legacy = w -> {
            throw new IllegalStateException("legacy failed");
        };

        try (MockedStatic<CxWrapperFactory> factory = mockStatic(CxWrapperFactory.class)) {
            factory.when(CxWrapperFactory::build).thenReturn(wrapper);

            assertFalse(TelemetryService.deliver(event(), legacy));
        }
    }

    @Test
    @DisplayName("getVulnerabilityId_perEngine")
    void getVulnerabilityId_perEngine() {
        ScanIssue oss = issue(ScanEngine.OSS, "lodash");
        oss.setPackageVersion("4.17.20");
        assertEquals("lodash", TelemetryService.getVulnerabilityId(oss));

        ScanIssue ossNoVersion = issue(ScanEngine.OSS, "lodash");
        assertEquals("lodash", TelemetryService.getVulnerabilityId(ossNoVersion));

        ScanIssue container = issue(ScanEngine.CONTAINERS, "nginx");
        container.setImageTag("1.25");
        assertEquals("nginx", TelemetryService.getVulnerabilityId(container));

        ScanIssue asca = issue(ScanEngine.ASCA, "Sql injection");
        asca.setRuleId(42);
        assertEquals("42", TelemetryService.getVulnerabilityId(asca));
        assertEquals("Sql injection", TelemetryService.getVulnerabilityId(issue(ScanEngine.ASCA, "Sql injection")));

        ScanIssue iac = issue(ScanEngine.IAC, "Open port");
        iac.setSimilarityId("sim-1");
        assertEquals("Open port", TelemetryService.getVulnerabilityId(iac));
        ScanIssue iacNoTitle = new ScanIssue();
        iacNoTitle.setScanEngine(ScanEngine.IAC);
        assertEquals("", TelemetryService.getVulnerabilityId(iacNoTitle));

        assertEquals("AWS key", TelemetryService.getVulnerabilityId(issue(ScanEngine.SECRETS, "AWS key")));
        assertEquals("", TelemetryService.getVulnerabilityId(new ScanIssue()));
    }

    @Test
    @DisplayName("getVulnerabilityId_sendsCveForOssAndContainers")
    void getVulnerabilityId_sendsCveForOssAndContainers() {
        ScanIssue oss = issue(ScanEngine.OSS, "log4j-core");
        oss.setPackageVersion("2.14.1");
        com.checkmarx.intellij.devassist.model.Vulnerability blank = new com.checkmarx.intellij.devassist.model.Vulnerability();
        blank.setCve(" ");
        com.checkmarx.intellij.devassist.model.Vulnerability cve = new com.checkmarx.intellij.devassist.model.Vulnerability();
        cve.setCve("CVE-2021-44228");
        oss.getVulnerabilities().add(blank);
        oss.getVulnerabilities().add(cve);
        assertEquals("CVE-2021-44228", TelemetryService.getVulnerabilityId(oss));

        ScanIssue container = issue(ScanEngine.CONTAINERS, "nginx");
        container.setImageTag("1.25");
        com.checkmarx.intellij.devassist.model.Vulnerability containerCve = new com.checkmarx.intellij.devassist.model.Vulnerability();
        containerCve.setCve("CVE-2023-0001");
        container.getVulnerabilities().add(containerCve);
        assertEquals("CVE-2023-0001", TelemetryService.getVulnerabilityId(container));

        ScanIssue noCve = issue(ScanEngine.OSS, "lodash");
        noCve.setPackageVersion("4.17.20");
        assertEquals("lodash", TelemetryService.getVulnerabilityId(noCve));
    }

    @Test
    @DisplayName("toAiProviderName_mapsAgents")
    void toAiProviderName_mapsAgents() {
        assertEquals("Copilot", TelemetryService.toAiProviderName(AiAgent.GITHUB_COPILOT));
        assertEquals("JetBrains AI Assistant", TelemetryService.toAiProviderName(AiAgent.JETBRAINS_AI_ASSISTANT));
        assertEquals("Copilot", TelemetryService.toAiProviderName(null));
    }

    private static ScanIssue issue(ScanEngine engine, String title) {
        ScanIssue issue = new ScanIssue();
        issue.setScanEngine(engine);
        issue.setTitle(title);
        return issue;
    }
}
