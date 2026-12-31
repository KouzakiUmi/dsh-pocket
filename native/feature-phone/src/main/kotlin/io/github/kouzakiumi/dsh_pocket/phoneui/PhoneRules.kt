package io.github.kouzakiumi.dsh_pocket.phoneui

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

private fun L10n.label(rule: AppRule) = when (rule) {
    AppRule.Deny -> phoneAppRuleDeny
    AppRule.Confirm -> phoneAppRuleConfirm
    AppRule.Normal -> phoneAppRuleNormal
}

internal fun L10n.label(mode: Confirmation) = when (mode) {
    Confirmation.Ask -> phoneConfirmAsk
    Confirmation.Task -> phoneConfirmTask
    Confirmation.Always -> phoneConfirmAlways
}

internal fun L10n.label(item: Restriction) = when (item) {
    Restriction.System -> phoneUnlockSystem
    Restriction.Secrets -> phoneUnlockSecrets
    Restriction.OwnApp -> phoneUnlockOwnApp
}

@Composable
internal fun Choice(
    title: String, checked: Boolean, enabled: Boolean, tag: String, hint: String? = null, choose: () -> Unit,
) {
    DshSettingsRow(
        title, Modifier.testTag(tag), subtitle = hint, enabled = enabled,
        onClick = { if (!checked) choose() }, showChevron = false,
        trailing = { RadioButton(selected = checked, enabled = enabled, onClick = null) },
    )
}

internal fun LazyListScope.rules(scope: PhoneScope, policies: Policies): Unit = with(scope) {
    item("add", "add") {
        var adding by remember(policies, state.resumed) { mutableStateOf(false) }
        DshSettingsSection(title = strings.phoneAppRulesSubtitle) {
            DshSettingsRow(strings.phoneAppRulesAdd, Modifier.testTag("phone-rule-add"), enabled = idle,
                subtitle = strings.phoneAppRulesAddHint, onClick = { adding = true })
        }
        if (adding) AddPackage(false, policies) { adding = false }
    }
    val grouped = policies.packages(state.retained).groupBy(policies::rule)
    for (rule in AppRule.entries) {
        val packages = grouped[rule].orEmpty()
        if (packages.isEmpty()) continue
        items(packages, key = { "package-$it" }, contentType = { "package" }) { pkg ->
            var picker by remember(policies, state.resumed) { mutableStateOf(false) }
            with(strings) {
                val default = policies.defaults.rule(pkg)
                val details = listOfNotNull(
                    pkg.takeIf { policies.label(pkg) != pkg },
                    label(rule),
                    if (default != rule && default != AppRule.Normal) phoneAppRuleDefault(label(default)) else null,
                )
                val title = if (packages.first() == pkg) {
                    if (rule == AppRule.Normal) phoneAppRulesChanged else label(rule)
                } else null
                DshSettingsSection(title = title) {
                    DshSettingsRow(policies.label(pkg),
                        subtitle = details.joinToString(" · "), danger = rule == AppRule.Deny,
                        enabled = idle, onClick = { picker = true })
                }
                if (picker) PhoneDialog(policies.label(pkg), commonCancel, { picker = false }) {
                    Text(pkg)
                    AppRule.entries.forEach { candidate ->
                        Choice(label(candidate), rule == candidate, idle, "rule-choice-${candidate.name}", when (candidate) {
                            AppRule.Deny -> phoneAppRuleDenyHint
                            AppRule.Confirm -> phoneAppRuleConfirmHint
                            AppRule.Normal -> phoneAppRuleNormalHint
                        }) {
                            picker = false
                            policy(PolicyEdit.Rule(pkg, candidate))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneScope.AddPackage(allow: Boolean, policies: Policies, dismiss: () -> Unit): Unit = with(strings) {
    var pkg by remember { mutableStateOf("") }
    var rule by remember { mutableStateOf(AppRule.Deny) }
    val name = pkg.trim()
    val change = if (allow) PolicyEdit.Allow(name, true) else PolicyEdit.Rule(name, rule)
    val valid = validPackage(name) && policies.allows(change, false)
    PhoneDialog(if (allow) phoneAlwaysAllowAdd else phoneAppRulesAdd, commonCancel, dismiss, commonAdd,
        unsaved = strings.takeIf { pkg.isNotEmpty() || rule != AppRule.Deny },
        enabled = valid && idle, onConfirm = { dismiss(); policy(change) }) {
        OutlinedTextField(
            value = pkg, onValueChange = { pkg = it }, singleLine = true,
            modifier = Modifier.testTag("phone-package"),
            label = { Text(phoneAppRulesPackage) },
            supportingText = { Text(phoneAppRulesPackageHint) },
            isError = name.isNotEmpty() && !valid,
        )
        if (!allow) listOf(AppRule.Deny, AppRule.Confirm).forEach {
            Choice(label(it), rule == it, true, "add-choice-${it.name}") { rule = it }
        }
    }
}

internal fun LazyListScope.alwaysAllow(scope: PhoneScope, policies: Policies): Unit = with(scope) {
    item("always", "switch") {
        DshSettingsSection(footer = strings.phoneAlwaysAllowWarning) {
            DshSettingsSwitchRow(strings.phoneAlwaysAllowTitle, policies.alwaysAllowEnabled,
                { policy(PolicyEdit.Always(it)) }, Modifier.testTag("phone-always"),
                subtitle = strings.phoneAlwaysAllowSwitchHint, enabled = idle)
        }
    }
    if (policies.alwaysAllowEnabled) {
        item("always-add", "add") {
            var adding by remember(policies, state.resumed) { mutableStateOf(false) }
            DshSettingsSection {
                if (policies.alwaysAllowPackages.isEmpty()) DshSettingsRow(strings.phoneAlwaysAllowEmpty)
                DshSettingsRow(strings.phoneAlwaysAllowAdd, Modifier.testTag("phone-allow-add"),
                    enabled = idle, onClick = { adding = true })
            }
            if (adding) AddPackage(true, policies) { adding = false }
        }
        items(policies.alwaysAllowPackages.distinct(), key = { "allow-$it" }, contentType = { "allow" }) { pkg ->
            DshSettingsSection {
                DshSettingsRow(policies.label(pkg), subtitle = pkg.takeIf { policies.label(pkg) != it })
                DshSettingsRow(strings.phoneAlwaysAllowRemove,
                    danger = true, enabled = idle, showChevron = false, onClick = { policy(PolicyEdit.Allow(pkg, false)) })
            }
        }
    }
}

internal fun LazyListScope.confirmation(scope: PhoneScope, policies: Policies): Unit = with(scope) {
    item("mode", "radio") {
        with(strings) {
            DshSettingsSection {
                Confirmation.entries.forEach { mode ->
                    Choice(label(mode), policies.confirmation == mode, idle, "phone-confirm-${mode.wire}", when (mode) {
                        Confirmation.Ask -> phoneConfirmAskHint
                        Confirmation.Task -> phoneConfirmTaskHint
                        Confirmation.Always -> phoneConfirmAlwaysHint
                    }) { policy(PolicyEdit.Confirm(mode)) }
                }
            }
        }
    }
    item("ownership", "info") {
        with(strings) {
            DshSettingsSection(title = phoneYoursTitle) {
                Restriction.entries.filterNot { it in policies.lifted }.forEach {
                    Paragraph(when (it) {
                        Restriction.System -> phoneYoursSystem
                        Restriction.Secrets -> phoneYoursSecrets
                        Restriction.OwnApp -> phoneYoursOwnApp
                    })
                }
                Paragraph(phoneYoursDenyList)
                Link(PhonePage.Rules)
                Link(PhonePage.Restrictions)
            }
        }
    }
}

internal fun LazyListScope.restrictions(scope: PhoneScope, current: PhoneSnapshot): Unit = with(scope) {
    item("restrictions", "switches") {
        with(strings) {
            DshSettingsSection(title = phoneUnlockSubtitle, footer = phoneUnlockFootnote) {
                if (current.status.busy) Paragraph(phoneUnlockBusy, danger = true)
                Restriction.entries.forEach { item ->
                    val enabled = item in current.policies.lifted
                    DshSettingsSwitchRow(label(item), enabled, { policy(PolicyEdit.Lift(item, it)) },
                        Modifier.testTag("phone-unlock-${item.wire}"),
                        enabled = idle && (enabled || !current.status.busy),
                        subtitle = when (item) {
                            Restriction.System -> phoneUnlockSystemHint
                            Restriction.Secrets -> phoneUnlockSecretsHint
                            Restriction.OwnApp -> phoneUnlockOwnAppHint
                        })
                }
                DshSettingsRow(phoneUnlockBanks, subtitle = phoneUnlockBanksHint, onClick = { go(PhonePage.Rules) })
            }
        }
    }
}

@Composable
internal fun PhoneScope.RiskDialog(pending: PhoneChange): Unit = with(strings) {
    val cancel = model::dismiss
    val accept = { model.confirm(pending, strings) }
    val enabled = state.canSubmit(pending)
    when (pending) {
        is PhoneChange.SelectOperator -> {
            val choice = pending.choice
            DshHoldToConfirmDialog(
                phoneOperatorModelTitle,
                "${choice.provider} / ${choice.model}\n${choice.destination}\n\n" +
                    phoneUnlockOwnAppRisk2 + "\n" + phoneDisclosureStopBody + "\n\n" + phoneUnlockHoldHint,
                phoneUnlockHold, phoneUnlockHoldHint, commonCancel, accept, cancel,
                enabled = enabled && local, holdDurationMs = 1500L, confirmButtonTag = "phone-operator-hold",
            )
        }
        is PhoneChange.Policy -> when (val edit = pending.edit) {
            is PolicyEdit.Lift -> LiftWarning(edit.item, cancel, accept, enabled)
            is PolicyEdit.Confirm -> PhoneDialog(phoneConfirmAlwaysTitle, commonCancel, cancel,
                riskConfirmAlwaysAction, enabled, accept, danger = true) {
                    Text(phoneConfirmAlwaysBody)
                    AskGuideLink(GuideTopic.PhoneAlways, riskAskAi, cancel)
                }
            is PolicyEdit.Rule -> {
                val fromDeny = pending.before.rule(edit.pkg) == AppRule.Deny
                val app = pending.before.label(edit.pkg)
                PhoneDialog(if (fromDeny) phoneAppRulesLoosenTitle(app) else phoneAppRulesSkipStepsTitle(app),
                    commonCancel, cancel, phoneAppRulesAcceptRisk, enabled, accept, danger = true) {
                    Text(edit.pkg)
                    Text(if (fromDeny) phoneAppRulesLoosenBody else phoneAppRulesSkipStepsBody)
                    AskGuideLink(GuideTopic.AppRules, riskAskAi, cancel)
                }
            }
            is PolicyEdit.Always, is PolicyEdit.Allow -> PhoneDialog(
                phoneAlwaysAllowTitle, commonCancel, cancel, phoneAlwaysAllowConfirm, enabled, accept, danger = true,
            ) {
                if (edit is PolicyEdit.Allow) Text(edit.pkg)
                Text(phoneAlwaysAllowWarning)
            }
            else -> Unit
        }
        is PhoneChange.Shell -> PhoneDialog(androidShellRiskTitle, commonCancel, cancel,
            androidShellRiskAction, enabled, accept, danger = true) {
            Text(if (pending.backend == "adb") androidShellAdb else "Shizuku")
            Text(androidShellRiskBody)
        }
        PhoneChange.PrepareRoot, is PhoneChange.Mode -> PhoneDialog(phonePrivilegedRootRiskTitle,
            commonCancel, cancel, phonePrivilegedRootPrepare, enabled, accept, danger = true) {
            Text(phonePrivilegedRootRiskBody)
        }
        is PhoneChange.Restore -> PhoneDialog(a11yRestoreTitle, commonCancel, cancel,
            a11yRestoreGrant, enabled, accept, danger = true) {
            Text(a11yRestoreNotice)
            Text(a11yRestoreForceStop)
            if (pending.expectedPath == "root") Text(a11yRestoreRootNote)
        }
        else -> Unit
    }
}

@Composable
private fun L10n.LiftWarning(item: Restriction, cancel: () -> Unit, accept: () -> Unit, enabled: Boolean) {
    val title = when (item) {
        Restriction.System -> phoneUnlockConfirmSystemTitle
        Restriction.Secrets -> phoneUnlockConfirmSecretsTitle
        Restriction.OwnApp -> phoneUnlockConfirmOwnAppTitle
    }
    var hold by remember(item) { mutableStateOf(false) }
    if (hold) {
        DshHoldToConfirmDialog(
            title, phoneUnlockHoldHint, phoneUnlockHold, phoneUnlockHoldHint, commonCancel, accept, cancel,
            enabled = enabled, holdDurationMs = 1500L, confirmButtonTag = "phone-lift-hold",
        )
    } else {
        PhoneDialog(title, commonCancel, cancel, commonContinue, enabled, { hold = true }, danger = true) {
            Text(phoneUnlockCanTitle)
            val examples = when (item) {
                Restriction.System -> listOf(phoneUnlockSystemCan1, phoneUnlockSystemCan2, phoneUnlockSystemCan3)
                Restriction.Secrets -> listOf(phoneUnlockSecretsCan1, phoneUnlockSecretsCan2, phoneUnlockSecretsCan3)
                Restriction.OwnApp -> listOf(phoneUnlockOwnAppCan1, phoneUnlockOwnAppCan2)
            }
            examples.forEach { Text("• $it") }
            Text(phoneUnlockRiskTitle)
            val risk = when (item) {
                Restriction.System -> listOf(phoneUnlockSystemRisk1, phoneUnlockSystemRisk2)
                Restriction.Secrets -> listOf(phoneUnlockSecretsRisk1, phoneUnlockSecretsRisk2)
                Restriction.OwnApp -> listOf(phoneUnlockOwnAppRisk1, phoneUnlockOwnAppRisk2)
            }
            risk.forEach { Text("• $it") }
            Text(phoneUnlockDisclaimerTitle)
            listOf(phoneUnlockDisclaimer1, phoneUnlockDisclaimer2, phoneUnlockDisclaimer3,
                phoneUnlockDisclaimer4, phoneUnlockDisclaimer5).forEach { Text("• $it") }
        }
    }
}
