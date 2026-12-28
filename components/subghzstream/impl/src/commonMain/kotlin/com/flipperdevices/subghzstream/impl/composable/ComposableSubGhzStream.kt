package com.flipperdevices.subghzstream.impl.composable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.flipperdevices.core.ui.ktx.OrangeAppBar
import com.flipperdevices.core.ui.ktx.elements.ComposableFlipperButton
import com.flipperdevices.core.ui.theme.LocalPalletV2
import com.flipperdevices.core.ui.theme.LocalTypography
import com.flipperdevices.subghzstream.impl.session.StreamState
import com.flipperdevices.subghzstream.impl.viewmodel.SubGhzStreamScreenState
import flipperapp.components.subghzstream.impl.generated.resources.Res
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_frequency
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_note
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_retry
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_start
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_stop
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_title
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ComposableSubGhzStream(
    state: SubGhzStreamScreenState,
    onBack: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxSize()) {
        OrangeAppBar(
            title = stringResource(Res.string.subghzstream_title),
            onBack = onBack
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(Res.string.subghzstream_frequency),
                style = LocalTypography.current.bodyR14,
                color = LocalPalletV2.current.text.body.secondary
            )
            StreamStatus(state)
            when (val stream = state.stream) {
                is StreamState.Receiving -> StreamCountersTable(stream.progress, isFinished = false)
                is StreamState.Finished -> StreamCountersTable(stream.progress, isFinished = true)
                StreamState.Idle,
                is StreamState.Preparing,
                StreamState.Finishing,
                is StreamState.Failed -> Unit
            }
        }
        Text(
            modifier = Modifier.padding(horizontal = 14.dp),
            text = stringResource(Res.string.subghzstream_note),
            style = LocalTypography.current.subtitleR12,
            color = LocalPalletV2.current.text.body.secondary
        )
        StreamButton(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.CenterHorizontally)
                .padding(14.dp),
            state = state,
            onStart = onStart,
            onStop = onStop
        )
    }
}

@Composable
private fun StreamButton(
    state: SubGhzStreamScreenState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) = when (state.stream) {
    is StreamState.Preparing,
    is StreamState.Receiving -> ComposableFlipperButton(
        modifier = modifier,
        text = stringResource(Res.string.subghzstream_stop),
        onClick = onStop
    )

    StreamState.Finishing -> ComposableFlipperButton(
        modifier = modifier,
        text = stringResource(Res.string.subghzstream_stop),
        isLoading = true
    )

    StreamState.Idle,
    is StreamState.Finished -> ComposableFlipperButton(
        modifier = modifier,
        text = stringResource(Res.string.subghzstream_start),
        enabled = state.isConnected,
        onClick = onStart
    )

    is StreamState.Failed -> ComposableFlipperButton(
        modifier = modifier,
        text = stringResource(Res.string.subghzstream_retry),
        enabled = state.isConnected,
        onClick = onStart
    )
}
