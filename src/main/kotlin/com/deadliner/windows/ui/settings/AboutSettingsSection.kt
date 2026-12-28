package com.deadliner.windows.ui.settings

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.core.AppIdentity
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.LocalPlatformFonts
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.components.FormDivider
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.FormLabeledRow

@Composable
fun AboutSettingsSection(model: AppModel) {
    val t = LocalPalette.current
    FormGroup(header = tr("关于")) {
        FormLabeledRow(tr("版本")) {
            Text(AppIdentity.VERSION, style = DeadlinerType.body, color = t.onSurfaceVariant)
        }
        FormDivider()
        FormLabeledButtonRow(tr("新手引导")) {
            StandardButton(tr("重新显示"), model::replayOnboarding, height = 24.dp)
        }
        FormDivider()
        FormLabeledRow(tr("Core")) {
            SelectionContainer {
                Text(DesktopCoreContainer.coreVersion, style = DeadlinerType.callout.copy(fontFamily = LocalPlatformFonts.current.mono),
                    color = t.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
        }
    }
}

