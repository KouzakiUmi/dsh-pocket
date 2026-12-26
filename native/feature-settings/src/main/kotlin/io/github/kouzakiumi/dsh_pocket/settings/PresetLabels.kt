package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** Keep the same official module and group names as the shipped preset editor. */
internal fun PresetRow.label(s: L10n): String {
    val label = if (module == "cordis:group") {
        when (id) {
            "planning", "compaction", "delegation", "persistent-shell" -> id
            else -> children.firstOrNull()
        }
    } else module
    return when (label) {
        "@deepseek-ai/dsh-agent-instructions" -> s.featuresModuleInstructions
        "@deepseek-ai/dsh-time-context" -> s.featuresModuleTime
        "@deepseek-ai/dsh-tool-bash" -> s.featuresModuleBash
        "@deepseek-ai/dsh-tool-bash-persistent" -> s.featuresModulePersistentBash
        "@deepseek-ai/dsh-tool-pwsh" -> s.featuresModulePowerShell
        "@deepseek-ai/dsh-tool-fs" -> s.featuresModuleFiles
        "@deepseek-ai/dsh-tool-fs-search" -> s.featuresModuleFileSearch
        "@deepseek-ai/dsh-tool-jobs" -> s.featuresModuleJobs
        "@deepseek-ai/dsh-tool-schedule" -> s.featuresModuleSchedule
        "@deepseek-ai/dsh-skill-filesystem" -> s.featuresModuleLocalSkills
        "@deepseek-ai/dsh-tool-skill" -> s.featuresModuleSkillTool
        "@deepseek-ai/dsh-command-goal" -> s.featuresModuleGoalCommand
        "@deepseek-ai/dsh-tool-goal" -> s.featuresModuleGoalTool
        "@deepseek-ai/dsh-plan-mode" -> s.featuresModulePlan
        "@deepseek-ai/dsh-compaction-basic" -> s.featuresModuleCompaction
        "@deepseek-ai/dsh-command-compact" -> s.featuresModuleCompactCommand
        "@deepseek-ai/dsh-tool-ask-user" -> s.featuresModuleAskUser
        "@deepseek-ai/dsh-tool-todo" -> s.featuresModuleTodo
        "@deepseek-ai/dsh-tool-web" -> s.featuresModuleWeb
        "@deepseek-ai/dsh-tool-present" -> s.featuresModulePresent
        "@deepseek-ai/dsh-tool-cordis" -> s.featuresModuleCordis
        "@deepseek-ai/dsh-tool-subagent" -> s.featuresModuleSubagent
        "@deepseek-ai/dsh-tool-subagent-control" -> s.featuresModuleSubagentControl
        "@deepseek-ai/dsh-tool-workflow" -> s.featuresModuleWorkflow
        "@deepseek-ai/dsh-plugin-manager/tools" -> s.featuresModulePluginManager
        "@deepseek-ai/dsh-plugin-market/tools" -> s.featuresModulePluginMarket
        "@deepseek-ai/dsh-agent-tool-presentation" -> s.featuresModuleToolCalls
        "@deepseek-ai/dsh-terminal" -> s.featuresModuleTerminal
        "@deepseek-ai/dsh-persona" -> s.featuresModulePersona
        "planning" -> s.featuresModulePlan
        "compaction" -> s.featuresModuleCompaction
        "delegation" -> s.featuresGroupDelegation
        "persistent-shell" -> s.featuresGroupTerminal
        else -> id
    }
}
