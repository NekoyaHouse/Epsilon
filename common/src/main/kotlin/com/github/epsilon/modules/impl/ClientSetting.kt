package com.github.epsilon.modules.impl

import com.github.epsilon.assets.ffmpeg.FFmpegNativePlatform
import com.github.epsilon.assets.i18n.EpsilonLanguage
import com.github.epsilon.assets.i18n.EpsilonLanguageManager
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import com.github.epsilon.gui.dropdown.DropdownScreen
import com.github.epsilon.gui.hudeditor.HudEditorScreen
import com.github.epsilon.gui.panel.PanelScreen
import com.github.epsilon.gui.screen.ConfirmDialogScreen
import com.github.epsilon.gui.screen.MainMenuScreen
import com.github.epsilon.gui.screen.theme.ThemeEditorScreen
import com.github.epsilon.gui.theme.*
import com.github.epsilon.kernel.client.platform.PlatformRequirement
import com.github.epsilon.kernel.gameplay.inventory.CommonKit
import com.github.epsilon.managers.AssetManager
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.managers.TranslationManager
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.applyWhenRelease
import com.github.epsilon.settings.group
import com.google.gson.JsonObject
import com.mojang.blaze3d.Blaze3D
import com.mojang.blaze3d.platform.IconSet
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.SharedConstants
import net.minecraft.client.gui.screens.Screen
import java.awt.Color
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

object ClientSetting : Module("Client Setting", null) {

    enum class Teams {
        None,
        Color,
        Scoreboard,
    }

    enum class GuiMode {
        Dropdown,
        Panel,
    }

    enum class DropdownEntranceAnimation {
        Focus,
        Slide,
        Classic,
        None,
    }

    enum class DropdownGridMode {
        Off,
        Drag,
        Always,
    }

    enum class PanelEntranceAnimation {
        Focus,
        Slide,
        Fade,
        None,
    }

    enum class MainMenuStyle {
        Columbina,
        Classic,
    }

    enum class ModuleSort {
        Name,
        EnabledFirst,
        FavoriteFirst;

        fun comparator(): Comparator<Module> {
            val nameComparator: Comparator<Module> =
                Comparator.comparing(
                    { module: Module ->
                        val translated = module.translatedName
                        if (translated.isNotBlank()) translated else module.name
                    },
                    String.CASE_INSENSITIVE_ORDER
                )
            return when (this) {
                Name -> nameComparator
                EnabledFirst -> compareByDescending<Module> { it.isEnabled }.thenComparing(nameComparator)
                FavoriteFirst -> compareByDescending<Module> { it.isFavorite }.thenComparing(nameComparator)
            }
        }
    }

    enum class ThemePreset {
        TonalSpot,
        Neutral,
        Vibrant,
        Expressive,
        Fidelity,
        Content,
        Rainbow,
        FruitSalad,
        Monochrome,
        Sakura,
        Ruby,
        Tangerine,
        Amber,
        Matcha,
        Jade,
        Mint,
        Glacier,
        Cobalt,
        Wisteria,
        Mocha,
        Slate,
    }

    enum class ThemeMode {
        Dark,
        Light,
    }

    enum class IconMode {
        Vanilla,
        Minecraft_1_8_9,
        Epsilon,
        Endfield,
    }

    enum class TitleMode {
        Vanilla,
        Minecraft_1_8_9,
        Epsilon,
        Endfield,
    }

    enum class HideMode {
        None,
        Hide,
        Vanilla,
    }

    enum class FontMode {
        Default,
        Custom,
    }

    private val sgGeneral: SettingGroup = settingGroup("General")
    private val sgTeams: SettingGroup = settingGroup("Teams")
    private val sgAntiCheat: SettingGroup = settingGroup("Anti Cheat")
    private val sgAppearance: SettingGroup = settingGroup("Appearance")
    private val sgReisa: SettingGroup = sgAppearance.child("Uzawa Reisa")
    private val sgNotification: SettingGroup = settingGroup("Notification")
    private val sgResources: SettingGroup = settingGroup("Resources")
    private val sgUtility: SettingGroup = settingGroup("Utility")
    private val sgKits: SettingGroup = sgUtility.child("Kits")

    @Suppress("unused")
    private val openHUDEditor by buttonSetting(
        "Open HUD Editor",
        { mc.gui.setScreen(HudEditorScreen) }
    )

    // General
    val guiKeybind by keybindSetting("Gui Keybind", InputConstants.KEY_RCONTROL)
        .group(sgGeneral)

    internal val guiModeSetting = enumSetting(
        "Gui Mode",
        GuiMode.Dropdown,
        onChanged = { _ -> mc.gui.setScreen(getGuiScreen()) }
    ).group(sgGeneral)

    val guiMode by guiModeSetting

    internal val moduleSortSetting = enumSetting("Module Sort", ModuleSort.Name)
        .group(sgGeneral)

    val moduleSort by moduleSortSetting

    var language by enumSetting(
        "Language",
        EpsilonLanguage.English,
        onChanged = { EpsilonLanguageManager.selectLanguage(it) }
    ).group(sgGeneral)

    val customLanguage by stringSetting(
        "Custom Language",
        "", { language == EpsilonLanguage.Custom },
        onChanged = { EpsilonLanguageManager.refreshCustomLanguage() }
    ).group(sgGeneral).applyWhenRelease()

    private val renderScale by doubleSetting("Render Scale", 2.0, 1.0..6.0, 0.5).group(sgGeneral).applyWhenRelease()

    val i18nFallback by boolSetting(
        "I18n Fallback",
        true,
        onChanged = { TranslationManager.refresh() }
    ).group(sgGeneral)

    val font by enumSetting("Font", FontMode.Default).group(sgGeneral)

    val customFont by stringSetting(
        "Custom Font",
        "",
        { font == FontMode.Custom }
    ).group(sgGeneral).applyWhenRelease()

    val fontGlyphsPerFrame by intSetting(
        "Font Glyphs Per Frame",
        8,
        1..64,
        1,
        onChanged = { applyFontGlyphUploadBudget(it) }
    ).group(sgGeneral)

    val replaceMinecraftFont by boolSetting("Replace Minecraft Font", true).group(sgGeneral)

    val closeOnOutside by boolSetting(
        "Close Gui On Outside",
        false,
        { guiMode == GuiMode.Panel }
    ).group(sgGeneral)

    val dropdownHints by boolSetting(
        "Dropdown Hints",
        true,
        { guiMode == GuiMode.Dropdown }
    ).group(sgGeneral)

    val dropdownSnap by boolSetting(
        "Dropdown Snap",
        true,
        { guiMode == GuiMode.Dropdown }
    ).group(sgGeneral)

    val dropdownAutoLayout by boolSetting(
        "Dropdown Auto Layout",
        false,
        { guiMode == GuiMode.Dropdown }
    ).group(sgGeneral)

    val dropdownGrid by enumSetting(
        "Dropdown Grid",
        DropdownGridMode.Drag,
        { guiMode == GuiMode.Dropdown }
    ).group(sgGeneral)

    val dropdownGridSize by intSetting(
        "Dropdown Grid Size", 10, 4..40, 2,
        { guiMode == GuiMode.Dropdown && (dropdownSnap || dropdownGrid != DropdownGridMode.Off) }
    ).group(sgGeneral)

    val dropdownSnapDistance by intSetting(
        "Dropdown Snap Distance", 6, 2..16, 1,
        { guiMode == GuiMode.Dropdown && dropdownSnap }
    ).group(sgGeneral)

    val dropdownHeightPercent by intSetting(
        "Dropdown Height Percent", 72, 20..100, 1,
        { guiMode == GuiMode.Dropdown }
    ).group(sgGeneral)

    val dropdownCategoryMaxHeight by intSetting(
        "Dropdown Category Max Height", 350, 100..1000, 10,
        { guiMode == GuiMode.Dropdown }
    ).group(sgGeneral)

    val dropdownMainMaxHeight by intSetting(
        "Dropdown Main Max Height", 260, 100..1000, 10,
        { guiMode == GuiMode.Dropdown }
    ).group(sgGeneral)

    val dropdownUtilityMaxHeight by intSetting(
        "Dropdown Utility Max Height", 220, 100..1000, 10,
        { guiMode == GuiMode.Dropdown }
    ).group(sgGeneral)

    val dropdownEntranceAnimation by enumSetting(
        "Dropdown Entrance Animation",
        DropdownEntranceAnimation.Focus,
        { guiMode == GuiMode.Dropdown }
    ).group(sgGeneral)

    val dropdownEntranceDuration by intSetting(
        "Dropdown Entrance Duration", 420, 100..1500, 10,
        { guiMode == GuiMode.Dropdown && dropdownEntranceAnimation != DropdownEntranceAnimation.None }
    ).group(sgGeneral)

    val dropdownEntranceStagger by intSetting(
        "Dropdown Entrance Stagger", 55, 0..200, 5,
        { guiMode == GuiMode.Dropdown && dropdownEntranceAnimation == DropdownEntranceAnimation.Focus }
    ).group(sgGeneral)

    val dropdownEntranceDistance by intSetting(
        "Dropdown Entrance Distance", 18, 0..60, 1,
        { guiMode == GuiMode.Dropdown && dropdownEntranceAnimation == DropdownEntranceAnimation.Focus }
    ).group(sgGeneral)

    val dropdownEntranceScale by intSetting(
        "Dropdown Entrance Scale", 94, 80..100, 1,
        { guiMode == GuiMode.Dropdown && dropdownEntranceAnimation == DropdownEntranceAnimation.Focus }
    ).group(sgGeneral)

    val dropdownEntranceBounce by intSetting(
        "Dropdown Entrance Bounce", 12, 0..30, 1,
        { guiMode == GuiMode.Dropdown && dropdownEntranceAnimation == DropdownEntranceAnimation.Focus }
    ).group(sgGeneral)

    val panelEntranceAnimation by enumSetting(
        "Panel Entrance Animation",
        PanelEntranceAnimation.Focus,
        { guiMode == GuiMode.Panel }
    ).group(sgGeneral)

    // Teams
    val teams by enumSetting("Teams", Teams.None).group(sgTeams)

    // Anti Cheat
    val modifyCrosshair by boolSetting("Modify Crosshair", true).group(sgAntiCheat)

    val hideMode by enumSetting("Hide Mode", HideMode.None).group(sgAntiCheat)

    // Appearance
    @Volatile
    internal var themeEdits: ThemeEdits = emptyMap()
        private set

    // 仅在当前配置内保留上一次应用前的快照，重新打开编辑器仍能撤销。
    private var previousTheme: ThemeProfile? = null

    internal val themeModeSetting = enumSetting(
        "Theme Mode",
        ThemeMode.Dark,
        onChanged = { themeSelectionChanged() }
    ).group(sgAppearance)
    val themeMode by themeModeSetting

    internal val themePresetSetting = enumSetting(
        "Theme Preset",
        ThemePreset.TonalSpot,
        onChanged = { themeSelectionChanged() }
    ).group(sgAppearance)
    val themePreset by themePresetSetting

    private val customizeTheme = buttonSetting(
        "Customize Theme",
        { mc.gui.setScreen(ThemeEditorScreen(mc.gui.screen(), currentTheme(), previousTheme)) }
    ).group(sgAppearance)

    internal fun themeEditorTitle() = customizeTheme.displayName

    private fun currentTheme() = ThemeProfile(ThemeKey(themePreset, themeMode), themeEdits)

    private fun themeSelectionChanged() {
        previousTheme = null
        MD3Theme.syncFromSettings()
    }

    internal fun applyTheme(profile: ThemeProfile) {
        val previous = currentTheme()
        if (profile == previous) return
        previousTheme = previous
        themeEdits = profile.edits
        themeModeSetting.setValueSilently(profile.key.mode)
        themePresetSetting.setValueSilently(profile.key.preset)
        MD3Theme.syncFromSettings()
    }

    override fun saveCustomState(): JsonObject? = themeEdits.toThemeState()

    override fun loadCustomState(state: JsonObject) {
        themeEdits = readThemeEdits(state)
        themeSelectionChanged()
    }

    override fun resetCustomState() {
        themeEdits = emptyMap()
        themeSelectionChanged()
    }

    val customIcon by enumSetting(
        "Custom Icon",
        IconMode.Epsilon,
        onChanged = {
            try {
                mc.window.setIcon(
                    mc.vanillaPackResources.fullResources(),
                    if (SharedConstants.getCurrentVersion().stable()) IconSet.RELEASE else IconSet.SNAPSHOT
                )
            } catch (_: IOException) {
            }
        }
    ).group(sgAppearance)

    val customTitle by enumSetting(
        "Custom Title",
        TitleMode.Epsilon,
        onChanged = { mc.updateTitle() }
    ).group(sgAppearance)

    val useMainMenu by boolSetting("Use MainMenu", true).group(sgAppearance)

    var mainMenuStyle by enumSetting(
        "MainMenu Style",
        MainMenuStyle.Columbina, { useMainMenu },
        onChanged = { style ->
            if (style == MainMenuStyle.Columbina) {
                // 重新启用时允许下次进入主菜单再次提示下载缺失资源
                AssetManager.clearDeclined(
                    listOf(
                        AssetManager.Asset.VIDEO,
                        AssetManager.Asset.LIGHT_TRAILS,
                        AssetManager.Asset.FFMPEG
                    )
                )
            }
        }
    ).apply { restrictMode(MainMenuStyle.Columbina, PlatformRequirement.WINDOWS_X64_OR_MACOS_ARM64) }
        .group(sgAppearance)

    val mainMenuBackground by enumSetting(
        "MainMenu Background",
        MainMenuScreen.Background.PLANET,
        { useMainMenu && mainMenuStyle == MainMenuStyle.Classic }
    ).group(sgAppearance)

    // 宇泽玲纱
    val showReisaInDropdown by boolSetting("Show Reisa In Dropdown", true).group(sgReisa)

    val showReisaOnStartup by boolSetting("Show Reisa On Startup", true).group(sgReisa)

    val showReisaOnShutdown by boolSetting("Show Reisa On Shutdown", true).group(sgReisa)

    val reisaVolume by doubleSetting("Reisa Volume", 0.15, 0.0..0.5, 0.05).group(sgReisa)

    // Resources
    val resourceBaseUrl by stringSetting(
        "Resource Base URL",
        AssetManager.DEFAULT_RESOURCE_BASE_URL
    ).group(sgResources)

    var ffmpegDownloadUrl by stringSetting(
        "FFmpeg Download URL",
        FFmpegNativePlatform.currentOrDefault().defaultUrl()
    ).group(sgResources)

    @Suppress("unused")
    private val downloadAssets by buttonSetting(
        "Download Assets",
        { AssetManager.openDownloadScreen() }
    ).group(sgResources)

    @Suppress("unused")
    private val clearAssetCache by buttonSetting(
        "Clear Asset Cache",
        {
            val parent = mc.gui.screen()
            val lines = listOf(
                EpsilonTranslations.Resources.CLEAR_CONFIRM_MESSAGE.getTranslatedName(),
                AssetManager.rootDirectory().toString()
            )
            ConfirmDialogScreen.show(
                parent,
                EpsilonTranslations.Resources.CLEAR_CONFIRM_TITLE.getTranslatedName(),
                lines,
                EpsilonTranslations.Resources.CLEAR_CONFIRM_YES.getTranslatedName(),
                EpsilonTranslations.Resources.CLEAR_CONFIRM_NO.getTranslatedName()
            ) {
                AssetManager.clearCache()
                NotificationManager.success(
                    EpsilonTranslations.Resources.CLEAR_SUCCESS_TITLE.getTranslatedName(),
                    EpsilonTranslations.Resources.CLEAR_SUCCESS_MESSAGE.getTranslatedName()
                )
            }
        }
    ).group(sgResources)

    @Suppress("unused")
    private val openAssetFolder by buttonSetting(
        "Open Asset Folder",
        {
            try {
                val directory: Path = AssetManager.rootDirectory()
                Files.createDirectories(directory)
                Blaze3D.openPath(directory)
            } catch (e: IOException) {
                NotificationManager.error(
                    EpsilonTranslations.Resources.OPEN_FOLDER_FAILED.getTranslatedName(),
                    e.message ?: e.javaClass.simpleName
                )
            }
        }
    ).group(sgResources)

    // Notification
    val soundNotify by boolSetting("Sound Notify", true).group(sgNotification)

    val chatNotify by boolSetting("Chat Notify", true).group(sgNotification)

    val animatedChatPrefix by boolSetting("Animated Chat Prefix", true).group(sgNotification)

    val chatPrefixColorStart by colorSetting(
        "Chat Prefix Color Start",
        Color(255, 175, 210),
        visible = { animatedChatPrefix }
    ).group(sgNotification)

    val chatPrefixColorEnd by colorSetting(
        "Chat Prefix Color End",
        Color(150, 220, 255),
        visible = { animatedChatPrefix }
    ).group(sgNotification)

    val chatPrefixGradientSpeed by doubleSetting(
        "Chat Prefix Gradient Speed",
        0.5,
        0.1..1.0,
        0.1,
        { animatedChatPrefix }
    ).group(sgNotification)

    @Suppress("unused")
    private val getCommonKit by buttonSetting(
        "Get Common Kit",
        CommonKit::give,
        CommonKit::isAvailable
    ).group(sgKits)

    fun cycleModuleSort(): ModuleSort {
        val modes = ModuleSort.entries
        val next = modes[(modes.indexOf(moduleSort) + 1) % modes.size]
        moduleSortSetting.setMode(next)
        return next
    }

    fun getGuiScreen(): Screen {
        return when (guiMode) {
            GuiMode.Dropdown -> DropdownScreen
            GuiMode.Panel -> PanelScreen
        }
    }

    fun getScale(): Double {
        return renderScale
    }

    fun syncFontGlyphUploadBudget() {
        applyFontGlyphUploadBudget(fontGlyphsPerFrame)
    }

    private fun applyFontGlyphUploadBudget(maxGlyphsPerFrame: Int) {
        val budget = maxOf(1, maxGlyphsPerFrame)
        TtfFontLoader.setMaxGlyphUploadsPerFrame(budget)
    }

}
