package com.flipperdevices.subghzstream.impl.composable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.flipperdevices.core.ui.theme.LocalPalletV2
import com.flipperdevices.core.ui.theme.LocalTypography
import com.flipperdevices.subghzstream.impl.session.StreamError
import com.flipperdevices.subghzstream.impl.session.StreamPreparation
import com.flipperdevices.subghzstream.impl.session.StreamState
import com.flipperdevices.subghzstream.impl.validator.StreamVerdict
import com.flipperdevices.subghzstream.impl.viewmodel.SubGhzStreamScreenState
import com.flipperdevices.subghzstream.link.BenchStatus
import flipperapp.components.subghzstream.impl.generated.resources.Res
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_error_app_refused
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_error_no_permission
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_error_not_connected
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_error_other
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_error_synchronizing
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_error_unknown_format
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_status_connecting
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_status_finishing
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_status_installing
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_status_no_data
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_status_not_connected
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_status_ready
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_status_receiving
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_status_starting
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_verdict_complete
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_verdict_failed
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_verdict_incomplete
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_verdict_mismatched
import flipperapp.components.subghzstream.impl.generated.resources.subghzstream_verdict_unknown
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun StreamStatus(
    state: SubGhzStreamScreenState,
    modifier: Modifier = Modifier
) {
    val stream = state.stream
    val isProblem = stream is StreamState.Failed ||
        (stream is StreamState.Finished && stream.verdict != StreamVerdict.Complete)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = getStatusText(state),
            style = LocalTypography.current.titleB18,
            color = if (isProblem) {
                LocalPalletV2.current.text.semantic.danger
            } else {
                LocalPalletV2.current.text.title.primary
            }
        )
        val isOver = stream is StreamState.Finished || stream is StreamState.Failed
        if (isOver && !state.isConnected) {
            Text(
                text = stringResource(Res.string.subghzstream_status_not_connected),
                style = LocalTypography.current.bodyR14,
                color = LocalPalletV2.current.text.body.secondary
            )
        }
    }
}

@Composable
private fun getStatusText(state: SubGhzStreamScreenState): String = when (val stream = state.stream) {
    StreamState.Idle -> stringResource(
        if (state.isConnected) {
            Res.string.subghzstream_status_ready
        } else {
            Res.string.subghzstream_status_not_connected
        }
    )

    is StreamState.Preparing -> stringResource(
        when (stream.step) {
            StreamPreparation.INSTALLING -> Res.string.subghzstream_status_installing
            StreamPreparation.STARTING -> Res.string.subghzstream_status_starting
            StreamPreparation.CONNECTING -> Res.string.subghzstream_status_connecting
        }
    )

    is StreamState.Receiving -> stringResource(
        if (stream.progress.hasNoData) {
            Res.string.subghzstream_status_no_data
        } else {
            Res.string.subghzstream_status_receiving
        }
    )

    StreamState.Finishing -> stringResource(Res.string.subghzstream_status_finishing)
    is StreamState.Finished -> getVerdictText(stream.verdict)
    is StreamState.Failed -> getErrorText(stream.error)
}

@Composable
private fun getVerdictText(verdict: StreamVerdict): String = when (verdict) {
    StreamVerdict.Complete -> stringResource(Res.string.subghzstream_verdict_complete)
    is StreamVerdict.Incomplete -> stringResource(
        if (verdict.isMismatched) {
            Res.string.subghzstream_verdict_mismatched
        } else {
            Res.string.subghzstream_verdict_incomplete
        }
    )

    StreamVerdict.Unknown -> stringResource(Res.string.subghzstream_verdict_unknown)
    is StreamVerdict.Failed -> stringResource(
        Res.string.subghzstream_verdict_failed,
        BenchStatus.describe(verdict.status)
    )
}

@Composable
private fun getErrorText(error: StreamError): String = when (error) {
    StreamError.NoPermission -> stringResource(Res.string.subghzstream_error_no_permission)
    StreamError.NotConnected -> stringResource(Res.string.subghzstream_error_not_connected)
    StreamError.Synchronizing -> stringResource(Res.string.subghzstream_error_synchronizing)
    StreamError.AppRefused -> stringResource(Res.string.subghzstream_error_app_refused)
    StreamError.UnknownFormat -> stringResource(Res.string.subghzstream_error_unknown_format)
    is StreamError.Other -> stringResource(Res.string.subghzstream_error_other, error.message)
}
