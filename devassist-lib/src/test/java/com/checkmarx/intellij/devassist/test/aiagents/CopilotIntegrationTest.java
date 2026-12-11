package com.checkmarx.intellij.devassist.test.aiagents;

import com.checkmarx.intellij.devassist.aiagents.ChatIntegrationResult;
import com.intellij.ide.DataManager;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.actionSystem.EditorActionHandler;
import javax.swing.text.JTextComponent;
import com.checkmarx.intellij.devassist.aiagents.copilot.CopilotIntegration;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.impl.ActionButton;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Computable;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentManager;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.*;
import org.mockito.MockedStatic;

import javax.swing.AbstractButton;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.Component;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CopilotIntegrationTest {

    static MockedStatic<ApplicationManager> appManagerMock;
    static MockedStatic<CopyPasteManager> copyPasteManagerMock;
    static Application mockApp;
    static CopyPasteManager mockCpm;

    @BeforeAll
    static void setupStaticMocks() {
        mockApp = mock(Application.class, RETURNS_DEEP_STUBS);
        appManagerMock = mockStatic(ApplicationManager.class, CALLS_REAL_METHODS);
        appManagerMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

        mockCpm = mock(CopyPasteManager.class);
        copyPasteManagerMock = mockStatic(CopyPasteManager.class, CALLS_REAL_METHODS);
        copyPasteManagerMock.when(CopyPasteManager::getInstance).thenReturn(mockCpm);
    }

    @AfterAll
    static void tearDownStaticMocks() {
        if (appManagerMock != null) appManagerMock.close();
        if (copyPasteManagerMock != null) copyPasteManagerMock.close();
    }

    @BeforeEach
    void resetCpmStub() {
        // Reset any per-test stubs on the shared mock so earlier tests don't pollute later ones
        doNothing().when(mockCpm).setContents(any());
    }

    @Test
    void testIsCopilotAvailable_nullProject_noActions_returnsFalse() {
        try (MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {
            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            when(mockActionManager.getAction(anyString())).thenReturn(null);

            assertFalse(CopilotIntegration.isCopilotAvailable(null));
        }
    }

    @Test
    void testIsCopilotAvailable_nullProject_withMatchingAction_returnsTrue() {
        try (MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {
            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            AnAction mockAction = mock(AnAction.class);
            when(mockActionManager.getAction("copilot.chat.show")).thenReturn(mockAction);

            assertTrue(CopilotIntegration.isCopilotAvailable(null));
        }
    }

    @Test
    void testIsCopilotAvailable_withProject_toolWindowFound_returnsTrue() {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class)) {
            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            ToolWindow mockToolWindow = mock(ToolWindow.class);
            when(mockTwm.getToolWindow("GitHub Copilot Chat")).thenReturn(mockToolWindow);

            assertTrue(CopilotIntegration.isCopilotAvailable(mockProject));
        }
    }

    @Test
    void testIsCopilotAvailable_withProject_noToolWindowNoAction_returnsFalse() {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class);
             MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {

            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            when(mockTwm.getToolWindow(anyString())).thenReturn(null);

            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            when(mockActionManager.getAction(anyString())).thenReturn(null);

            assertFalse(CopilotIntegration.isCopilotAvailable(mockProject));
        }
    }

    @Test
    void testOpenCopilotWithPromptDetailed_copilotNotAvailable_returnsNotAvailableResult() {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class);
             MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {

            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            when(mockTwm.getToolWindow(anyString())).thenReturn(null);

            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            when(mockActionManager.getAction(anyString())).thenReturn(null);

            ChatIntegrationResult result =
                    CopilotIntegration.openCopilotWithPromptDetailed("fix this", mockProject, null);

            assertFalse(result.isSuccess());
            assertNotNull(result.getMessage());
        }
    }

    @Test
    void testOpenCopilotWithPrompt_returnsFalse_whenCopilotNotAvailable() {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class);
             MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {

            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            when(mockTwm.getToolWindow(anyString())).thenReturn(null);

            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            when(mockActionManager.getAction(anyString())).thenReturn(null);

            assertFalse(CopilotIntegration.openCopilotWithPrompt("fix this", mockProject));
        }
    }

    @Test
    void testOpenCopilotWithPromptDetailed_copilotAvailable_returnsPartialSuccess() {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class);
             MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {

            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            when(mockTwm.getToolWindow(anyString())).thenReturn(null);

            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            AnAction mockAction = mock(AnAction.class);
            when(mockActionManager.getAction("copilot.chat.show")).thenReturn(mockAction);

            doAnswer(inv -> inv.getArgument(0, Computable.class).compute())
                    .when(mockApp).runReadAction(any(Computable.class));
            doNothing().when(mockApp).invokeLater(any(Runnable.class));

            ChatIntegrationResult result =
                    CopilotIntegration.openCopilotWithPromptDetailed("fix this", mockProject, null);

            assertTrue(result.isSuccess());

        }
    }

    @Test
    void testIntegrationResult_isSuccess_copilotNotAvailable_returnsFalse() {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class);
             MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {

            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            when(mockTwm.getToolWindow(anyString())).thenReturn(null);

            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            when(mockActionManager.getAction(anyString())).thenReturn(null);

            ChatIntegrationResult result =
                    CopilotIntegration.openCopilotWithPromptDetailed("prompt", mockProject, null);

            assertFalse(result.isSuccess());
        }
    }

    @Test
    void openCopilotWithPromptDetailed_copilotAvailable_butChatOpenFails_returnsCopilotNotAvailable() {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class);
             MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {

            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            when(mockTwm.getToolWindow(anyString())).thenReturn(null);

            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            AnAction mockAction = mock(AnAction.class);
            when(mockActionManager.getAction("copilot.chat.show")).thenReturn(mockAction);

            // runReadAction returns false — Copilot available but chat window could not be opened
            doReturn(false).when(mockApp).runReadAction(any(Computable.class));

            ChatIntegrationResult result =
                    CopilotIntegration.openCopilotWithPromptDetailed("fix this", mockProject, null);

            assertFalse(result.isSuccess());
            assertNotNull(result.getMessage());
        }
    }

    @Test
    void openCopilotWithPromptDetailed_withCallback_callbackInvokedWhenCopilotUnavailable() {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class);
             MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {

            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            when(mockTwm.getToolWindow(anyString())).thenReturn(null);

            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            when(mockActionManager.getAction(anyString())).thenReturn(null);

            // Execute invokeLater lambda so the callback fires
            doAnswer(inv -> {
                inv.getArgument(0, Runnable.class).run();
                return null;
            }).when(mockApp).invokeLater(any(Runnable.class));

            List<ChatIntegrationResult> captured = new ArrayList<>();
            Consumer<ChatIntegrationResult> callback = captured::add;

            ChatIntegrationResult result =
                    CopilotIntegration.openCopilotWithPromptDetailed("fix this", mockProject, callback);


            assertFalse(captured.isEmpty());
            assertFalse(captured.get(0).isSuccess());
            assertNotNull(captured.get(0).getMessage());
        }
    }

    @Test
    void isCopilotAvailable_nullProject_noMatchingActions_returnsFalse() {
        try (MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {
            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            // None of the known action IDs match
            when(mockActionManager.getAction(anyString())).thenReturn(null);

            assertFalse(CopilotIntegration.isCopilotAvailable(null));
        }
    }

    @Test
    void isCopilotAvailable_nullProject_secondActionIdMatches_returnsTrue() {
        try (MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {
            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            // First action returns null, second returns a mock action
            when(mockActionManager.getAction("copilot.chat.show")).thenReturn(null);
            when(mockActionManager.getAction("GitHub.Copilot.Chat.Show")).thenReturn(mock(AnAction.class));

            assertTrue(CopilotIntegration.isCopilotAvailable(null));
        }
    }

    @Test
    void openCopilotWithPrompt_delegatesToDetailed_returnsTrueWhenPartialSuccess() {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class);
             MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {

            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            when(mockTwm.getToolWindow(anyString())).thenReturn(null);

            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            AnAction mockAction = mock(AnAction.class);
            when(mockActionManager.getAction("copilot.chat.show")).thenReturn(mockAction);

            doAnswer(inv -> inv.getArgument(0, Computable.class).compute())
                    .when(mockApp).runReadAction(any(Computable.class));
            doNothing().when(mockApp).invokeLater(any(Runnable.class));

            boolean result = CopilotIntegration.openCopilotWithPrompt("fix", mockProject);
            assertTrue(result);
        }
    }

    @Test
    void openCopilotWithPromptDetailed_clipboardFails_returnsFailedResult() {
        // Make invokeAndWait execute the lambda so CopyPasteManager.setContents() is actually called
        doAnswer(inv -> {
            inv.getArgument(0, Runnable.class).run();
            return null;
        }).when(mockApp).invokeAndWait(any(Runnable.class));
        doThrow(new RuntimeException("clipboard unavailable")).when(mockCpm).setContents(any());

        Project mockProject = mock(Project.class);
        ChatIntegrationResult result =
                CopilotIntegration.openCopilotWithPromptDetailed("prompt", mockProject, null);


        assertFalse(result.isSuccess());
        assertNotNull(result.getMessage());

        // Restore for subsequent tests
        doNothing().when(mockCpm).setContents(any());
        doNothing().when(mockApp).invokeAndWait(any(Runnable.class));
    }

    @Test
    void openCopilotWithPromptDetailed_clipboardFails_callbackReceivesFailed() {
        doAnswer(inv -> {
            inv.getArgument(0, Runnable.class).run();
            return null;
        }).when(mockApp).invokeAndWait(any(Runnable.class));
        doThrow(new RuntimeException("clipboard unavailable")).when(mockCpm).setContents(any());

        doAnswer(inv -> {
            inv.getArgument(0, Runnable.class).run();
            return null;
        }).when(mockApp).invokeLater(any(Runnable.class));

        Project mockProject = mock(Project.class);
        List<ChatIntegrationResult> captured = new ArrayList<>();
        CopilotIntegration.openCopilotWithPromptDetailed("prompt", mockProject, captured::add);

        assertFalse(captured.isEmpty());


        // Restore for subsequent tests
        doNothing().when(mockCpm).setContents(any());
        doNothing().when(mockApp).invokeAndWait(any(Runnable.class));
        doNothing().when(mockApp).invokeLater(any(Runnable.class));
    }

    @Test
    void openCopilotWithPromptDetailed_copilotAvailableViaToolWindow_returnsPartialSuccess() {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class);
             MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {

            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            ToolWindow mockToolWindow = mock(ToolWindow.class, RETURNS_DEEP_STUBS);
            when(mockTwm.getToolWindow("GitHub Copilot Chat")).thenReturn(mockToolWindow);

            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            when(mockActionManager.getAction(anyString())).thenReturn(null);

            doAnswer(inv -> inv.getArgument(0, Computable.class).compute())
                    .when(mockApp).runReadAction(any(Computable.class));
            doNothing().when(mockApp).invokeLater(any(Runnable.class));

            ChatIntegrationResult result =
                    CopilotIntegration.openCopilotWithPromptDetailed("fix this", mockProject, null);


            assertTrue(result.isSuccess());
        }
    }

    @Test
    void isCopilotAvailable_nullProject_thirdActionIdMatches_returnsTrue() {
        try (MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {
            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            when(mockActionManager.getAction("copilot.chat.show")).thenReturn(null);
            when(mockActionManager.getAction("GitHub.Copilot.Chat.Show")).thenReturn(null);
            when(mockActionManager.getAction("copilot.openChat")).thenReturn(mock(AnAction.class));

            assertTrue(CopilotIntegration.isCopilotAvailable(null));
        }
    }

    @Test
    void isCopilotAvailable_withProject_secondToolWindowIdMatches_returnsTrue() {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class)) {
            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            when(mockTwm.getToolWindow("GitHub Copilot Chat")).thenReturn(null);
            when(mockTwm.getToolWindow("Copilot Chat")).thenReturn(mock(ToolWindow.class));

            assertTrue(CopilotIntegration.isCopilotAvailable(mockProject));
        }
    }

    @Test
    void isCopilotAvailable_withProject_thirdToolWindowIdMatches_returnsTrue() {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class)) {
            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            when(mockTwm.getToolWindow("GitHub Copilot Chat")).thenReturn(null);
            when(mockTwm.getToolWindow("Copilot Chat")).thenReturn(null);
            when(mockTwm.getToolWindow("GitHub Copilot")).thenReturn(mock(ToolWindow.class));

            assertTrue(CopilotIntegration.isCopilotAvailable(mockProject));
        }
    }

    @Test
    void integrationResult_fullSuccess_isSuccess_returnsTrue() {
        ChatIntegrationResult result = ChatIntegrationResult.success("done");

        assertTrue(result.isSuccess());

        assertNotNull(result.getMessage());
    }

    @Test
    void integrationResult_partialSuccess_isSuccessTrue_andGettersWork() {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class);
             MockedStatic<ActionManager> actionManagerStatic = mockStatic(ActionManager.class)) {

            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            when(mockTwm.getToolWindow(anyString())).thenReturn(null);

            ActionManager mockActionManager = mock(ActionManager.class);
            actionManagerStatic.when(ActionManager::getInstance).thenReturn(mockActionManager);
            AnAction mockAction = mock(AnAction.class);
            when(mockActionManager.getAction("copilot.chat.show")).thenReturn(mockAction);

            doAnswer(inv -> inv.getArgument(0, Computable.class).compute())
                    .when(mockApp).runReadAction(any(Computable.class));
            doNothing().when(mockApp).invokeLater(any(Runnable.class));

            ChatIntegrationResult result =
                    CopilotIntegration.openCopilotWithPromptDetailed("fix this", mockProject, null);

            assertTrue(result.isSuccess());
            assertNotNull(result.getMessage());
            assertFalse(result.getMessage().isEmpty());
        }
    }

    // ==================== isSendAction ====================

    /**
     * Stand-in for Copilot's real {@code com.github.copilot.chat.input.SendMessageAction} -
     * same simple class name, used to verify the action-class-name matching rule
     * without depending on Copilot's actual (unavailable at compile time) class.
     */
    private static class SendMessageAction extends AnAction {
        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            // no-op test double
        }
    }

    private static class UnrelatedAction extends AnAction {
        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            // no-op test double
        }
    }

    private static Method isSendActionMethod() throws NoSuchMethodException {
        Method m = CopilotIntegration.class.getDeclaredMethod("isSendAction", ActionButton.class);
        m.setAccessible(true);
        return m;
    }

    @Test
    void isSendAction_actionClassNameContainsSend_returnsTrue() throws Exception {
        ActionButton mockButton = mock(ActionButton.class);
        when(mockButton.getAction()).thenReturn(new SendMessageAction());

        boolean result = (boolean) isSendActionMethod().invoke(null, mockButton);

        assertTrue(result);
    }

    @Test
    void isSendAction_unrelatedActionButSendTooltip_returnsTrue() throws Exception {
        ActionButton mockButton = mock(ActionButton.class);
        when(mockButton.getAction()).thenReturn(new UnrelatedAction());
        when(mockButton.getToolTipText()).thenReturn("Send message (Enter)");

        boolean result = (boolean) isSendActionMethod().invoke(null, mockButton);

        assertTrue(result);
    }

    @Test
    void isSendAction_unrelatedActionAndTooltip_returnsFalse() throws Exception {
        ActionButton mockButton = mock(ActionButton.class);
        when(mockButton.getAction()).thenReturn(new UnrelatedAction());
        when(mockButton.getToolTipText()).thenReturn("Configure agents...");

        boolean result = (boolean) isSendActionMethod().invoke(null, mockButton);

        assertFalse(result);
    }

    @Test
    void isSendAction_nullTooltip_returnsFalse() throws Exception {
        ActionButton mockButton = mock(ActionButton.class);
        when(mockButton.getAction()).thenReturn(new UnrelatedAction());
        when(mockButton.getToolTipText()).thenReturn(null);

        boolean result = (boolean) isSendActionMethod().invoke(null, mockButton);

        assertFalse(result);
    }

    @Test
    void isSendAction_nullAction_returnsFalse() throws Exception {
        ActionButton mockButton = mock(ActionButton.class);
        when(mockButton.getAction()).thenReturn(null);

        boolean result = (boolean) isSendActionMethod().invoke(null, mockButton);

        assertFalse(result);
    }

    // ==================== pollUntilTrue / pollForResult ====================

    private static Method pollUntilTrueMethod() throws NoSuchMethodException {
        Method m = CopilotIntegration.class.getDeclaredMethod("pollUntilTrue", int.class, BooleanSupplier.class);
        m.setAccessible(true);
        return m;
    }

    private static Method pollForResultMethod() throws NoSuchMethodException {
        Method m = CopilotIntegration.class.getDeclaredMethod("pollForResult", int.class, Supplier.class);
        m.setAccessible(true);
        return m;
    }

    /** Makes the shared {@code mockApp.invokeAndWait(Runnable)} actually run the runnable. */
    private static void runInvokeAndWaitSynchronously() {
        doAnswer(inv -> {
            inv.getArgument(0, Runnable.class).run();
            return null;
        }).when(mockApp).invokeAndWait(any(Runnable.class));
    }

    private static void restoreInvokeAndWait() {
        doNothing().when(mockApp).invokeAndWait(any(Runnable.class));
    }

    @Test
    void pollUntilTrue_succeedsOnFirstAttempt_returnsTrueWithoutRetrying() throws Exception {
        runInvokeAndWaitSynchronously();
        AtomicInteger calls = new AtomicInteger(0);
        BooleanSupplier attempt = () -> {
            calls.incrementAndGet();
            return true;
        };

        boolean result = (boolean) pollUntilTrueMethod().invoke(null, 1000, attempt);

        assertTrue(result);
        assertEquals(1, calls.get());
        restoreInvokeAndWait();
    }

    @Test
    void pollUntilTrue_succeedsAfterRetries_withinBudget_returnsTrue() throws Exception {
        runInvokeAndWaitSynchronously();
        AtomicInteger calls = new AtomicInteger(0);
        // Fails the first 2 attempts, succeeds on the 3rd
        BooleanSupplier attempt = () -> calls.incrementAndGet() >= 3;

        boolean result = (boolean) pollUntilTrueMethod().invoke(null, 2000, attempt);

        assertTrue(result);
        assertEquals(3, calls.get());
        restoreInvokeAndWait();
    }

    @Test
    void pollUntilTrue_neverSucceeds_exhaustsBudget_returnsFalse() throws Exception {
        runInvokeAndWaitSynchronously();
        AtomicInteger calls = new AtomicInteger(0);
        BooleanSupplier attempt = () -> {
            calls.incrementAndGet();
            return false;
        };

        // A tiny budget means only the unconditional first attempt fits before the
        // poll interval sleep pushes past the deadline.
        boolean result = (boolean) pollUntilTrueMethod().invoke(null, 1, attempt);

        assertFalse(result);
        assertEquals(1, calls.get());
        restoreInvokeAndWait();
    }

    @Test
    void pollForResult_returnsNonNullImmediately_withoutRetrying() throws Exception {
        runInvokeAndWaitSynchronously();
        AtomicInteger calls = new AtomicInteger(0);
        Supplier<String> attempt = () -> {
            calls.incrementAndGet();
            return "found";
        };

        Object result = pollForResultMethod().invoke(null, 1000, attempt);

        assertEquals("found", result);
        assertEquals(1, calls.get());
        restoreInvokeAndWait();
    }

    @Test
    void pollForResult_eventuallyFindsResult_afterRetries() throws Exception {
        runInvokeAndWaitSynchronously();
        AtomicInteger calls = new AtomicInteger(0);
        Supplier<String> attempt = () -> calls.incrementAndGet() >= 3 ? "ready" : null;

        Object result = pollForResultMethod().invoke(null, 2000, attempt);

        assertEquals("ready", result);
        assertEquals(3, calls.get());
        restoreInvokeAndWait();
    }

    @Test
    void pollForResult_neverFound_exhaustsBudget_returnsNull() throws Exception {
        runInvokeAndWaitSynchronously();
        AtomicInteger calls = new AtomicInteger(0);
        Supplier<String> attempt = () -> {
            calls.incrementAndGet();
            return null;
        };

        Object result = pollForResultMethod().invoke(null, 1, attempt);

        assertNull(result);
        assertEquals(1, calls.get());
        restoreInvokeAndWait();
    }

    // ==================== isColdStart ====================

    private static Method isColdStartMethod() throws NoSuchMethodException {
        Method m = CopilotIntegration.class.getDeclaredMethod("isColdStart", Project.class);
        m.setAccessible(true);
        return m;
    }

    @Test
    void isColdStart_nullProject_returnsTrue() throws Exception {
        boolean result = (boolean) isColdStartMethod().invoke(null, (Project) null);
        assertTrue(result);
    }

    @Test
    void isColdStart_noToolWindowFound_returnsTrue() throws Exception {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class)) {
            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            when(mockTwm.getToolWindow(anyString())).thenReturn(null);

            boolean result = (boolean) isColdStartMethod().invoke(null, mockProject);

            assertTrue(result);
        }
    }

    @Test
    void isColdStart_toolWindowFoundButNotYetVisible_returnsTrue() throws Exception {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class)) {
            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            ToolWindow mockToolWindow = mock(ToolWindow.class);
            when(mockTwm.getToolWindow("GitHub Copilot Chat")).thenReturn(mockToolWindow);
            when(mockToolWindow.isVisible()).thenReturn(false);

            boolean result = (boolean) isColdStartMethod().invoke(null, mockProject);

            assertTrue(result);
        }
    }

    @Test
    void isColdStart_toolWindowAlreadyVisible_returnsFalse() throws Exception {
        try (MockedStatic<ToolWindowManager> twmStatic = mockStatic(ToolWindowManager.class)) {
            Project mockProject = mock(Project.class);
            ToolWindowManager mockTwm = mock(ToolWindowManager.class);
            twmStatic.when(() -> ToolWindowManager.getInstance(mockProject)).thenReturn(mockTwm);
            ToolWindow mockToolWindow = mock(ToolWindow.class);
            when(mockTwm.getToolWindow("GitHub Copilot Chat")).thenReturn(mockToolWindow);
            when(mockToolWindow.isVisible()).thenReturn(true);

            boolean result = (boolean) isColdStartMethod().invoke(null, mockProject);

            assertFalse(result);
        }
    }

    // ==================== New Chat Session (always start fresh) ====================

    private static Method isNewChatSessionActionMethod() throws NoSuchMethodException {
        Method m = CopilotIntegration.class.getDeclaredMethod("isNewChatSessionAction", ActionButton.class);
        m.setAccessible(true);
        return m;
    }

    private static Method matchesNewChatSessionLabelMethod() throws NoSuchMethodException {
        Method m = CopilotIntegration.class.getDeclaredMethod("matchesNewChatSessionLabel", String.class);
        m.setAccessible(true);
        return m;
    }

    private static Method tryStartNewChatSessionMethod() throws NoSuchMethodException {
        Method m = CopilotIntegration.class.getDeclaredMethod("tryStartNewChatSession", ToolWindow.class);
        m.setAccessible(true);
        return m;
    }

    private static Method tryDismissPendingEditsConfirmationMethod() throws NoSuchMethodException {
        Method m = CopilotIntegration.class.getDeclaredMethod("checkForPendingEditsDialog", int.class);
        m.setAccessible(true);
        return m;
    }

    /** Stand-in for Copilot's internal {@code NewChatSessionAction} - same simple class name. */
    private static class NewChatSessionAction extends AnAction {
        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            // no-op test double
        }
    }

    private static ToolWindow toolWindowWithSingleComponent(Component rootComponent) {
        Content mockContent = mock(Content.class);
        JComponent mockRoot = mock(JComponent.class);
        when(mockRoot.getComponents()).thenReturn(new Component[]{rootComponent});
        when(mockContent.getComponent()).thenReturn(mockRoot);

        ContentManager mockContentManager = mock(ContentManager.class);
        when(mockContentManager.getContents()).thenReturn(new Content[]{mockContent});

        ToolWindow mockToolWindow = mock(ToolWindow.class);
        when(mockToolWindow.getContentManager()).thenReturn(mockContentManager);
        return mockToolWindow;
    }

    @Test
    void isNewChatSessionAction_actionClassNameContainsNewSession_returnsTrue() throws Exception {
        ActionButton mockButton = mock(ActionButton.class);
        when(mockButton.getAction()).thenReturn(new NewChatSessionAction());

        boolean result = (boolean) isNewChatSessionActionMethod().invoke(null, mockButton);

        assertTrue(result);
    }

    @Test
    void isNewChatSessionAction_unrelatedActionButMatchingTooltip_returnsTrue() throws Exception {
        ActionButton mockButton = mock(ActionButton.class);
        when(mockButton.getAction()).thenReturn(new UnrelatedAction());
        when(mockButton.getToolTipText()).thenReturn("Create a new chat session");

        boolean result = (boolean) isNewChatSessionActionMethod().invoke(null, mockButton);

        assertTrue(result);
    }

    @Test
    void isNewChatSessionAction_unrelatedActionAndTooltip_returnsFalse() throws Exception {
        ActionButton mockButton = mock(ActionButton.class);
        when(mockButton.getAction()).thenReturn(new UnrelatedAction());
        when(mockButton.getToolTipText()).thenReturn("Configure agents...");

        boolean result = (boolean) isNewChatSessionActionMethod().invoke(null, mockButton);

        assertFalse(result);
    }

    @Test
    void isNewChatSessionAction_nullAction_returnsFalse() throws Exception {
        ActionButton mockButton = mock(ActionButton.class);
        when(mockButton.getAction()).thenReturn(null);

        boolean result = (boolean) isNewChatSessionActionMethod().invoke(null, mockButton);

        assertFalse(result);
    }

    @Test
    void matchesNewChatSessionLabel_variousKnownLabels_returnTrue() throws Exception {
        for (String label : new String[]{"New Chat Session", "New Conversation", "New chat",
                "Create a new chat session", "Create a new conversation"}) {
            boolean result = (boolean) matchesNewChatSessionLabelMethod().invoke(null, label);
            assertTrue(result, "Expected match for label: " + label);
        }
    }

    @Test
    void matchesNewChatSessionLabel_nullOrUnrelated_returnFalse() throws Exception {
        assertFalse((boolean) matchesNewChatSessionLabelMethod().invoke(null, (String) null));
        assertFalse((boolean) matchesNewChatSessionLabelMethod().invoke(null, "Configure agents..."));
    }

    @Test
    void tryStartNewChatSession_actionButtonFoundEnabledAndShowing_clicksAndReturnsTrue() throws Exception {
        ActionButton mockButton = mock(ActionButton.class);
        when(mockButton.getAction()).thenReturn(new NewChatSessionAction());
        when(mockButton.isEnabled()).thenReturn(true);
        when(mockButton.isShowing()).thenReturn(true);

        ToolWindow toolWindow = toolWindowWithSingleComponent(mockButton);

        boolean result = (boolean) tryStartNewChatSessionMethod().invoke(null, toolWindow);

        assertTrue(result);
        verify(mockButton).click();
    }

    @Test
    void tryStartNewChatSession_actionButtonFoundButNotShowing_returnsFalseWithoutClicking() throws Exception {
        ActionButton mockButton = mock(ActionButton.class);
        when(mockButton.getAction()).thenReturn(new NewChatSessionAction());
        when(mockButton.isEnabled()).thenReturn(true);
        when(mockButton.isShowing()).thenReturn(false);

        ToolWindow toolWindow = toolWindowWithSingleComponent(mockButton);

        boolean result = (boolean) tryStartNewChatSessionMethod().invoke(null, toolWindow);

        assertFalse(result);
        verify(mockButton, never()).click();
    }

    @Test
    void tryStartNewChatSession_actionButtonFoundButDisabled_fallsThroughToLegacySearch_returnsFalse() throws Exception {
        ActionButton mockButton = mock(ActionButton.class);
        when(mockButton.getAction()).thenReturn(new NewChatSessionAction());
        when(mockButton.isEnabled()).thenReturn(false);
        // The legacy-button search also recurses into this component (it's a Container too) -
        // stub its children as empty so the traversal terminates instead of NPE-ing on a
        // Mockito mock's default null return for getComponents().
        when(mockButton.getComponents()).thenReturn(new Component[0]);

        ToolWindow toolWindow = toolWindowWithSingleComponent(mockButton);

        boolean result = (boolean) tryStartNewChatSessionMethod().invoke(null, toolWindow);

        assertFalse(result);
        verify(mockButton, never()).click();
    }

    @Test
    void tryStartNewChatSession_nothingFound_returnsFalse() throws Exception {
        JComponent unrelatedComponent = mock(JComponent.class);
        when(unrelatedComponent.getComponents()).thenReturn(new Component[0]);

        ToolWindow toolWindow = toolWindowWithSingleComponent(unrelatedComponent);

        boolean result = (boolean) tryStartNewChatSessionMethod().invoke(null, toolWindow);

        assertFalse(result);
    }

    @Test
    void tryDismissPendingEditsConfirmation_noVisibleWindows_returnsFalse() throws Exception {
        boolean result = (boolean) tryDismissPendingEditsConfirmationMethod().invoke(null, 0);

        assertFalse(result);
    }

    // ==================== New Chat Session search roots (header vs. content panel) ====================

    /** Stand-in for the platform's internal tool-window decorator - matched by simple class name. */
    private static class InternalDecoratorStub extends JPanel {
    }

    @SuppressWarnings("unchecked")
    private static List<Component> invokeSearchRoots(ToolWindow toolWindow) throws Exception {
        Method m = CopilotIntegration.class.getDeclaredMethod("newChatSessionSearchRoots", ToolWindow.class);
        m.setAccessible(true);
        return (List<Component>) m.invoke(null, toolWindow);
    }

    @Test
    void newChatSessionSearchRoots_decoratorAncestorFound_returnsOnlyDecorator() throws Exception {
        InternalDecoratorStub decorator = new InternalDecoratorStub();
        JPanel toolWindowComponent = new JPanel();
        decorator.add(toolWindowComponent);

        ToolWindow toolWindow = mock(ToolWindow.class);
        when(toolWindow.getComponent()).thenReturn(toolWindowComponent);

        List<Component> roots = invokeSearchRoots(toolWindow);

        assertEquals(1, roots.size());
        assertSame(decorator, roots.get(0));
    }

    @Test
    void newChatSessionSearchRoots_noDecoratorNoWindow_fallsBackToToolWindowComponentAndContents() throws Exception {
        JPanel toolWindowComponent = new JPanel(); // not attached to any decorator or top-level window

        Content mockContent = mock(Content.class);
        JComponent contentComponent = mock(JComponent.class);
        when(mockContent.getComponent()).thenReturn(contentComponent);
        ContentManager mockContentManager = mock(ContentManager.class);
        when(mockContentManager.getContents()).thenReturn(new Content[]{mockContent});

        ToolWindow toolWindow = mock(ToolWindow.class);
        when(toolWindow.getComponent()).thenReturn(toolWindowComponent);
        when(toolWindow.getContentManager()).thenReturn(mockContentManager);

        List<Component> roots = invokeSearchRoots(toolWindow);

        assertEquals(2, roots.size());
        assertSame(toolWindowComponent, roots.get(0));
        assertSame(contentComponent, roots.get(1));
    }

    private static Method findNewChatSessionLegacyButtonRecursivelyMethod() throws NoSuchMethodException {
        Method m = CopilotIntegration.class.getDeclaredMethod("findNewChatSessionLegacyButtonRecursively", Component.class);
        m.setAccessible(true);
        return m;
    }

    /**
     * Reproduces the reported bug directly: Copilot's "New Chat Session" control lives in the
     * tool window's header, a sibling of the content panel - not a descendant of it. Searching
     * only the content panel (the original implementation) would never see it; searching rooted
     * at the shared decorator ancestor (what {@code newChatSessionSearchRoots} now returns) must
     * still find it.
     */
    @Test
    void findNewChatSessionLegacyButtonRecursively_findsButtonInHeaderSiblingOfContent() throws Exception {
        JButton headerButton = new JButton("New Chat Session");

        InternalDecoratorStub decorator = new InternalDecoratorStub();
        JPanel header = new JPanel();
        header.add(headerButton);
        JPanel content = new JPanel();
        decorator.add(header);
        decorator.add(content);

        AbstractButton found = (AbstractButton) findNewChatSessionLegacyButtonRecursivelyMethod().invoke(null, decorator);

        assertSame(headerButton, found);
    }

    private static final class TestInput extends javax.swing.JTextArea {
        boolean showing = true;
        boolean deferWrites;
        String pendingText;
        @Override public void setText(String text) {
            if (deferWrites) pendingText = text;
            else super.setText(text);
        }
        void completeDeferredWrite() {
            super.setText(pendingText);
            pendingText = null;
        }
        TestInput() { setSize(300, 40); }
        @Override public boolean isShowing() { return showing; }
    }

    private static final class TestPanel extends JPanel {
        @Override public boolean isShowing() { return true; }
    }

    private static final class TestSend extends JButton {
        int clicks;
        Runnable onSend;
        boolean showing = true;
        TestSend(TestInput input, boolean ready) {
            super("Send");
            setEnabled(ready);
            onSend = () -> input.setText("");
            addActionListener(event -> { clicks++; onSend.run(); });
        }
        @Override public boolean isShowing() { return showing; }
    }

    private static final class TestComposer {
        final TestInput input = new TestInput();
        final TestSend send;
        final TestPanel panel = new TestPanel();
        TestComposer(boolean ready) {
            send = new TestSend(input, ready);
            panel.add(input);
            panel.add(send);
        }
    }

    private static ToolWindow testWindow(JComponent root) {
        ToolWindow window = mock(ToolWindow.class, RETURNS_DEEP_STUBS);
        Content content = mock(Content.class);
        when(content.getComponent()).thenReturn(root);
        when(window.getContentManager().getContents()).thenReturn(new Content[]{content});
        return window;
    }

    private static List<?> composers(TestComposer... candidates) throws Exception {
        TestPanel root = new TestPanel();
        for (TestComposer candidate : candidates) root.add(candidate.panel);
        return discover(root);
    }

    private static List<?> discover(JComponent root) throws Exception {
        Method method = CopilotIntegration.class.getDeclaredMethod("findCopilotComposers", ToolWindow.class);
        method.setAccessible(true);
        return (List<?>) method.invoke(null, testWindow(root));
    }

    private static String submit(List<?> composers, int waitMs) throws Exception {
        Method method = CopilotIntegration.class.getDeclaredMethod("submitPrompt", List.class, String.class, int.class);
        method.setAccessible(true);
        runInvokeAndWaitSynchronously();
        try {
            return method.invoke(null, composers, "probe", waitMs).toString();
        } finally {
            restoreInvokeAndWait();
        }
    }

    @Test
    void twoComposers_inactiveFirst_isClearedAndSecondSubmits() throws Exception {
        TestComposer legacy = new TestComposer(false);
        TestComposer nativeInput = new TestComposer(true);
        assertEquals("SENT", submit(composers(legacy, nativeInput), 1));
        assertEquals("", legacy.input.getText());
        assertEquals(0, legacy.send.clicks);
        assertEquals(1, nativeInput.send.clicks);
    }

    @Test
    void anotherComposerHasDraft_itsEnabledSendIsNeverClicked() throws Exception {
        TestComposer target = new TestComposer(false);
        TestComposer unrelated = new TestComposer(true);
        unrelated.input.setText("user draft");
        assertEquals("NOT_INSERTED", submit(composers(target, unrelated), 1));
        assertEquals("user draft", unrelated.input.getText());
        assertEquals(0, unrelated.send.clicks);
        assertEquals(0, target.send.clicks);
    }

    @Test
    void unrelatedEmptyComposer_cannotConfirmNoOpSubmission() throws Exception {
        TestComposer empty = new TestComposer(true);
        TestComposer target = new TestComposer(true);
        target.send.onSend = () -> {};
        List<?> found = composers(empty, target);
        assertEquals("PROMPT_READY", submit(found.subList(1, 2), 1));
        assertEquals("probe", target.input.getText());
        assertEquals(0, empty.send.clicks);
        assertEquals(1, target.send.clicks);
    }

    @Test
    void noOpSubmission_neverAdvancesToSecondComposer() throws Exception {
        TestComposer first = new TestComposer(true);
        first.send.onSend = () -> {};
        TestComposer second = new TestComposer(true);
        assertEquals("PROMPT_READY", submit(composers(first, second), 1));
        assertEquals(1, first.send.clicks);
        assertEquals(0, second.send.clicks);
        assertEquals("", second.input.getText());
    }

    @Test
    void hiddenLegacyInput_isNotSelected() throws Exception {
        TestComposer hidden = new TestComposer(true);
        hidden.input.showing = false;
        hidden.send.showing = false;
        TestComposer active = new TestComposer(true);
        List<?> found = composers(hidden, active);
        assertEquals(1, found.size());
        assertEquals("SENT", submit(found, 1));
        assertEquals(0, hidden.send.clicks);
        assertEquals(1, active.send.clicks);
    }

    @Test
    void sharedAncestorWithTwoInputs_doesNotAssociateUnownedSend() throws Exception {
        TestPanel root = new TestPanel();
        TestInput first = new TestInput();
        TestInput second = new TestInput();
        root.add(first);
        root.add(second);
        root.add(new TestSend(second, true));
        assertTrue(discover(root).isEmpty());
    }

    @Test
    void existingDraft_isDetectedBeforeNewChatAndModeSwitch() throws Exception {
        TestComposer candidate = new TestComposer(true);
        candidate.input.setText("keep this draft");
        Method method = CopilotIntegration.class.getDeclaredMethod("hasExistingDraft", ToolWindow.class);
        method.setAccessible(true);
        assertTrue((boolean) method.invoke(null, testWindow(candidate.panel)));
        assertEquals("NOT_INSERTED", submit(composers(candidate), 1));
        assertEquals("keep this draft", candidate.input.getText());
    }

    @Test
    void userEditsDuringReadinessWait_areNotClearedOrSent() throws Exception {
        TestComposer first = new TestComposer(false);
        TestComposer second = new TestComposer(true);
        List<?> found = composers(first, second);
        AtomicInteger frames = new AtomicInteger();
        Method method = CopilotIntegration.class.getDeclaredMethod("submitPrompt", List.class, String.class, int.class);
        method.setAccessible(true);
        doAnswer(inv -> {
            if (frames.incrementAndGet() == 2) first.input.setText("user changed this");
            inv.getArgument(0, Runnable.class).run();
            return null;
        }).when(mockApp).invokeAndWait(any(Runnable.class));
        try {
            assertEquals("UNCONFIRMED", method.invoke(null, found, "probe", 1).toString());
            assertEquals("user changed this", first.input.getText());
            assertEquals(0, first.send.clicks);
            assertEquals(0, second.send.clicks);
        } finally { restoreInvokeAndWait(); }
    }

    @Test
    void delayedSendReadiness_isPolledAndClickedOnce() throws Exception {
        TestComposer candidate = new TestComposer(false);
        List<?> found = composers(candidate);
        Method method = CopilotIntegration.class.getDeclaredMethod("submitPrompt", List.class, String.class, int.class);
        method.setAccessible(true);
        AtomicInteger frames = new AtomicInteger();
        doAnswer(inv -> {
            if (frames.incrementAndGet() == 3) candidate.send.setEnabled(true);
            inv.getArgument(0, Runnable.class).run();
            return null;
        }).when(mockApp).invokeAndWait(any(Runnable.class));
        try {
            assertEquals("SENT", method.invoke(null, found, "probe", 1000).toString());
            assertEquals(1, candidate.send.clicks);
        } finally { restoreInvokeAndWait(); }
    }

    @Test
    void detachedInput_cannotBeConfirmedByReplacementEmptyInput() throws Exception {
        TestComposer candidate = new TestComposer(true);
        candidate.send.onSend = () -> {
            candidate.panel.remove(candidate.input);
            candidate.input.showing = false;
            candidate.panel.add(new TestInput());
        };
        assertEquals("UNCONFIRMED", submit(composers(candidate), 1));
        assertEquals(1, candidate.send.clicks);
    }

    private static class BackgroundAgentSendButton {
        static AnAction action() {
            return new AnAction() { @Override public void actionPerformed(@NotNull AnActionEvent e) {} };
        }
    }

    @Test
    void anonymousBackgroundSendName_doesNotIdentifyChatSend() throws Exception {
        ActionButton button = mock(ActionButton.class);
        when(button.getAction()).thenReturn(BackgroundAgentSendButton.action());
        assertFalse((boolean) isSendActionMethod().invoke(null, button));
    }

    @Test
    void promptReadyMessage_doesNotTellUserToPasteAgain() throws Exception {
        Class<?> outcome = Class.forName(CopilotIntegration.class.getName() + "$SubmissionOutcome");
        Method method = CopilotIntegration.class.getDeclaredMethod("submissionResult", outcome);
        method.setAccessible(true);
        Object ready = java.util.Arrays.stream(outcome.getEnumConstants())
                .filter(value -> value.toString().equals("PROMPT_READY")).findFirst().orElseThrow();
        ChatIntegrationResult result = (ChatIntegrationResult) method.invoke(null, ready);
        assertTrue(result.getMessage().contains("press Send"));
        assertFalse(result.getMessage().contains("paste"));
    }

    @Test
    void simulateEnter_nativeComposer_usesPlatformEditorActionCommand() throws Exception {
        assertNativeEnterRouting(true);
    }

    @Test
    void simulateEnter_legacyComposer_doesNotInvokeSurroundingEditor() throws Exception {
        assertNativeEnterRouting(false);
    }

    private static void assertNativeEnterRouting(boolean nativeComposer) throws Exception {
        try (MockedStatic<DataManager> dataManagers = mockStatic(DataManager.class);
             MockedStatic<ActionManager> actionManagers = mockStatic(ActionManager.class)) {
            DataManager dataManager = mock(DataManager.class);
            dataManagers.when(DataManager::getInstance).thenReturn(dataManager);
            JTextComponent input = mock(JTextComponent.class);
            DataContext context = mock(DataContext.class);
            when(dataManager.getDataContext(input)).thenReturn(context);
            Editor editor = mock(Editor.class, RETURNS_DEEP_STUBS);
            when(context.getData(CommonDataKeys.EDITOR.getName())).thenReturn(editor);
            when(editor.getContentComponent()).thenReturn(nativeComposer ? input : mock(JComponent.class));
            ActionManager manager = mock(ActionManager.class);
            actionManagers.when(ActionManager::getInstance).thenReturn(manager);
            com.intellij.openapi.editor.actionSystem.EditorAction action = mock(com.intellij.openapi.editor.actionSystem.EditorAction.class);
            EditorActionHandler handler = mock(EditorActionHandler.class);
            when(manager.getAction(IdeActions.ACTION_EDITOR_ENTER)).thenReturn(action);
            when(action.getHandler()).thenReturn(handler);
            when(handler.isEnabled(editor, editor.getCaretModel().getCurrentCaret(), context)).thenReturn(true);
            Method method = CopilotIntegration.class.getDeclaredMethod("simulateEnterKey", JTextComponent.class);
            method.setAccessible(true);
            assertTrue((boolean) method.invoke(null, input));
            if (nativeComposer) {
                verify(action).actionPerformed(editor, context);
                verify(handler, never()).execute(any(), any(), any());
            } else {
                verifyNoInteractions(manager, action, handler);
            }
        }
    }
    @Test
    void draftGuard_stopsFullAutomationBeforeStartingNewChat() throws Exception {
        TestComposer candidate = new TestComposer(true);
        candidate.input.setText("existing draft");
        ToolWindow window = testWindow(candidate.panel);
        Project project = mock(Project.class);
        try (MockedStatic<ToolWindowManager> managers = mockStatic(ToolWindowManager.class)) {
            ToolWindowManager manager = mock(ToolWindowManager.class);
            managers.when(() -> ToolWindowManager.getInstance(project)).thenReturn(manager);
            when(manager.getToolWindow(anyString())).thenReturn(window);
            Method method = CopilotIntegration.class.getDeclaredMethod("tryComponentBasedAutomation", Project.class, String.class, boolean.class);
            method.setAccessible(true);
            runInvokeAndWaitSynchronously();
            try {
                assertEquals("EXISTING_DRAFT", method.invoke(null, project, "probe", false).toString());
                assertEquals("existing draft", candidate.input.getText());
                assertEquals(0, candidate.send.clicks);
            } finally { restoreInvokeAndWait(); }
        }
    }

    @Test
    void scopedSendSearch_skipsHiddenAndDisabledActions() throws Exception {
        ActionButton hidden = mock(ActionButton.class);
        ActionButton disabled = mock(ActionButton.class);
        ActionButton ready = mock(ActionButton.class);
        for (ActionButton button : new ActionButton[]{hidden, disabled, ready}) {
            when(button.getAction()).thenReturn(new SendMessageAction());
            when(button.getComponents()).thenReturn(new Component[0]);
        }
        when(hidden.isEnabled()).thenReturn(true);
        when(disabled.isShowing()).thenReturn(true);
        when(ready.isShowing()).thenReturn(true);
        when(ready.isEnabled()).thenReturn(true);
        JPanel root = mock(JPanel.class);
        when(root.getComponents()).thenReturn(new Component[]{hidden, disabled, ready});
        Method method = CopilotIntegration.class.getDeclaredMethod("findSendControl", Component.class, boolean.class);
        method.setAccessible(true);
        assertSame(ready, method.invoke(null, root, true));
        assertSame(disabled, method.invoke(null, root, false));
    }

    @Test
    void disabledSend_retainsPromptWithoutTryingEnter() throws Exception {
        TestComposer candidate = new TestComposer(false);
        try (MockedStatic<DataManager> dataManagers = mockStatic(DataManager.class)) {
            assertEquals("PROMPT_READY", submit(composers(candidate), 1));
            assertEquals("probe", candidate.input.getText());
            assertEquals(0, candidate.send.clicks);
            dataManagers.verifyNoInteractions();
        }
    }
    @Test
    void retainedPrompt_retryExplainsRecoveryWithoutReplacingDraft() throws Exception {
        TestComposer candidate = new TestComposer(false);
        assertEquals("PROMPT_READY", submit(composers(candidate), 1));
        ToolWindow window = testWindow(candidate.panel);
        Project project = mock(Project.class);
        try (MockedStatic<ToolWindowManager> managers = mockStatic(ToolWindowManager.class)) {
            ToolWindowManager manager = mock(ToolWindowManager.class);
            managers.when(() -> ToolWindowManager.getInstance(project)).thenReturn(manager);
            when(manager.getToolWindow(anyString())).thenReturn(window);
            Method run = CopilotIntegration.class.getDeclaredMethod("tryComponentBasedAutomation", Project.class, String.class, boolean.class);
            run.setAccessible(true);
            runInvokeAndWaitSynchronously();
            try {
                Object outcome = run.invoke(null, project, "a different fix", false);
                assertEquals("EXISTING_DRAFT", outcome.toString());
                Method message = CopilotIntegration.class.getDeclaredMethod("submissionResult", outcome.getClass());
                message.setAccessible(true);
                ChatIntegrationResult result = (ChatIntegrationResult) message.invoke(null, outcome);
                assertTrue(result.getMessage().contains("save and clear"));
                assertTrue(result.getMessage().contains("retry Fix with Checkmarx"));
                assertFalse(result.getMessage().contains("paste"));
                assertEquals("probe", candidate.input.getText());
                assertEquals(0, candidate.send.clicks);
            } finally { restoreInvokeAndWait(); }
        }
    }

    @Test
    void deferredInsertion_waitsForTheSameInputBeforeSending() throws Exception {
        TestComposer first = new TestComposer(true);
        first.input.deferWrites = true;
        first.send.onSend = () -> { first.input.deferWrites = false; first.input.setText(""); };
        TestComposer second = new TestComposer(true);
        List<?> found = composers(first, second);
        Method method = CopilotIntegration.class.getDeclaredMethod("submitPrompt", List.class, String.class, int.class);
        method.setAccessible(true);
        AtomicInteger frames = new AtomicInteger();
        doAnswer(inv -> {
            if (frames.incrementAndGet() == 3) first.input.completeDeferredWrite();
            inv.getArgument(0, Runnable.class).run();
            return null;
        }).when(mockApp).invokeAndWait(any(Runnable.class));
        try {
            assertEquals("SENT", method.invoke(null, found, "probe", 1000).toString());
            assertEquals(1, first.send.clicks);
            assertEquals(0, second.send.clicks);
            assertEquals("", second.input.getText());
        } finally { restoreInvokeAndWait(); }
    }

    @Test
    void unresolvedInsertion_doesNotAdvanceToAnotherComposer() throws Exception {
        TestComposer first = new TestComposer(true);
        first.input.deferWrites = true;
        TestComposer second = new TestComposer(true);
        assertEquals("UNCONFIRMED", submit(composers(first, second), 1));
        first.input.completeDeferredWrite();
        assertEquals("probe", first.input.getText());
        assertEquals("", second.input.getText());
        assertEquals(0, first.send.clicks);
        assertEquals(0, second.send.clicks);
    }

    @Test
    void nativeComposer_isPrioritizedOverEarlierLegacyCandidate() throws Exception {
        JTextComponent legacyInput = mock(JTextComponent.class);
        JTextComponent nativeInput = mock(JTextComponent.class);
        com.intellij.ui.EditorTextField field = mock(com.intellij.ui.EditorTextField.class);
        when(nativeInput.getParent()).thenReturn(field);
        Class<?> composerType = Class.forName(CopilotIntegration.class.getName() + "$Composer");
        java.lang.reflect.Constructor<?> constructor = composerType.getDeclaredConstructor(JTextComponent.class, java.awt.Container.class);
        constructor.setAccessible(true);
        Object legacyComposer = constructor.newInstance(legacyInput, new JPanel());
        Object nativeComposer = constructor.newInstance(nativeInput, new JPanel());
        List<Object> candidates = new ArrayList<>(java.util.Arrays.asList(legacyComposer, nativeComposer));
        Method method = CopilotIntegration.class.getDeclaredMethod("prioritizeNativeComposers", List.class);
        method.setAccessible(true);
        method.invoke(null, candidates);
        assertSame(nativeComposer, candidates.get(0));
        assertSame(legacyComposer, candidates.get(1));
    }

    @Test
    void nativeInsertion_usesSynchronousDocumentWriteCommandInsteadOfSwingSetter() throws Exception {
        JTextComponent input = mock(JTextComponent.class);
        com.intellij.ui.EditorTextField field = mock(com.intellij.ui.EditorTextField.class);
        when(input.getParent()).thenReturn(field);
        Editor editor = mock(Editor.class, RETURNS_DEEP_STUBS);
        when(field.getEditor()).thenReturn(editor);
        when(editor.getContentComponent()).thenReturn(input);
        Project project = mock(Project.class);
        when(editor.getProject()).thenReturn(project);
        try (MockedStatic<com.intellij.openapi.command.WriteCommandAction> commands =
                     mockStatic(com.intellij.openapi.command.WriteCommandAction.class)) {
            commands.when(() -> com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(
                    eq(project), eq("Update Copilot prompt"), isNull(), any(Runnable.class), any(com.intellij.psi.PsiFile[].class)))
                    .thenAnswer(inv -> { inv.getArgument(3, Runnable.class).run(); return null; });
            Method method = CopilotIntegration.class.getDeclaredMethod("setComposerText", JTextComponent.class, String.class);
            method.setAccessible(true);
            method.invoke(null, input, "probe");
            verify(editor.getDocument()).setText("probe");
            verify(input, never()).setText(anyString());
            method.invoke(null, input, "");
            verify(editor.getDocument()).setText("");
        }
    }

    @Test
    void nativeInsertion_doesNotWriteToAnUnrelatedEditor() throws Exception {
        JTextComponent input = mock(JTextComponent.class);
        com.intellij.ui.EditorTextField field = mock(com.intellij.ui.EditorTextField.class);
        when(input.getParent()).thenReturn(field);
        Editor editor = mock(Editor.class, RETURNS_DEEP_STUBS);
        when(field.getEditor()).thenReturn(editor);
        when(editor.getContentComponent()).thenReturn(mock(JComponent.class));
        Method method = CopilotIntegration.class.getDeclaredMethod("setComposerText", JTextComponent.class, String.class);
        method.setAccessible(true);
        method.invoke(null, input, "probe");
        verify(editor.getDocument(), never()).setText(anyString());
        verify(input, never()).setText(anyString());
    }
}
