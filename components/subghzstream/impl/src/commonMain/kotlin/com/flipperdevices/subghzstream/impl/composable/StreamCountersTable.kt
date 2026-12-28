package com.flipperdevices.subghzstream.impl.composable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.flipperdevices.core.ui.theme.LocalPalletV2
import com.flipperdevices.core.ui.theme.LocalTypography
import com.flipperdevices.subghzstream.impl.session.StreamProgress
import com.flipperdevices.subghzstream.impl.validator.StreamCounters
import flipperapp.components.subghzstream.impl.generated.resources.Res
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_damaged_packets
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_data
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_data_value
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_duration
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_loss
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_lost_on_flipper
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_lost_over_bluetooth
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_missing_packets
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_no_loss
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_overruns
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_rate
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_rate_value
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_repeated_packets
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_samples
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * @param isFinished current speed makes no sense after the end and the verdict is shown instead of loss
 */
@Composable
internal fun StreamCountersTable(
    progress: StreamProgress,
    isFinished: Boolean,
    modifier: Modifier = Modifier
) {
    val counters = progress.counters
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!isFinished) {
            Text(
                text = stringResource(
                    if (counters.hasLoss) Res.string.subghzstream_loss else Res.string.subghzstream_no_loss
                ),
                style = LocalTypography.current.bodyM14,
                color = if (counters.hasLoss) {
                    LocalPalletV2.current.text.semantic.danger
                } else {
                    LocalPalletV2.current.text.semantic.success
                }
            )
        }
        CounterRow(Res.string.subghzstream_duration, formatDuration(progress.durationMs))
        CounterRow(Res.string.subghzstream_samples, formatCount(counters.samples))
        if (!isFinished) {
            CounterRow(
                Res.string.subghzstream_rate,
                stringResource(Res.string.subghzstream_rate_value, formatCount(progress.samplesPerSecond))
            )
            CounterRow(
                Res.string.subghzstream_data,
                stringResource(Res.string.subghzstream_data_value, formatKiloBytes(progress.bytesPerSecond))
            )
        }
        LossRows(counters)
    }
}

/**
 * Samples are always shown, details only if there is something to explain
 */
@Composable
private fun LossRows(counters: StreamCounters) {
    CounterRow(Res.string.subghzstream_lost_on_flipper, formatCount(counters.lostOnFlipper))
    CounterRow(Res.string.subghzstream_lost_over_bluetooth, formatCount(counters.lostOverBluetooth))
    listOf(
        Res.string.subghzstream_missing_packets to counters.missingPackets,
        Res.string.subghzstream_damaged_packets to counters.damagedPackets,
        Res.string.subghzstream_repeated_packets to counters.repeatedPackets,
        Res.string.subghzstream_overruns to counters.overruns
    ).forEach { (title, count) ->
        if (count > 0) CounterRow(title, formatCount(count))
    }
}

@Composable
private fun CounterRow(
    title: StringResource,
    value: String,
    modifier: Modifier = Modifier
) = Row(modifier.fillMaxWidth()) {
    Text(
        modifier = Modifier.weight(1f),
        text = stringResource(title),
        style = LocalTypography.current.bodyR14,
        color = LocalPalletV2.current.text.body.secondary
    )
    Text(
        text = value,
        style = LocalTypography.current.monoSpaceM14,
        color = LocalPalletV2.current.text.body.primary
    )
}
