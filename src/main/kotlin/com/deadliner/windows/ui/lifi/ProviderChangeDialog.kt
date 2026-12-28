package com.deadliner.windows.ui.lifi

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ai.AiServiceSettings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonRole

/** Only a validated service address is shown here. Neither the old nor the new API key enters the dialog. */
@Composable
internal fun ProviderChangeDialog(address: String, monthly: Boolean, onDismiss: () -> Unit, onSave: () -> Unit) {
    val endpoint = AiServiceSettings.normalizeAddress(address)
    if (!AiServiceSettings.isHttpsUrl(endpoint)) return
    val policy = tr(if (monthly) "lifi.monthlyOn" else "lifi.monthlyOff")
    ConfirmDialog(
        title = tr("lifi.providerTitle"),
        message = listOf(endpoint, tr("lifi.providerNotice"), policy).joinToString("\n\n"),
        buttons = listOf(
            DialogButton(tr("lifi.providerSave"), DialogButtonRole.DEFAULT, onClick = onSave),
            DialogButton(tr("取消"), DialogButtonRole.CANCEL),
        ),
        onDismissRequest = onDismiss,
        width = 520.dp,
    )
}
