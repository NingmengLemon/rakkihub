package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import me.rerere.ai.ui.MessageAttempt
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.service.RecordedRetryAttempt
import me.rerere.rikkahub.service.retryRemainingSeconds

/**
 * 自动重试记录。当前一轮用会话内存中的 attempt 显示倒计时，历史 step 用持久化的摘要重放；
 * 历史记录没有实时倒计时，只显示计划等待时间。重试记录在错误浮层上方，不会被错误卡片盖住。
 */
@Composable
internal fun RetryAttemptsCard(
    attempts: List<RecordedRetryAttempt>,
    historicalAttempts: List<MessageAttempt> = emptyList(),
    isRetrying: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth(),
    ) {
        val scrollState = rememberScrollState()
        LaunchedEffect(attempts.size + historicalAttempts.size) {
            if (attempts.isEmpty() && historicalAttempts.isEmpty()) return@LaunchedEffect
            withFrameNanos { }
            if (scrollState.maxValue != Int.MAX_VALUE) {
                scrollState.scrollTo(scrollState.maxValue)
            }
        }
        Column(
            modifier = Modifier
                .heightIn(max = 240.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.chat_retry_attempts_title),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = HugeIcons.Cancel01,
                        contentDescription = stringResource(R.string.chat_retry_attempts_hide),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                historicalAttempts.forEach { record ->
                    HistoryRetryAttemptRow(record)
                }
                attempts.forEachIndexed { index, record ->
                    RetryAttemptRow(
                        record = record,
                        isCurrent = index == attempts.lastIndex && isRetrying,
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryRetryAttemptRow(record: MessageAttempt) {
    val reason = record.message
        ?.take(160)
        ?.ifBlank { null }
        ?: record.code
        ?: stringResource(R.string.chat_retry_attempt_unknown)
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(
                    R.string.chat_retry_attempt_row,
                    record.attempt,
                    record.maxRetries,
                ),
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                text = reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = stringResource(
                R.string.chat_retry_attempt_waited,
                retryRemainingSeconds(0, record.delayMs, 0),
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RetryAttemptRow(
    record: RecordedRetryAttempt,
    isCurrent: Boolean,
) {
    val reason = record.attempt.cause.message
        ?.take(160)
        ?.ifBlank { null }
        ?: record.attempt.cause::class.simpleName
        ?: stringResource(R.string.chat_retry_attempt_unknown)
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(
                    R.string.chat_retry_attempt_row,
                    record.attempt.retry,
                    record.attempt.maxRetries,
                ),
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                text = reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = if (isCurrent) {
                RetryCountdown(record)
            } else {
                stringResource(
                    R.string.chat_retry_attempt_waited,
                    retryRemainingSeconds(0, record.attempt.delay.inWholeMilliseconds, 0),
                )
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RetryCountdown(record: RecordedRetryAttempt): String {
    val delayMillis = record.attempt.delay.inWholeMilliseconds
    var remaining by remember(record) {
        mutableLongStateOf(retryRemainingSeconds(record.recordedAtMillis, delayMillis))
    }
    LaunchedEffect(record) {
        while (true) {
            remaining = retryRemainingSeconds(record.recordedAtMillis, delayMillis)
            if (remaining <= 0) break
            delay(250)
        }
    }
    return if (remaining > 0) {
        stringResource(R.string.chat_retry_attempt_countdown, remaining)
    } else {
        stringResource(R.string.chat_retry_attempt_now)
    }
}
