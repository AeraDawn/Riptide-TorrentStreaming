package io.github.aeradawn.riptide.selftest

import androidx.compose.runtime.Composable

/** Stable builds have no self-test (the real one is in shared/src/beta, beta builds only). */
@Composable
internal fun SelfTestSettings() = Unit

/** No test actions in stable builds. */
internal fun selfTestActions(selected: () -> List<io.github.aeradawn.riptide.VideoEntity>, title: String): List<io.github.aeradawn.riptide.ui.SelectionAction> = emptyList()
