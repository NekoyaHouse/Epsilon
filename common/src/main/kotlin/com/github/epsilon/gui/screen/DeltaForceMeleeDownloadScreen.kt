package com.github.epsilon.gui.screen

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.gui.lib.UiTree
import com.github.epsilon.gui.screen.DialogCard.BODY_SCALE
import com.github.epsilon.gui.screen.DialogCard.CARD_PADDING
import com.github.epsilon.gui.screen.DialogCard.DialogButton
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.modules.impl.render.deltaforce.DeltaForceMelee
import com.github.epsilon.modules.impl.render.deltaforce.KnifeResourceState
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import java.util.*
import kotlin.math.roundToInt

object DeltaForceMeleeDownloadScreen : Screen(Component.empty()) {

    fun show(parent: Screen?) {
        DialogCard.show(this, parent, DownloadContent())
    }

    override fun added() = DialogCard.added(this)

    override fun removed() = DialogCard.removed()

    override fun isPauseScreen(): Boolean = false

    override fun onClose() = DialogCard.close(this)

    override fun extractRenderState(graphics: GuiGraphicsExtractor) =
        DialogCard.extractRenderState(this, graphics, graphics.mouseX(), graphics.mouseY())

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean =
        DialogCard.mouseClicked(event, doubleClick)

    override fun mouseReleased(event: MouseButtonEvent): Boolean = DialogCard.mouseReleased(event)

    private class DownloadContent : DialogCard.Content() {

        private var continueInBackground = false

        override fun titleText(): String = DeltaForceMelee.translatedName

        override fun cardWidth(): Float = 390.0f

        override fun cardHeight(): Float = 154.0f

        override fun buildBody(scope: UiTree.Scope, contentTop: Float) {
            val state = DeltaForceMelee.resourceState()
            val progress = DeltaForceMelee.resourceProgress()
            val cardWidth = DialogCard.cardBounds().width
            var y = contentTop

            scope.text(
                DeltaForceMelee.resourceName(),
                CARD_PADDING,
                y,
                BODY_SCALE,
                if (state == KnifeResourceState.Ready) MD3Theme.TEXT_PRIMARY else MD3Theme.TEXT_SECONDARY,
            )

            val status = statusText(state, progress)
            val statusWidth = DialogCard.textMetrics().getWidth(status, BODY_SCALE)
            scope.text(
                status,
                cardWidth - CARD_PADDING - statusWidth,
                y,
                BODY_SCALE,
                if (state == KnifeResourceState.Ready) MD3Theme.TEXT_MUTED else MD3Theme.TEXT_SECONDARY,
            )

            y += 26.0f
            if (state.isBusy()) {
                val barWidth = cardWidth - CARD_PADDING * 2.0f
                scope.roundRect(CARD_PADDING, y, barWidth, 6.0f, 3.0f, MD3Theme.SURFACE_CONTAINER_HIGH)
                scope.roundRect(
                    CARD_PADDING,
                    y,
                    maxOf(2.0f, barWidth * progress),
                    6.0f,
                    3.0f,
                    MD3Theme.PRIMARY,
                )
                y += 14.0f
            }

            val detail = when (state) {
                KnifeResourceState.Failed -> String.format(
                    EpsilonTranslations.Resources.FAILED.getTranslatedName(),
                    DeltaForceMelee.resourceError(),
                )

                KnifeResourceState.Ready ->
                    EpsilonTranslations.Resources.DOWNLOAD_SUCCESS_MESSAGE.getTranslatedName()

                else -> EpsilonTranslations.Resources.HINT.getTranslatedName()
            }
            val detailSize = fitFontSize(detail, BODY_SCALE, cardWidth - CARD_PADDING * 2.0f)
            scope.text(
                detail,
                CARD_PADDING,
                y,
                detailSize,
                if (state == KnifeResourceState.Failed) MD3Theme.ERROR else MD3Theme.TEXT_MUTED,
            )
        }

        override fun buttons(): List<DialogButton> = when (DeltaForceMelee.resourceState()) {
            KnifeResourceState.Ready -> listOf(
                DialogButton(EpsilonTranslations.Resources.BUTTON_DONE.getTranslatedName(), true) {
                    DeltaForceMeleeDownloadScreen.onClose()
                },
            )

            KnifeResourceState.Checking -> listOf(
                DialogButton(EpsilonTranslations.Resources.BUTTON_CANCEL.getTranslatedName(), false) {
                    DeltaForceMeleeDownloadScreen.onClose()
                },
            )

            KnifeResourceState.Downloading,
            KnifeResourceState.Preparing,
                -> listOf(
                DialogButton(EpsilonTranslations.Resources.BUTTON_STOP.getTranslatedName(), false) {
                    DeltaForceMelee.cancelResourceDownload()
                },
                DialogButton(EpsilonTranslations.Resources.BUTTON_BACKGROUND.getTranslatedName(), true) {
                    continueInBackground = true
                    DeltaForceMeleeDownloadScreen.onClose()
                },
            )

            KnifeResourceState.Failed -> listOf(
                DialogButton(EpsilonTranslations.Resources.BUTTON_CLOSE.getTranslatedName(), false) {
                    DeltaForceMeleeDownloadScreen.onClose()
                },
                DialogButton(EpsilonTranslations.Resources.BUTTON_RETRY.getTranslatedName(), true) {
                    DeltaForceMelee.startResourceDownload()
                },
            )

            KnifeResourceState.Missing -> listOf(
                DialogButton(EpsilonTranslations.Resources.BUTTON_CANCEL.getTranslatedName(), false) {
                    DeltaForceMeleeDownloadScreen.onClose()
                },
                DialogButton(EpsilonTranslations.Resources.BUTTON_DOWNLOAD.getTranslatedName(), true) {
                    DeltaForceMelee.startResourceDownload()
                },
            )
        }

        override fun onClose() {
            if (!continueInBackground && DeltaForceMelee.resourceState() != KnifeResourceState.Ready) {
                DeltaForceMelee.declineResourcePrompt()
            }
        }

        private fun KnifeResourceState.isBusy(): Boolean =
            this == KnifeResourceState.Checking ||
                    this == KnifeResourceState.Downloading ||
                    this == KnifeResourceState.Preparing

        private fun statusText(state: KnifeResourceState, progress: Float): String {
            val percent = (progress * 100.0f).roundToInt()
            return when (state) {
                KnifeResourceState.Missing ->
                    EpsilonTranslations.Resources.STATUS_MISSING.getTranslatedName()

                KnifeResourceState.Checking ->
                    EpsilonTranslations.Resources.JOB_PREPARING.getTranslatedName()

                KnifeResourceState.Downloading -> String.format(
                    Locale.ROOT,
                    "%s %d%%",
                    EpsilonTranslations.Resources.STATUS_DOWNLOADING.getTranslatedName(),
                    percent,
                )

                KnifeResourceState.Preparing -> String.format(
                    Locale.ROOT,
                    "%s %d%%",
                    EpsilonTranslations.Resources.JOB_PREPARING.getTranslatedName(),
                    percent,
                )

                KnifeResourceState.Ready ->
                    EpsilonTranslations.Resources.STATUS_READY.getTranslatedName()

                KnifeResourceState.Failed ->
                    EpsilonTranslations.Resources.DOWNLOAD_FAILED_TITLE.getTranslatedName()
            }
        }

        private fun fitFontSize(text: String, preferredFontSize: Float, maxWidth: Float): Float {
            val textWidth = DialogCard.textMetrics().getWidth(text, preferredFontSize)
            return if (textWidth > maxWidth && textWidth > 0.0f) {
                preferredFontSize * maxOf(1.0f, maxWidth) / textWidth
            } else {
                preferredFontSize
            }
        }
    }
}
