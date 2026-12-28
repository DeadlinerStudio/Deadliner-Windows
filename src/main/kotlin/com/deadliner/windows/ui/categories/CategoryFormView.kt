package com.deadliner.windows.ui.categories

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CategoryCommands
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.ui.components.*

data class CategoryForm(
    val id: String? = null,
    val name: String = "",
    val iconKey: String = Tokens.CategoryIcons.default,
    val colorHex: String = Tokens.CategoryColors.default,
) {
    val isValid: Boolean get() = name.trimSwift().isNotEmpty()

    companion object {
        fun from(category: CategoryItem) = CategoryForm(category.id, category.name, category.iconKey, category.colorHex)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryFormView(
    form: CategoryForm,
    onFormChange: (CategoryForm) -> Unit,
    modifier: Modifier = Modifier,
    errorMessage: String? = null,
    nameFocus: FocusRequester? = null,
) {
    val t = LocalPalette.current
    GroupedForm(modifier.fillMaxSize()) {
        FormGroup(footer = errorMessage, footerColor = t.error) {
            FormRow {
                DeadlinerTextField(form.name, { onFormChange(form.copy(name = it)) },
                    Modifier.fillMaxWidth().semantics { contentDescription = tr("名称") },
                    placeholder = tr("分类名称"), look = TextFieldLook.PLAIN, focusRequester = nameFocus)
            }
        }
        FormGroup(header = tr("颜色")) {
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = FormMetrics.rowPadding, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (hex in CategoryCommands.COLORS) {
                    ColorSwatch(hex, form.colorHex.equals(hex, ignoreCase = true), { onFormChange(form.copy(colorHex = hex)) })
                }
            }
        }
        FormGroup(header = tr("图标")) {
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = FormMetrics.rowPadding, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (key in CategoryCommands.ICON_KEYS) {
                    val chosen = form.iconKey == key
                    // Mac `.buttonStyle(.plain)` + `.contentShape(Circle())`（CategoryManagerSheet.swift:177-185）：悬停、按下都不画底色。
                    // 键盘焦点照 Windows 画圆形焦点框（同 [ColorSwatch]：圆外 1–3）。
                    val source = remember { MutableInteractionSource() }
                    val focused by source.collectIsFocusedAsState()
                    Box(
                        Modifier.size(34.dp)
                            .focusVisual(focused, t.onSurface, 17.dp)
                            .clip(CircleShape)
                            .background(if (chosen) categoryColor(form.colorHex, t.primary) else t.fieldBg)
                            .clickable(source, indication = null, role = Role.Button) { onFormChange(form.copy(iconKey = key)) }
                            .semantics { contentDescription = key; selected = chosen },
                        contentAlignment = Alignment.Center,
                    ) {
                        SymbolIcon(CategoryIcons.icon(key), 13f, if (chosen) Color.White else t.onSurface)
                    }
                }
            }
        }
    }
}

@Composable
internal fun CategorySaveButtons(onCancel: () -> Unit, onSave: () -> Unit, canSave: Boolean) {
    StandardButton(tr("取消"), onCancel, minWidth = DialogButtonMinWidth)
    AccentButton(tr("保存"), onSave, enabled = canSave, minWidth = DialogButtonMinWidth)
}
