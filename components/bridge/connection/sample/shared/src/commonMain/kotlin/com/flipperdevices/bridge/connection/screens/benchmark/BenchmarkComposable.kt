package com.flipperdevices.bridge.connection.screens.benchmark

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.Button
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkPriority
import com.flipperdevices.subghzstream.link.BenchAppStatus
import com.flipperdevices.subghzstream.link.BenchDataSource
import com.flipperdevices.subghzstream.link.BenchMessage
import com.flipperdevices.subghzstream.link.BenchStatus
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import java.util.Locale

private const val BYTES_IN_KILOBYTE = 1000.0
private const val SHORT_RUN_SEC = 10
private const val LONG_RUN_SEC = 60
private val DURATIONS_SEC = persistentListOf(SHORT_RUN_SEC, LONG_RUN_SEC)
private val LINK_TYPES = BenchLinkType.entries.toImmutableList()
private val SWITCH = persistentListOf(false, true)
private val PRIORITIES = persistentListOf(null, FSerialLinkPriority.BALANCED, FSerialLinkPriority.HIGH)

@Composable
fun BenchmarkComposable(
    state: BenchmarkState,
    onConfigChange: (BenchConfig) -> Unit,
    onInstall: () -> Unit,
    onRun: () -> Unit,
    onRunAll: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val config = state.config
    val isEnabled = !state.isRunning
    Column(modifier = modifier.padding(8.dp)) {
        InstallRow(state.appStatus, isEnabled, onInstall)
        OptionRow("Link", LINK_TYPES, config.linkType, isEnabled, BenchLinkType::toText) {
            onConfigChange(config.withLinkType(it))
        }
        OptionRow("Payload", config.linkType.payloadSizes, config.payloadSize, isEnabled, { "$it" }) {
            onConfigChange(config.copy(payloadSize = it))
        }
        OptionRow("Time", DURATIONS_SEC, config.durationSec, isEnabled, { "$it s" }) {
            onConfigChange(config.copy(durationSec = it))
        }
        OptionRow("Priority", PRIORITIES, config.priority, isEnabled, { it?.name ?: "As is" }) {
            onConfigChange(config.copy(priority = it))
        }
        val isRadioEnabled = isEnabled && config.source != BenchDataSource.LIVE
        OptionRow("Radio RX", SWITCH, config.isRadioOn, isRadioEnabled, { if (it) "On" else "Off" }) {
            onConfigChange(config.copy(radio = it))
        }
        OptionRow("Data", config.linkType.sources, config.source, isEnabled, BenchDataSource::toText) {
            onConfigChange(config.copy(source = it))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.isRunning) {
                Button(onClick = onStop) { Text("Stop") }
            } else {
                Button(onClick = onRun) { Text("Run") }
                Button(onClick = onRunAll) { Text("Run all payloads") }
            }
        }
        Text(modifier = Modifier.padding(vertical = 8.dp), text = state.status)
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(state.results) { BenchResultComposable(it) }
        }
    }
}

@Composable
private fun InstallRow(
    status: BenchAppStatus,
    isEnabled: Boolean,
    onInstall: () -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(modifier = Modifier.weight(1f), text = "bt_bench on Flipper: ${status.text}")
        Button(
            onClick = onInstall,
            enabled = isEnabled && status != BenchAppStatus.UP_TO_DATE && status != BenchAppStatus.UNKNOWN
        ) {
            Text("Install bt_bench")
        }
    }
}

@Composable
private fun <T> OptionRow(
    title: String,
    options: ImmutableList<T>,
    selected: T,
    isEnabled: Boolean,
    toText: (T) -> String,
    onSelect: (T) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(modifier = Modifier.weight(1f), text = title)
        options.forEach { option ->
            if (option == selected) {
                Button(onClick = {}, enabled = isEnabled) { Text(toText(option)) }
            } else {
                OutlinedButton(onClick = { onSelect(option) }, enabled = isEnabled) {
                    Text(toText(option))
                }
            }
        }
    }
}

@Composable
private fun BenchResultComposable(result: BenchResult) {
    val config = result.config
    val stats = result.stats
    val link = result.link
    val end = result.end
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .border(1.dp, Color.Gray)
            .padding(8.dp)
    ) {
        val verdict = when (result.isPassed) {
            true -> " PASS"
            false -> " FAIL"
            null -> ""
        }
        Text("${stats.bytesPerSecond.toKiloBytes()} kB/s$verdict")
        Text(
            "${config.linkType.toText()}, ${config.payloadSize} B, ${config.durationSec} s, " +
                "radio ${if (config.isRadioOn) "on" else "off"}, ${config.source.toText()}"
        )
        Text(
            "MTU ${link?.mtu}, PHY ${link?.txPhy}/${link?.rxPhy}, " +
                "priority ${link?.requestedPriority ?: "not requested"}"
        )
        Text(
            "${stats.packets} packets, missing ${stats.missing}, reordered ${stats.reordered}, " +
                "duplicated ${stats.duplicated}, corrupted ${stats.corrupted}"
        )
        Text("Jitter: median ${stats.jitterMedianMs} ms, p99 ${stats.jitterP99Ms} ms")
        result.live?.let { BenchLiveComposable(it, end) }
        if (end == null) {
            Text("No final report from Flipper")
        } else {
            Text(
                "Flipper: status ${BenchStatus.describe(end.status)}, slowest send ${end.maxSendMs} ms, " +
                    "max lag ${end.maxLagMs} ms, radio samples ${end.radioSamples}, overruns ${end.radioOverruns}, " +
                    "send failures ${end.sendFailures}, free heap ${end.freeHeap} B"
            )
        }
    }
}

@Composable
private fun BenchLiveComposable(live: BenchLiveReport, end: BenchMessage.End?) {
    Text(
        "Live: ${live.samples} samples in ${live.airtimeMs} ms, average ${live.samplesPerSecond}/s, " +
            "busiest second ${live.busiestSecond}"
    )
    Text(
        "Gaps ${live.gaps} (${live.lostInGaps} samples), dropped ${end?.liveDropped ?: "unknown"}, " +
            "buffer fill ${end?.liveMaxFill ?: "unknown"}, " +
            "count and CRC ${if (live.isStreamIntact) "match" else "DON'T MATCH"}"
    )
    Text("Saved to ${live.file ?: "nowhere, see the log"}")
}

private fun BenchDataSource.toText(): String = when (this) {
    BenchDataSource.PATTERN -> "Pattern"
    BenchDataSource.REPLAY -> "Replay"
    BenchDataSource.LIVE -> "Live"
}

private fun BenchLinkType.toText(): String = when (this) {
    BenchLinkType.RPC -> "RPC"
    BenchLinkType.NOTIFY -> "Notify"
}

internal fun Long.toKiloBytes(): String = String.format(Locale.ROOT, "%.2f", this / BYTES_IN_KILOBYTE)
