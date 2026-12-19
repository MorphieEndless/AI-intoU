package com.yingti.app.ui

import com.yingti.app.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** 首次使用的三步：账号 → 玩具 → AI。 */
enum class OnboardingStep { ACCOUNT, TOY, AI, DONE }

object Onboarding {
    /** 当前停在哪一步：按顺序找第一个没完成的。纯函数，便于单测。 */
    fun current(configured: Boolean, toyConnected: Boolean, aiAccessDone: Boolean): OnboardingStep = when {
        !configured -> OnboardingStep.ACCOUNT
        !toyConnected && !aiAccessDone -> OnboardingStep.TOY
        !aiAccessDone -> OnboardingStep.AI
        else -> OnboardingStep.DONE
    }

    /** 引导卡的步数；重放按序号逐步推进，与真实进度无关。 */
    const val STEP_COUNT = 3

    /** 引导卡显示条件：重放中无条件显示，否则没收起、也没全部完成。 */
    fun visible(step: OnboardingStep, dismissed: Boolean, replaying: Boolean = false): Boolean =
        replaying || (!dismissed && step != OnboardingStep.DONE)

    /** 重放的下一步序号；走完最后一步返回 null，卡片回落到普通显示规则。 */
    fun nextReplay(index: Int): Int? = (index + 1).takeIf { it < STEP_COUNT }
}

private data class StepText(val step: OnboardingStep, val title: Int, val detail: Int)

private val STEPS = listOf(
    StepText(OnboardingStep.ACCOUNT, R.string.ui_step_one, R.string.ui_step_one_hint),
    StepText(OnboardingStep.TOY, R.string.ui_step_two, R.string.ui_step_two_hint),
    StepText(OnboardingStep.AI, R.string.ui_step_three, R.string.ui_step_three_hint),
)

@Composable
fun OnboardingCard(
    step: OnboardingStep,
    toyConnected: Boolean,
    onOpenToy: () -> Unit,
    onOpenAiAccess: () -> Unit,
    onDismiss: () -> Unit,
    replayIndex: Int? = null,
    onReplayNext: () -> Unit = {},
) {
    val strings = LocalContext.current
    // 重放模式只按 replayIndex 逐步点亮，完全忽略真实完成进度。
    val currentIndex = replayIndex
        ?: STEPS.indexOfFirst { it.step == step }.let { if (it < 0) STEPS.size else it }
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (replayIndex != null) strings.getString(R.string.ui_guide) else strings.getString(R.string.ui_three),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss) { Text(strings.getString(R.string.ui_collapse)) }
            }
            STEPS.forEachIndexed { index, item ->
                val done = index < currentIndex ||
                    (replayIndex == null && item.step == OnboardingStep.TOY && toyConnected)
                val active = index == currentIndex
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier.size(26.dp).background(
                            when {
                                done -> MaterialTheme.colorScheme.primary
                                active -> MaterialTheme.colorScheme.tertiary
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            },
                            CircleShape,
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (done) "✓" else "${index + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (done || active) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            strings.getString(item.title),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        if (active) {
                            Text(
                                strings.getString(item.detail),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            when (item.step) {
                                OnboardingStep.TOY -> TextButton(onClick = onOpenToy, contentPadding = PaddingValues(0.dp)) { Text(strings.getString(R.string.ui_to_toys)) }
                                OnboardingStep.AI -> TextButton(onClick = onOpenAiAccess, contentPadding = PaddingValues(0.dp)) { Text(strings.getString(R.string.ui_to_ai)) }
                                else -> Unit
                            }
                        }
                    }
                }
            }
            if (replayIndex != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = onReplayNext,
                        modifier = Modifier.testTag("onboarding-replay-next"),
                    ) {
                        Text(if (replayIndex == STEPS.size - 1) strings.getString(R.string.ui_done) else strings.getString(R.string.ui_next))
                    }
                }
            }
        }
    }
}
