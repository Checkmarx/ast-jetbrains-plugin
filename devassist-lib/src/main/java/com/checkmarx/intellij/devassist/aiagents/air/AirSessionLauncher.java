package com.checkmarx.intellij.devassist.aiagents.air;

import com.checkmarx.intellij.common.utils.Utils;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

import javax.swing.Timer;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.Consumer;

/**
 * Starts a new Air chat session with a message by calling Air's own launcher service
 * ({@code AgentNewSessionLauncher.startWithMessage}) the way Air's chat does. Air's classes are not part of the SDK
 * this plugin builds against, so everything is resolved by reflection through the class loader of one of Air's own
 * actions, and any failure is reported to the caller so it can fall back to driving the chat UI.
 */
final class AirSessionLauncher {

    private static final Logger LOGGER = Utils.getLogger(AirSessionLauncher.class);

    /** Actions registered by the Air module that holds the launch code; their class loader sees Air's classes. */
    private static final String[] LOADER_ANCHOR_ACTIONS = {
            "AgentThreads.TreePopup.Open", "AgentThreads.OpenAgentSessionsWindow", "AgentThreads.MainToolbar.NewThread", "AgentThreads.Refresh"
    };

    private static final String LAUNCHER_KT = "com.intellij.air.frontend.launch.AgentNewSessionLauncherKt";
    private static final String LAUNCHER = "com.intellij.air.frontend.launch.AgentNewSessionLauncher";
    private static final String MESSAGE_START = "com.intellij.air.frontend.launch.AgentNewSessionMessageStart";
    private static final String ADAPTERS_KT = "com.intellij.air.frontend.session.catalog.legacy.LegacySessionIdentityAdaptersKt";
    private static final String QUICK_START_KT = "com.intellij.air.frontend.session.toolwindow.actions.AgentThreadsTreePopupSessionFolderAgentActionsKt";
    private static final String HOST_SETTINGS = "com.intellij.air.frontend.core.settings.AgentHostSettings";
    private static final String WORKSPACE_ID = "com.intellij.air.shared.core.identity.SessionWorkspaceId";
    private static final String LAUNCH_PROFILE = "com.intellij.air.shared.prompt.AgentPromptLaunchProfile";
    private static final String ENTRY_POINT = "com.intellij.air.shared.threads.AgentEntryPoint";
    private static final String JOB = "kotlinx.coroutines.Job";
    private static final String DEFERRED = "kotlinx.coroutines.Deferred";

    private static final String ENTRY_POINT_VALUE = "TOOLBAR";
    /** Marks threadTitle, sessionFolderId, requiresAirCli and singleFlightDiscriminator as defaults, as Air's chat does. */
    private static final int MESSAGE_START_DEFAULTS_MASK = 60;
    private static final int POLL_MS = 150;
    private static final int TIMEOUT_MS = 15000;

    private AirSessionLauncher() {
    }

    /**
     * Starts the session on the calling thread (the EDT). Returns false when the launcher can't be used, in which
     * case {@code onResult} is never called; otherwise {@code onResult} gets {@code true} when Air reports the
     * launch succeeded and {@code false} when it reports a failure or does not finish in time.
     */
    static boolean launch(@NotNull Project project, @NotNull String prompt, @NotNull Consumer<Boolean> onResult) {
        try {
            String projectPath = project.getBasePath();
            if (projectPath == null) {
                LOGGER.info("CxFix: Air launcher skipped: the project has no base path");
                return false;
            }
            ClassLoader loader = findAirClassLoader();
            if (loader == null) {
                LOGGER.info("CxFix: Air launcher skipped: no Air class loader found");
                return false;
            }
            Object deferred = startWithMessage(loader, project, projectPath, prompt);
            if (deferred == null) {
                return false;
            }
            awaitResult(loader, deferred, onResult, System.currentTimeMillis() + TIMEOUT_MS);
            return true;
        } catch (InvocationTargetException e) {
            LOGGER.info("CxFix: Air launcher failed: " + describe(e.getCause() != null ? e.getCause() : e));
            return false;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            LOGGER.info("CxFix: Air launcher unavailable: " + describe(e));
            return false;
        }
    }

    private static Object startWithMessage(ClassLoader loader, Project project, String projectPath, String prompt)
            throws ReflectiveOperationException {
        Class<?> workspaceIdClass = Class.forName(WORKSPACE_ID, false, loader);
        Class<?> profileClass = Class.forName(LAUNCH_PROFILE, false, loader);
        Class<?> entryPointClass = Class.forName(ENTRY_POINT, false, loader);
        Class<?> messageStartClass = Class.forName(MESSAGE_START, false, loader);
        Class<?> launcherClass = Class.forName(LAUNCHER, false, loader);

        Object launcher = Class.forName(LAUNCHER_KT, true, loader).getMethod("agentNewSessionLauncher").invoke(null);

        Object workspaceId = Class.forName(ADAPTERS_KT, true, loader)
                .getMethod("toBackendSessionWorkspaceIdOrNull", String.class).invoke(null, projectPath);
        if (workspaceId == null) {
            LOGGER.info("CxFix: Air launcher skipped: Air has no workspace for " + projectPath);
            return null;
        }

        Class<?> hostSettingsClass = Class.forName(HOST_SETTINGS, false, loader);
        Object profile = Class.forName(QUICK_START_KT, true, loader)
                .getMethod("resolveSessionFolderAgentQuickStartProfile$default", Project.class, hostSettingsClass, int.class, Object.class)
                .invoke(null, project, null, 2, null);
        if (profile == null) {
            LOGGER.info("CxFix: Air launcher skipped: Air returned no agent profile");
            return null;
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        Object entryPoint = Enum.valueOf((Class) entryPointClass, ENTRY_POINT_VALUE);

        Object messageStart = newMessageStart(messageStartClass, prompt);

        Method start = launcherClass.getMethod("startWithMessage", workspaceIdClass, String.class, profileClass,
                Project.class, entryPointClass, messageStartClass);
        return start.invoke(launcher, workspaceId, projectPath, profile, project, entryPoint, messageStart);
    }

    private static Object newMessageStart(Class<?> messageStartClass, String prompt) throws ReflectiveOperationException {
        for (Constructor<?> constructor : messageStartClass.getConstructors()) {
            if (constructor.getParameterCount() == 8) {
                return constructor.newInstance(prompt, prompt, null, null, false, null, MESSAGE_START_DEFAULTS_MASK, null);
            }
        }
        throw new NoSuchMethodException("AgentNewSessionMessageStart constructor with default parameters");
    }

    /** Polls the returned coroutine {@code Deferred} without blocking the EDT. */
    private static void awaitResult(ClassLoader loader, Object deferred, Consumer<Boolean> onResult, long deadline)
            throws ReflectiveOperationException {
        Method isCompleted = Class.forName(JOB, false, loader).getMethod("isCompleted");
        Method isCancelled = Class.forName(JOB, false, loader).getMethod("isCancelled");
        Method getCompleted = Class.forName(DEFERRED, false, loader).getMethod("getCompleted");
        poll(deferred, isCompleted, isCancelled, getCompleted, onResult, deadline);
    }

    private static void poll(Object deferred, Method isCompleted, Method isCancelled, Method getCompleted,
                             Consumer<Boolean> onResult, long deadline) {
        Timer timer = new Timer(POLL_MS, e -> {
            try {
                if (Boolean.TRUE.equals(isCompleted.invoke(deferred))) {
                    onResult.accept(!Boolean.TRUE.equals(isCancelled.invoke(deferred)) && launched(getCompleted.invoke(deferred)));
                    return;
                }
                if (System.currentTimeMillis() >= deadline) {
                    LOGGER.info("CxFix: Air launcher did not finish within " + TIMEOUT_MS + " ms");
                    onResult.accept(false);
                    return;
                }
                poll(deferred, isCompleted, isCancelled, getCompleted, onResult, deadline);
            } catch (ReflectiveOperationException | RuntimeException ex) {
                LOGGER.info("CxFix: could not read the Air launch result: " + describe(ex));
                onResult.accept(false);
            }
        });
        timer.setRepeats(false);
        timer.start();
    }

    private static boolean launched(Object launchResult) throws ReflectiveOperationException {
        Field launched = launchResult.getClass().getField("launched");
        boolean ok = launched.getBoolean(launchResult);
        if (!ok) {
            LOGGER.info("CxFix: Air reported the launch failed: " + launchResult);
        }
        return ok;
    }

    private static ClassLoader findAirClassLoader() {
        ActionManager actions = ActionManager.getInstance();
        for (String id : LOADER_ANCHOR_ACTIONS) {
            AnAction action = actions.getAction(id);
            if (action == null) {
                continue;
            }
            ClassLoader loader = action.getClass().getClassLoader();
            try {
                Class.forName(LAUNCHER_KT, false, loader);
                Class.forName(QUICK_START_KT, false, loader);
                return loader;
            } catch (ClassNotFoundException | LinkageError e) {
                LOGGER.debug("CxFix: Air action " + id + " does not see the launcher classes", e);
            }
        }
        return null;
    }

    private static String describe(Throwable t) {
        return t.getClass().getSimpleName() + ": " + t.getMessage();
    }
}
