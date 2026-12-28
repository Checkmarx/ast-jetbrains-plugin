package com.checkmarx.intellij.devassist.selfhealing;

import com.checkmarx.intellij.common.resources.Resource;

import java.util.Arrays;
import java.util.List;

/**
 * An AI agent that runs in JetBrains Air and hosts the Checkmarx Dev Assist plugin ({@code cx-devassist}), which
 * enforces Self-Healing through hooks. All agents read the same JetBrains onboarding file, so supporting another
 * agent means implementing this interface and registering it in {@link SelfHealingPluginManager}.
 */
public interface SelfHealingAssistant {

    /** The marketplace and plugin, as published in Checkmarx/cx-agentic-ai. */
    String MARKETPLACE_SOURCE = "Checkmarx/cx-agentic-ai";
    String PLUGIN_REF = "cx-devassist@cx-devassist-marketplace";
    String PLUGIN_KEY_PREFIX = "cx-devassist@";

    /** The name shown to the user. */
    String getName();

    /** The CLI executable names to look for, in order of preference. */
    List<String> getExecutables(boolean windows);

    /** The text shown after the plugin was installed: what to do to start using it. */
    Resource getInstalledMessage();

    /** True when the agent has an enabled cx-devassist plugin installed. Reads local files only; never throws. */
    boolean isPluginInstalled();

    /** The CLI arguments that install the plugin. The last command decides; failures before it are tolerated. */
    default List<List<String>> getInstallCommands() {
        return Arrays.asList(
                Arrays.asList("plugin", "marketplace", "add", MARKETPLACE_SOURCE),
                Arrays.asList("plugin", "install", PLUGIN_REF));
    }
}
