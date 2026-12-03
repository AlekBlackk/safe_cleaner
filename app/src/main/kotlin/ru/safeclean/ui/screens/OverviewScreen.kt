package ru.safeclean.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ru.safeclean.app.R
import ru.safeclean.ui.components.StorageGauge
import ru.safeclean.ui.components.formatBytes

@Composable
internal fun OverviewScreen(
    volume: VolumeState, refresh: () -> Unit, sourceCount: Int, openHistory: () -> Unit, openInventory: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.background, contentColor = colors.onBackground) {
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(painterResource(R.drawable.ic_safeclean), contentDescription = null,
                        modifier = Modifier.size(32.dp), tint = androidx.compose.ui.graphics.Color.Unspecified)
                    Text(stringResource(R.string.overview), style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurfaceVariant)
                }
                Surface(shape = RoundedCornerShape(24.dp), color = colors.surface) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.internal_storage), modifier = Modifier.align(Alignment.Start),
                            style = MaterialTheme.typography.titleLarge)
                        when (volume) {
                            VolumeState.Loading -> VolumeMessage(stringResource(R.string.loading))
                            VolumeState.Unavailable -> VolumeMessage(stringResource(R.string.read_error))
                            is VolumeState.Ready -> {
                                StorageGauge(volume.capacity)
                                Spacer(Modifier.height(16.dp))
                                HorizontalDivider(color = colors.outlineVariant)
                                Spacer(Modifier.height(16.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Metric(stringResource(R.string.used), formatBytes(volume.capacity.usedBytes), Modifier.weight(1f))
                                    Metric(stringResource(R.string.total), formatBytes(volume.capacity.totalBytes), Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
                Text(stringResource(R.string.scope), style = MaterialTheme.typography.titleLarge)
                Surface(shape = RoundedCornerShape(16.dp), color = colors.surface) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(if (sourceCount == 0) "Источники ещё не выбраны" else "Выбрано источников: $sourceCount",
                            style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = openInventory) { Text("Перейти к сканированию") }
                        TextButton(onClick = openHistory) { Text("История и корзина") }
                    }
                }
                Button(onClick = refresh, enabled = volume != VolumeState.Loading,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text(stringResource(R.string.refresh))
                }
            }
        }
    }
}

@Composable
private fun VolumeMessage(message: String) {
    Box(Modifier.fillMaxWidth().heightIn(min = 256.dp), contentAlignment = Alignment.Center) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Metric(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
    }
}
