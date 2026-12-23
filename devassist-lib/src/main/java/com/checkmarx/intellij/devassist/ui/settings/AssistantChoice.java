package com.checkmarx.intellij.devassist.ui.settings;

import com.checkmarx.intellij.devassist.aiagents.AiAgent;
import com.checkmarx.intellij.devassist.selfhealing.SelfHealingPluginManager;
import org.jetbrains.annotations.Nullable;

/**
 * An entry of the AI assistant dropdown: the chat the Fix with AI prompt goes to, and the agent whose Dev Assist
 * plugin the install link installs. GitHub Copilot has no Self-Healing agent.
 */
enum AssistantChoice {

    COPILOT(AiAgent.GITHUB_COPILOT, null, ""),
    JETBRAINS_CLAUDE(AiAgent.JETBRAINS_AI_ASSISTANT, SelfHealingPluginManager.Agent.CLAUDE, " - Claude"),
    JETBRAINS_CODEX(AiAgent.JETBRAINS_AI_ASSISTANT, SelfHealingPluginManager.Agent.CODEX, " - Codex");

    final AiAgent agent;
    final @Nullable SelfHealingPluginManager.Agent selfHealingAgent;
    private final String labelSuffix;

    AssistantChoice(AiAgent agent, @Nullable SelfHealingPluginManager.Agent selfHealingAgent, String labelSuffix) {
        this.agent = agent;
        this.selfHealingAgent = selfHealingAgent;
        this.labelSuffix = labelSuffix;
    }

    String label() {
        return agent.getDropdownLabel() + labelSuffix;
    }

    /** The choice with this label; a plain agent name selects that agent's first choice, an unknown label Copilot. */
    static AssistantChoice fromLabel(@Nullable String label) {
        for (AssistantChoice choice : values()) {
            if (choice.label().equalsIgnoreCase(label)) {
                return choice;
            }
        }
        return of(AiAgent.fromAgentName(label), null);
    }

    /** The choice for a saved agent and saved Self-Healing agent name; Claude when none was saved. */
    static AssistantChoice of(AiAgent agent, @Nullable String selfHealingAgent) {
        if (agent != AiAgent.JETBRAINS_AI_ASSISTANT) {
            return COPILOT;
        }
        return SelfHealingPluginManager.Agent.CODEX.name().equalsIgnoreCase(selfHealingAgent) ? JETBRAINS_CODEX : JETBRAINS_CLAUDE;
    }
}
