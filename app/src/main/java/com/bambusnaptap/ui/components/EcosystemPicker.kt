// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bambusnaptap.R
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular

@Composable
fun EcosystemChip(ecosystem: PrinterEcosystem, onClick: (() -> Unit)? = null) {
    val colors = HarmonyTheme.colors
    val action = stringResource(R.string.protocol_picker)
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(colors.infoTint)
            .then(if (onClick == null) Modifier else Modifier.clickable(
                role = Role.Button, onClickLabel = action, onClick = onClick,
            ))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(ecosystem.badgeRes),
            style = MaterialTheme.typography.titleSmall.tabular(),
            color = colors.infoText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (onClick != null) Icon(Icons.Default.KeyboardArrowDown, null, tint = colors.infoText)
    }
}

@Composable
fun EcosystemSetting(ecosystem: PrinterEcosystem, onClick: () -> Unit) {
    Column {
        HarmonySubHeader(stringResource(R.string.protocol_title))
        HarmonyCard(onClick = onClick) {
            Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                ProtocolLabel(ecosystem, Modifier.weight(1f))
                Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.protocol_picker))
            }
        }
    }
}

@Composable
private fun ProtocolLabel(ecosystem: PrinterEcosystem, modifier: Modifier) {
    val colors = HarmonyTheme.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                stringResource(ecosystem.displayNameRes),
                style = MaterialTheme.typography.titleMedium.tabular(),
                color = colors.textPrimary,
            )
            StatusPill(stringResource(ecosystem.chipFamily.badgeRes), BadgeTone.INFO)
        }
        Text(
            stringResource(ecosystem.descriptionRes),
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = colors.textSecondary,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EcosystemPicker(
    selected: PrinterEcosystem,
    onSelect: (PrinterEcosystem) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = HarmonyTheme.colors.sheet,
        contentColor = HarmonyTheme.colors.textPrimary,
        tonalElevation = 0.dp,
    ) {
        HarmonySheetHeader(
            title = stringResource(R.string.protocol_picker),
            onClose = onDismiss,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        LazyColumn(
            modifier = Modifier.selectableGroup(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            for (open in listOf(false, true)) {
                item {
                    Column {
                        HarmonySubHeader(stringResource(if (open) R.string.protocol_open else R.string.protocol_brands))
                        HarmonyCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                            PrinterEcosystem.entries.filter { it.isOpenStandard == open }.forEachIndexed { index, protocol ->
                                if (index > 0) HarmonyHairlineDivider()
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                        .selectable(
                                            selected = selected == protocol,
                                            role = Role.RadioButton,
                                            onClick = { onSelect(protocol) },
                                        )
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ProtocolLabel(protocol, Modifier.weight(1f))
                                    RadioButton(selected = selected == protocol, onClick = null)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
