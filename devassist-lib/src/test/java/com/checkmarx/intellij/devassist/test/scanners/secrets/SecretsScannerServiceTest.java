package com.checkmarx.intellij.devassist.test.scanners.secrets;

import com.checkmarx.ast.secretsrealtime.SecretsRealtimeResults;
import com.checkmarx.ast.wrapper.CxWrapper;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.wrapper.CxWrapperFactory;
import com.checkmarx.intellij.devassist.common.ScanResult;
import com.checkmarx.intellij.devassist.ignore.IgnoreManager;
import com.checkmarx.intellij.devassist.scanners.secrets.SecretsScannerService;
import com.checkmarx.intellij.devassist.telemetry.TelemetryService;
import com.checkmarx.intellij.devassist.utils.DevAssistUtils;
import com.checkmarx.intellij.devassist.utils.ScanEngine;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class SecretsScannerServiceTest {

    private SecretsScannerService secretsScannerService;
    private PsiFile mockPsiFile;
    private CxWrapper mockWrapper;

    @BeforeEach
    void setUp() {
        secretsScannerService = new SecretsScannerService();
        mockPsiFile = mock(PsiFile.class);
        mockWrapper = mock(CxWrapper.class);
    }

    @Test
    @DisplayName("createConfig: returns non-null config with expected engine name")
    void testCreateConfig() {
        var config = SecretsScannerService.createConfig();
        assertNotNull(config, "ScannerConfig should not be null");
        assertEquals("SECRETS", config.getEngineName(), "Engine name must be SECRETS");
        assertNotNull(config.getConfigSection());
        assertNotNull(config.getActivateKey());
    }

    @Test
    @DisplayName("shouldScanFile: basic inclusion/exclusion behavior")
    void testShouldScanFile() {
        PsiFile psiFile = mock(PsiFile.class);
        // positive cases
        assertTrue(secretsScannerService.shouldScanFile("src/app.js",psiFile));
        assertTrue(secretsScannerService.shouldScanFile(".env",psiFile));
        assertTrue(secretsScannerService.shouldScanFile("Dockerfile",psiFile));

        // known exclusions
        assertFalse(secretsScannerService.shouldScanFile("project/node_modules/package.json",psiFile));
        assertFalse(secretsScannerService.shouldScanFile("project/.vscode/.checkmarxIgnored",psiFile));
    }

    @Test
    @DisplayName("scan: returns null for files that are not eligible (node_modules)")
    void testScan_FileNotEligible() {
        String filePath = "project/node_modules/test.js";
        when(mockPsiFile.getName()).thenReturn("test.js");

        var result = secretsScannerService.scan(mockPsiFile, filePath);
        assertNull(result, "scan should return null for paths excluded from scanning");
    }

    @Test
    @DisplayName("scan: integrates with wrapper and returns adaptor when wrapper returns results")
    void testScan_WithMockedWrapper() throws Exception {
        // Arrange - stable content and a mocked wrapper + results
        Project mockProject = mock(Project.class);
        when(mockPsiFile.getName()).thenReturn("test.js");
        when(mockPsiFile.getProject()).thenReturn(mockProject);

        try (MockedStatic<DevAssistUtils> devAssistUtilsStatic = mockStatic(DevAssistUtils.class);
             MockedStatic<CxWrapperFactory> wrapperFactoryStatic = mockStatic(CxWrapperFactory.class);
             MockedStatic<com.checkmarx.intellij.devassist.telemetry.TelemetryService> telemetryStatic = mockStatic(com.checkmarx.intellij.devassist.telemetry.TelemetryService.class);
             MockedConstruction<com.checkmarx.intellij.devassist.ignore.IgnoreManager> ignoreMgrConstruction = mockConstruction(com.checkmarx.intellij.devassist.ignore.IgnoreManager.class, (mock, context) -> {
                 when(mock.hasIgnoredEntries(any())).thenReturn(false);
             })) {

            devAssistUtilsStatic.when(() -> DevAssistUtils.getFileContent(mockPsiFile)).thenReturn("file contents");
            devAssistUtilsStatic.when(() -> DevAssistUtils.getIgnoreFilePath(any(Project.class))).thenReturn("");
            telemetryStatic.when(() -> com.checkmarx.intellij.devassist.telemetry.TelemetryService.logScanResults(any(ScanResult.class), any(ScanEngine.class), any())).then(invocation -> null);

            SecretsRealtimeResults mockResults = mock(SecretsRealtimeResults.class);
            when(mockResults.getSecrets()).thenReturn(List.of());

            wrapperFactoryStatic.when(CxWrapperFactory::build).thenReturn(mockWrapper);
            when(mockWrapper.secretsRealtimeScan(anyString(), anyString(), any())).thenReturn(mockResults);

            // Act
            ScanResult<SecretsRealtimeResults> result = secretsScannerService.scan(mockPsiFile, "test.js");

            // Assert
            assertNotNull(result, "Scan should return an adaptor/wrapper result when underlying wrapper returns a non-null object");
        }
    }

    @Test
    @DisplayName("getTempSubFolderPath: builds a path containing the file base name and 'secrets' dir")
    void testGetTempSubFolderPath() throws Exception {
        when(mockPsiFile.getName()).thenReturn("test.js");

        var method = SecretsScannerService.class.getDeclaredMethod("getTempSubFolderPath", PsiFile.class);
        method.setAccessible(true);

        Path result = (Path) method.invoke(secretsScannerService, mockPsiFile);
        assertNotNull(result);
        String asString = result.toString();
        assertTrue(asString.contains("test.js"), "temp path should contain original file name");
        assertTrue(asString.toLowerCase().contains("secrets") || asString.contains("secrets"), "temp path should be under secrets directory name");
    }

    @Test
    @DisplayName("scan: handles empty content gracefully (does not throw)")
    void testScan_EmptyContentHandled() {
        when(mockPsiFile.getName()).thenReturn("test.js");

        try (MockedStatic<DevAssistUtils> devAssistUtilsStatic = mockStatic(DevAssistUtils.class)) {

            devAssistUtilsStatic.when(() -> DevAssistUtils.getFileContent(mockPsiFile)).thenReturn("");

            assertDoesNotThrow(() -> {
                var result = secretsScannerService.scan(mockPsiFile, "test.js");
                assertNull(result, "scan should return null when file content is empty");
            });
        }
    }

    @Test
    @DisplayName("shouldScanFile: manifest file path excluded from scanning")
    void testShouldScanFile_manifestFileExcluded() {
        PsiFile psiFile = mock(PsiFile.class);
        // pom.xml with directory prefix matches glob **/pom.xml
        assertFalse(secretsScannerService.shouldScanFile("project/pom.xml", psiFile),
                "pom.xml should be excluded from secrets scanning");
    }

    @Test
    @DisplayName("shouldScanFile: checkmarxIgnoredTempList file excluded")
    void testShouldScanFile_checkmarxIgnoredTempListExcluded() {
        PsiFile psiFile = mock(PsiFile.class);
        assertFalse(secretsScannerService.shouldScanFile(
                "/project/.vscode/.checkmarxIgnoredTempList", psiFile));
    }

    @Test
    @DisplayName("scan: CxException returns null gracefully")
    void testScan_CxExceptionReturnsNull() {
        Project mockProject = mock(Project.class);
        when(mockPsiFile.getName()).thenReturn("secret.js");
        when(mockPsiFile.getProject()).thenReturn(mockProject);

        try (MockedStatic<DevAssistUtils> devAssistUtilsStatic = mockStatic(DevAssistUtils.class);
             MockedStatic<CxWrapperFactory> wrapperFactoryStatic = mockStatic(CxWrapperFactory.class);
             MockedStatic<com.checkmarx.intellij.devassist.telemetry.TelemetryService> telemetry =
                     mockStatic(com.checkmarx.intellij.devassist.telemetry.TelemetryService.class)) {

            devAssistUtilsStatic.when(() -> DevAssistUtils.getFileContent(mockPsiFile)).thenReturn("content");
            devAssistUtilsStatic.when(() -> DevAssistUtils.getIgnoreFilePath(any(Project.class))).thenReturn("");

            wrapperFactoryStatic.when(CxWrapperFactory::build).thenReturn(mockWrapper);
            try {
                when(mockWrapper.secretsRealtimeScan(anyString(), anyString(), any()))
                        .thenThrow(new com.checkmarx.ast.wrapper.CxException(1, "scan failed"));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }

            ScanResult<?> result = secretsScannerService.scan(mockPsiFile, "secret.js");
            assertNull(result);
            telemetry.verify(() -> com.checkmarx.intellij.devassist.telemetry.TelemetryService.logScanFailure(
                    eq(ScanEngine.SECRETS), eq("secret.js"), any(Throwable.class)));
        }
    }

    @Test
    @DisplayName("scan: IOException returns null gracefully")
    void testScan_IOExceptionReturnsNull() {
        Project mockProject = mock(Project.class);
        when(mockPsiFile.getName()).thenReturn("secret.js");
        when(mockPsiFile.getProject()).thenReturn(mockProject);

        try (MockedStatic<DevAssistUtils> devAssistUtilsStatic = mockStatic(DevAssistUtils.class);
             MockedStatic<CxWrapperFactory> wrapperFactoryStatic = mockStatic(CxWrapperFactory.class)) {

            devAssistUtilsStatic.when(() -> DevAssistUtils.getFileContent(mockPsiFile)).thenReturn("content");
            devAssistUtilsStatic.when(() -> DevAssistUtils.getIgnoreFilePath(any(Project.class))).thenReturn("");

            wrapperFactoryStatic.when(CxWrapperFactory::build).thenReturn(mockWrapper);
            try {
                when(mockWrapper.secretsRealtimeScan(anyString(), anyString(), any()))
                        .thenThrow(new IOException("io error"));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }

            ScanResult<?> result = secretsScannerService.scan(mockPsiFile, "secret.js");
            assertNull(result);
        }
    }

    @Test
    @DisplayName("createConfig: all fields are populated")
    void testCreateConfig_allFieldsPopulated() {
        var config = SecretsScannerService.createConfig();
        assertNotNull(config.getDisabledMessage());
        assertNotNull(config.getEnabledMessage());
        assertNotNull(config.getConfigSection());
        assertEquals("SECRETS", config.getEngineName());
    }

    @Test
    @DisplayName("generateFileHash: returns non-null hex string")
    void testGenerateFileHash_returnsHex() throws Exception {
        var method = SecretsScannerService.class.getDeclaredMethod("generateFileHash", String.class);
        method.setAccessible(true);
        String hash = (String) method.invoke(secretsScannerService, "src/app.js");
        assertNotNull(hash);
        assertFalse(hash.isEmpty());
    }

    @Test
    @DisplayName("toSafeTempFileName: returns baseName + hash + .tmp")
    void testToSafeTempFileName_format() throws Exception {
        var method = SecretsScannerService.class.getDeclaredMethod("toSafeTempFileName", String.class);
        method.setAccessible(true);
        String result = (String) method.invoke(secretsScannerService, "src/app.js");
        assertNotNull(result);
        assertTrue(result.startsWith("app.js-"));
        assertTrue(result.endsWith(".tmp"));
    }

    private static final String IGNORE_FILE = "/project/.idea/.checkmarxIgnoredTempList";

    private CxWrapper scanWithSeverityThreshold(String persistedThreshold, boolean hasIgnoredEntries) throws Exception {
        when(mockPsiFile.getName()).thenReturn("test.js");
        when(mockPsiFile.getProject()).thenReturn(mock(Project.class));
        try (MockedStatic<DevAssistUtils> utils = mockStatic(DevAssistUtils.class);
             MockedStatic<GlobalSettingsState> settings = mockStatic(GlobalSettingsState.class);
             MockedStatic<CxWrapperFactory> factory = mockStatic(CxWrapperFactory.class);
             MockedStatic<TelemetryService> telemetry = mockStatic(TelemetryService.class);
             MockedConstruction<IgnoreManager> ignoreMgr = mockConstruction(IgnoreManager.class,
                     (mock, context) -> when(mock.hasIgnoredEntries(any())).thenReturn(hasIgnoredEntries))) {
            utils.when(() -> DevAssistUtils.getFileContent(mockPsiFile)).thenReturn("file contents");
            utils.when(() -> DevAssistUtils.getIgnoreFilePath(any(Project.class))).thenReturn(IGNORE_FILE);
            utils.when(DevAssistUtils::getSeverityThreshold).thenCallRealMethod();
            GlobalSettingsState state = mock(GlobalSettingsState.class);
            when(state.getDevAssistSeverityThreshold()).thenReturn(persistedThreshold);
            settings.when(GlobalSettingsState::getInstance).thenReturn(state);
            SecretsRealtimeResults results = mock(SecretsRealtimeResults.class);
            when(results.getSecrets()).thenReturn(List.of());
            when(mockWrapper.secretsRealtimeScan(anyString(), anyString(), any())).thenReturn(results);
            factory.when(CxWrapperFactory::build).thenReturn(mockWrapper);

            assertNotNull(secretsScannerService.scan(mockPsiFile, "test.js"));
        }
        return mockWrapper;
    }

    @Test
    @DisplayName("scan: passes the configured severity threshold in lowercase")
    void testScan_passesConfiguredSeverityThreshold() throws Exception {
        CxWrapper wrapper = scanWithSeverityThreshold("LOW", false);
        verify(wrapper).secretsRealtimeScan(anyString(), eq(IGNORE_FILE), eq("low"));
    }

    @Test
    @DisplayName("scan: passes high when the severity threshold setting holds an unknown value")
    void testScan_passesHighWhenSeverityThresholdInvalid() throws Exception {
        CxWrapper wrapper = scanWithSeverityThreshold("critical,high", false);
        verify(wrapper).secretsRealtimeScan(anyString(), eq(IGNORE_FILE), eq("high"));
    }

    @Test
    @DisplayName("scan: full scan for ignored entries runs without the severity threshold")
    void testScan_fullScanRunsWithoutSeverityThreshold() throws Exception {
        CxWrapper wrapper = scanWithSeverityThreshold("MEDIUM", true);
        verify(wrapper).secretsRealtimeScan(anyString(), eq(IGNORE_FILE), eq("medium"));
        verify(wrapper).secretsRealtimeScan(anyString(), eq(""));
        verify(wrapper, never()).secretsRealtimeScan(anyString(), eq(""), any());
    }
}
