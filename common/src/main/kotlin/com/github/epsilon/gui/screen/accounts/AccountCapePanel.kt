package com.github.epsilon.gui.screen.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.accounts.MicrosoftProfileApi
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.assets.i18n.TranslateComponent
import com.github.epsilon.graphics.ImageTexture
import com.github.epsilon.graphics.render2d.Render2DTexture
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.network.Http
import com.github.epsilon.managers.AsyncManager
import java.awt.Color
import java.util.concurrent.ConcurrentHashMap

internal object CapeTextures {
    private val textures = ConcurrentHashMap<String, ImageTexture>()
    private val pngCache = ConcurrentHashMap<String, ByteArray>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val pendingBytes = HashMap<String, MutableList<(ByteArray?) -> Unit>>()
    private val imagePending = ConcurrentHashMap.newKeySet<String>()

    fun get(url: String): ImageTexture? = textures[url]

    fun request(url: String) {
        if (textures.containsKey(url) || failed.contains(url) || !imagePending.add(url)) return
        requestBytes(url) { bytes ->
            imagePending.remove(url)
            if (bytes == null) return@requestBytes
            runCatching { textures[url] = ImageTexture(bytes) }.onFailure { failed.add(url) }
        }
    }

    /**
     * 共享披风 PNG 下载，避免 2D 披风列表与 3D 模型预览对同一张披风重复发起 HTTP 请求。
     * 回调始终在渲染主线程上触发。
     */
    fun requestBytes(url: String, onReady: (ByteArray?) -> Unit) {
        pngCache[url]?.let { cached ->
            mc.execute { onReady(cached) }
            return
        }
        if (failed.contains(url)) {
            mc.execute { onReady(null) }
            return
        }

        val shouldFetch = synchronized(pendingBytes) {
            val waiters = pendingBytes[url]
            if (waiters != null) {
                waiters.add(onReady)
                false
            } else {
                pendingBytes[url] = mutableListOf(onReady)
                true
            }
        }
        if (!shouldFetch) return

        val target = if (url.startsWith("http://")) "https://" + url.substring(7) else url
        AsyncManager.execute {
            val bytes = runCatching { Http.get(target).sendInputStream()?.use { it.readBytes() } }.getOrNull()
            if (bytes != null) pngCache[url] = bytes else failed.add(url)
            val waiters = synchronized(pendingBytes) { pendingBytes.remove(url).orEmpty() }
            mc.execute {
                for (waiter in waiters) waiter(bytes)
            }
        }
    }
}

@Composable
internal fun AccountView.DrawCapePanel(controller: AccountController) {
    val cape = controller.cape
    cape.revision
    OutlinedCard(
        modifier = Modifier.fillMaxSize(),
        color = MD3Theme.SURFACE_CONTAINER_LOW,
        radius = 16
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp, 12.dp, 16.dp, 14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Label(
                modifier = Modifier
                    .width(84.dp)
                    .fillMaxHeight(),
                value = if (cape.loaded) "${Gui.ACCOUNTS_CAPE_TITLE.getTranslatedName()} (${cape.capes.size})"
                else Gui.ACCOUNTS_CAPE_TITLE.getTranslatedName(),
                size = 19
            )
            Input(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                control = cape.search,
                placeholder = Gui.ACCOUNTS_CAPE_SEARCH.getTranslatedName(),
                search = true
            )
            ActionButton(
                modifier = Modifier.size(34.dp),
                style = AccountButton.ICON,
                glyph = IconMapping.CLOSE,
                size = 16,
                action = cape::close
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val loading = cape.loading
            val loaded = cape.loaded
            val notice: TranslateComponent? = when (cape.notice) {
                CapeNotice.LOAD_ERROR -> Gui.ACCOUNTS_CAPE_ERROR
                CapeNotice.SELECT_ERROR -> Gui.ACCOUNTS_CAPE_SELECT_ERROR
                CapeNotice.RATE_LIMITED -> Gui.ACCOUNTS_NETWORK_RATE_LIMIT
                CapeNotice.UNAUTHORIZED -> Gui.ACCOUNTS_NETWORK_UNAUTHORIZED
                null -> null
            }
            when {
                loading && !loaded -> Label(
                    modifier = Modifier.fillMaxSize(),
                    value = Gui.ACCOUNTS_CAPE_LOADING.getTranslatedName(),
                    size = 14,
                    color = MD3Theme.TEXT_SECONDARY,
                    centered = true
                )

                !loaded && notice != null -> Label(
                    modifier = Modifier.fillMaxSize(),
                    value = notice.getTranslatedName(),
                    size = 14,
                    color = MD3Theme.ERROR,
                    centered = true
                )

                else -> Column(modifier = Modifier.fillMaxSize()) {
                    val listed = cape.listed()
                    if (notice != null) {
                        Label(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(22.dp),
                            value = notice.getTranslatedName(),
                            size = 13,
                            color = MD3Theme.ERROR
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                    val emptyHint = when {
                        cape.capes.isEmpty() -> Gui.ACCOUNTS_CAPE_EMPTY
                        listed.isEmpty() -> Gui.ACCOUNTS_CAPE_SEARCH_EMPTY
                        else -> null
                    }
                    if (emptyHint != null) {
                        Label(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(22.dp),
                            value = emptyHint.getTranslatedName(),
                            size = 13,
                            color = MD3Theme.TEXT_SECONDARY
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                    FixedLazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        count = listed.size + 1,
                        visibleCount = CapePanelState.VISIBLE_COUNT,
                        itemHeight = CapePanelState.ITEM_HEIGHT.dp,
                        gap = CapePanelState.GAP.dp,
                        scroll = cape.scroll().coerceIn(0f, cape.maxScroll()),
                        scrollBy = cape::scrollBy,
                        itemKey = { index ->
                            if (index == 0) CapePanelState.NONE_ID else listed[index - 1].id
                        },
                    ) { index ->
                        DrawCapeRow(cape, if (index == 0) null else listed[index - 1])
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountView.DrawCapeRow(state: CapePanelState, cape: MicrosoftProfileApi.Cape?) {
    val id = cape?.id ?: CapePanelState.NONE_ID
    val active = if (cape == null) {
        state.loaded && state.capes.none { it.active }
    } else {
        state.loaded && cape.active
    }
    val busy = state.busyId == id
    val ready = state.loaded && !state.loading && state.busyId == null && state.notice != CapeNotice.RATE_LIMITED
    Box(modifier = Modifier.fillMaxSize()) {
        OutlinedCard(
            modifier = Modifier.fillMaxSize(),
            color = if (active) MD3Theme.PRIMARY_CONTAINER else MD3Theme.SURFACE_CONTAINER,
            radius = 12,
            outline = if (active) MD3Theme.PRIMARY else MD3Theme.OUTLINE_SOFT
        )
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp, 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp, 60.dp)
                    .background(
                        if (active) MD3Theme.withAlpha(MD3Theme.PRIMARY, 48) else MD3Theme.SURFACE_CONTAINER_HIGHEST,
                        6.dp
                    )
            ) {
                if (cape == null) {
                    Icon(
                        modifier = Modifier.fillMaxSize(),
                        glyph = IconMapping.BLOCK,
                        size = 20,
                        color = if (active) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.TEXT_MUTED
                    )
                } else {
                    val url = cape.url
                    SideEffect { CapeTextures.request(url) }
                    Canvas(modifier = Modifier.fillMaxSize()) { area ->
                        val texture = CapeTextures.get(url)
                        if (texture == null) {
                            fill(area, MD3Theme.SURFACE_CONTAINER_HIGHEST, 6f)
                            return@Canvas
                        }
                        addTexture(
                            Render2DTexture.LuminRef(texture),
                            area.x, area.y, area.width, area.height,
                            u0 = 1f / texture.width, v0 = 1f / texture.height,
                            u1 = 11f / texture.width, v1 = 17f / texture.height,
                            color = Color.WHITE
                        )
                    }
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Label(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp),
                    value = cape?.name ?: Gui.ACCOUNTS_CAPE_NONE.getTranslatedName(),
                    size = 14,
                    color = if (active) MD3Theme.ON_PRIMARY_CONTAINER else MD3Theme.TEXT_PRIMARY
                )
                val caption = when {
                    busy -> Gui.ACCOUNTS_BUSY.getTranslatedName()
                    active -> Gui.ACCOUNTS_CAPE_SELECTED.getTranslatedName()
                    else -> Gui.ACCOUNTS_CAPE_SELECT.getTranslatedName()
                }
                ActionButton(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp),
                    style = if (active) AccountButton.TONAL else AccountButton.PRIMARY,
                    title = caption,
                    size = 13,
                    enabled = !active && !busy && ready,
                    action = { state.select(cape?.id) }
                )
            }
        }
    }
}
