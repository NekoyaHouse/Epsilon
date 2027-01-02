package com.github.epsilon.assets.i18n

import com.github.epsilon.gui.theme.ThemeRole
import com.github.epsilon.gui.theme.ThemeSection
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import java.util.*

/**
 * Epsilon 内置界面文案的集中注册表。
 *
 * UI 代码只引用这里暴露的语义常量，避免在各个实现类中散落 translation key，
 * 也让 I18NFileGenerator 可以直接从同一份注册表生成静态文案模板。
 */
object EpsilonTranslations {

    private val ALL: List<TranslateComponent> = listOf(
        Keybind.NONE,
        Keybind.TOGGLE,
        Keybind.HOLD,
        Keybind.MOUSE,
        Module.VISIBLE,
        Module.HIDDEN,
        Module.FAVORITE,
        Module.FAVORITED,
        Module.STATE_PREFIX,
        Module.STATE_ENABLED,
        Module.STATE_DISABLED,
        Module.STATE_TRIGGERED,
        Gui.RAINBOW,
        Gui.RAINBOW_SPEED,
        Gui.SEARCH,
        Gui.CLIENT_SETTINGS,
        Gui.NO_MODULE,
        Gui.MODULES,
        Gui.ABOUT_DESCRIPTION,
        Gui.ABOUT_VERSION,
        Gui.ABOUT_MINECRAFT,
        Gui.ABOUT_AUTHORS,
        Gui.ABOUT_LICENSE,
        Gui.MENU_SINGLEPLAYER,
        Gui.MENU_MULTIPLAYER,
        Gui.MENU_ALT_MANAGER,
        Gui.MENU_GUI,
        Gui.MENU_OPTIONS,
        Gui.MENU_EXIT,
        Gui.ACCOUNTS_TITLE,
        Gui.ACCOUNTS_EMPTY,
        Gui.ACCOUNTS_CURRENT,
        Gui.ACCOUNTS_CURRENT_ACCOUNT,
        Gui.ACCOUNTS_LOGIN,
        Gui.ACCOUNTS_DELETE_CONFIRM,
        Gui.ACCOUNTS_DELETE_TITLE,
        Gui.ACCOUNTS_DELETE_HINT,
        Gui.ACCOUNTS_ADD_TITLE,
        Gui.ACCOUNTS_BUSY,
        Gui.ACCOUNTS_CANCEL,
        Gui.ACCOUNTS_ADD,
        Gui.ACCOUNTS_ADD_CRACKED,
        Gui.ACCOUNTS_ADD_ALTENING,
        Gui.ACCOUNTS_ADD_SESSION,
        Gui.ACCOUNTS_ADD_MICROSOFT,
        Gui.ACCOUNTS_NAME_PLACEHOLDER,
        Gui.ACCOUNTS_TOKEN_PLACEHOLDER,
        Gui.ACCOUNTS_WAITING_MICROSOFT,
        Gui.ACCOUNTS_MICROSOFT_ERROR,
        Gui.ACCOUNTS_SEARCH_PLACEHOLDER,
        Gui.ACCOUNTS_SEARCH_EMPTY,
        Gui.ACCOUNTS_SORT_ADDED,
        Gui.ACCOUNTS_SORT_NAME,
        Gui.ACCOUNTS_SORT_TYPE,
        Gui.ACCOUNTS_EMPTY_HINT,
        Gui.ACCOUNTS_SKIN_BUTTON,
        Gui.ACCOUNTS_SKIN_TITLE,
        Gui.ACCOUNTS_SKIN_HINT,
        Gui.ACCOUNTS_SKIN_CHOOSE,
        Gui.ACCOUNTS_SKIN_NONE,
        Gui.ACCOUNTS_SKIN_CONFIRM,
        Gui.ACCOUNTS_SKIN_BUSY,
        Gui.ACCOUNTS_SKIN_ERROR,
        Gui.ACCOUNTS_CAPE_BUTTON,
        Gui.ACCOUNTS_CAPE_TITLE,
        Gui.ACCOUNTS_CAPE_NONE,
        Gui.ACCOUNTS_CAPE_SELECT,
        Gui.ACCOUNTS_CAPE_SELECTED,
        Gui.ACCOUNTS_CAPE_LOADING,
        Gui.ACCOUNTS_CAPE_ERROR,
        Gui.ACCOUNTS_CAPE_EMPTY,
        Gui.ACCOUNTS_CAPE_SEARCH,
        Gui.ACCOUNTS_CAPE_SELECT_ERROR,
        Gui.ACCOUNTS_CAPE_SEARCH_EMPTY,
        Gui.ACCOUNTS_NETWORK_RATE_LIMIT,
        Gui.ACCOUNTS_NETWORK_UNAUTHORIZED,
        Gui.ACCOUNTS_UUID_FORMAT,
        Gui.ACCOUNTS_UUID_HYPHENATED,
        Gui.ACCOUNTS_UUID_HEXADECIMAL,
        Gui.ACCOUNTS_UUID_INT_ARRAY,
        Gui.ACCOUNTS_UUID_NONE,
        Gui.ACCOUNTS_PREVIEW_ELYTRA,
        Gui.TAB_GENERAL,
        Gui.TAB_FRIEND,
        Gui.TAB_CONFIG,
        Gui.FRIEND_EMPTY,
        Gui.FRIEND_INPUT_PLACEHOLDER,
        Gui.CONFIG_INPUT_PLACEHOLDER,
        Gui.CONFIG_CURRENT,
        Gui.CONFIG_SWITCH_HINT,
        Gui.CONFIG_EMPTY,
        Gui.CONFIG_ACTION_SAVE_AS,
        Gui.CONFIG_ACTION_RELOAD,
        Gui.CONFIG_ACTION_EXPORT,
        Gui.CONFIG_ACTION_IMPORT,
        Gui.CONFIG_ACTION_NEW,
        Gui.CONFIG_ACTION_OPEN_FOLDER,
        Gui.CONFIG_DELETE_CONFIRM_TITLE,
        Gui.CONFIG_DELETE_CONFIRM_MESSAGE,
        Gui.CONFIG_DELETE_CONFIRM_CONFIRM,
        Gui.CONFIG_DELETE_CONFIRM_CANCEL,
        Gui.CONFIG_ERROR_TITLE,
        Gui.CONFIG_ERROR_OK,
        Gui.CONFIG_ERROR_SAVE,
        Gui.CONFIG_ERROR_RELOAD,
        Gui.CONFIG_ERROR_EXPORT,
        Gui.CONFIG_ERROR_IMPORT,
        Gui.CONFIG_ERROR_OPEN_FOLDER,
        Gui.CONFIG_ERROR_SWITCH,
        Gui.CONFIG_ERROR_DELETE,
        Gui.CONFIG_ERROR_DELETE_LAST,
        Gui.CONFIG_EXPORT_SUCCESS_TITLE,
        Gui.CONFIG_EXPORT_SUCCESS_MESSAGE,
        Gui.DROPDOWN_HUD,
        Gui.DROPDOWN_COLLAPSE_ALL,
        Gui.DROPDOWN_STATUS_SAVED,
        Gui.DROPDOWN_STATUS_RELOADED,
        Gui.DROPDOWN_STATUS_EXPORTED,
        Gui.DROPDOWN_STATUS_IMPORTED,
        Gui.DROPDOWN_STATUS_DELETED,
        Gui.DROPDOWN_STATUS_SWITCHED,
        Gui.DROPDOWN_STATUS_CREATED,
        Gui.DROPDOWN_HINT_SEARCH,
        Gui.DROPDOWN_HINT_PANELS,
        Gui.DROPDOWN_HINT_DRAG,
        Gui.DROPDOWN_HINT_SNAP,
        Gui.NO_SETTINGS,
        Gui.INSPECTOR,
        Gui.INSPECTOR_SELECT,
        Gui.LIST_ENTRIES,
        Gui.LIST_BLOCKS,
        Gui.LIST_ITEMS,
        Gui.LIST_ENTITIES,
        Gui.LIST_SOUNDS,
        Gui.LIST_PARTICLES,
        Gui.LIST_ENCHANTMENTS,
        Gui.LIST_EFFECTS,
        Gui.LIST_SELECTED,
        Gui.LIST_TYPE_TO_ADD,
        Gui.LIST_SEARCH,
        Gui.LIST_ALL,
        Gui.LIST_AVAILABLE,
        Gui.LIST_SELECTED_HEADER,
        Resources.VIDEO,
        Resources.LIGHT_TRAILS,
        Resources.FFMPEG,
        Resources.TITLE,
        Resources.STATUS_READY,
        Resources.STATUS_MISSING,
        Resources.STATUS_DOWNLOADING,
        Resources.BUTTON_DOWNLOAD,
        Resources.BUTTON_RETRY,
        Resources.BUTTON_CANCEL,
        Resources.BUTTON_CLOSE,
        Resources.BUTTON_DONE,
        Resources.BUTTON_BACKGROUND,
        Resources.BUTTON_STOP,
        Resources.HINT,
        Resources.DOWNLOADING,
        Resources.JOB_PREPARING,
        Resources.JOB_DETAILS,
        Resources.FAILED,
        Resources.DOWNLOAD_SUCCESS_TITLE,
        Resources.DOWNLOAD_SUCCESS_MESSAGE,
        Resources.DOWNLOAD_FAILED_TITLE,
        Resources.CLEAR_CONFIRM_TITLE,
        Resources.CLEAR_CONFIRM_MESSAGE,
        Resources.CLEAR_CONFIRM_YES,
        Resources.CLEAR_CONFIRM_NO,
        Resources.CLEAR_SUCCESS_TITLE,
        Resources.CLEAR_SUCCESS_MESSAGE,
        Resources.OPEN_FOLDER_FAILED,
        ViaOnly.TITLE,
        ViaOnly.REQUIREMENT,
        ViaOnly.CURRENT,
        ViaOnly.HINT,
        ViaOnly.UNAVAILABLE,
        PlatformOnly.BADGE,
        PlatformOnly.TITLE,
        PlatformOnly.FEATURE,
        PlatformOnly.REQUIREMENT,
        PlatformOnly.CURRENT,
        PlatformOnly.HINT,
        PlatformOnly.CONFIRM,
        ElytraFly.REMOVE_ELYTRA,
        ElytraFly.NEED_ELYTRA,
        PlayerAlarms.JOIN_ALERT_TEXT,
        PlayerAlarms.LEAVE_ALERT_TEXT,
        PlayerAlarms.ENTER_RD_ALERT_TEXT,
        PlayerAlarms.LEAVE_RD_ALERT_TEXT,
        PlayerAlarms.GAMEMODE_ALERT_TEXT,
        PlayerAlarms.GAMEMODE_SURVIVAL,
        PlayerAlarms.GAMEMODE_CREATIVE,
        PlayerAlarms.GAMEMODE_ADVENTURE,
        PlayerAlarms.GAMEMODE_SPECTATOR,
        PlayerAlarms.UNKNOWN_GAMEMODE,
        Notifier.VISUAL_RANGE_ENTER,
        Notifier.VISUAL_RANGE_LEAVE,
        Notifier.ENTITY_SPAWNED,
        Notifier.ENTITY_DESPAWNED,
        Notifier.PEARL_LANDED,
        Notifier.PEARL_LANDED_DETAILS,
        Notifier.TOTEM_POP_ONE,
        Notifier.TOTEM_POP,
        Notifier.TOTEM_DEATH_ONE,
        Notifier.TOTEM_DEATH,
        Notifier.PLAYER_JOINED,
        Notifier.PLAYER_LEFT,
        PlayerInfo.PLAYERS,
        PlayerInfo.DISTANCE,
        PlayerInfo.HEALTH,
        PlayerInfo.POPS,
        PlayerInfo.DIRECTION,
        PlayerInfo.EMPTY,
        Notifications.NO_SLOWDOWN_DISABLED_WATER,
        Notifications.NO_SLOWDOWN_DISABLED_FALLING,
        Notifications.NO_SLOWDOWN_DISABLED_PEARL,
        Notifications.TRANSACTION_COUNT_TOO_HIGH,
        Notifications.SCAFFOLD_FLYING_WARNING,
        Notifications.SCAFFOLD_TOGGLE_ON_TELEPORT,
        Notifications.SERVERBOUND_PACKET_FLUSH_FAILED,
        Notifications.CLIENTBOUND_PACKET_FLUSH_FAILED,
        Notifications.KEY_FRIEND_ADDED,
        Notifications.KEY_FRIEND_REMOVED,
        AntiAFK.EMPTY_MESSAGES,
        FeetTrap.NO_BLOCK_FOUND,
        AutoTrap.NO_BLOCK_FOUND,
        AutoMine.PACKET_MINE_REQUIRED,
        AutoMine.PACKET_MINE_ENABLED,
        AutoMine.PACKET_MINE_DISABLED,
        DeltaForceMelee.RESOURCE_FAILURE,
        DeltaForceMelee.RETRYING,
        DeltaForceMelee.DOWNLOADING,
        Xray.SHADERS,
        Notifications.PREVIEW_TITLE,
        Notifications.PREVIEW_MESSAGE,
        Via.BASE_CANCEL,
        Via.BASE_REFRESH,
        Via.BASE_SOMETHING_WENT_WRONG,
        Via.BASE_SET_VERSION,
        Via.BASE_CANCEL_AND_RESET,
        Via.BASE_DETECTING_SERVER_VERSION,
        Via.BASE_TARGET_VERSION,
        Via.BASE_SERVER_VERSION,
        Via.BASE_THIS_WILL_REQUIRE_A_RESTART,
        Via.SCREEN_FORCE_VERSION,
        Via.FORCE_VERSION_TITLE,
        Via.JAVA_FAILED_TO_VERIFY_SESSION,
        Via.PACKET_ERROR,
    ) + ThemeEditor.all() + Command.all() + Notebot.all()

    fun all(): List<TranslateComponent> = ALL

    internal object ThemeEditor {
        private val labels = mutableListOf<TranslateComponent>()
        private fun label(key: String) = create("gui", "theme.$key").also { labels.add(it) }
        fun all(): List<TranslateComponent> = labels

        val PRESETS = label("presets")
        val ROLES = label("roles")
        val PREVIEW = label("preview")
        val UNDO = label("undo")
        val REDO = label("redo")
        val RESET = label("reset")
        val RESET_COLOR = label("reset_color")
        val CANCEL = label("cancel")
        val APPLY = label("apply")
        val OPACITY = label("opacity")
        val HEX = label("hex")
        val RED = label("channels.red")
        val GREEN = label("channels.green")
        val BLUE = label("channels.blue")
        val ALPHA = label("channels.alpha")
        val CHANGES = label("changes")
        val INVALID = label("invalid")
        val SAMPLE = label("sample")
        val SAMPLE_TEXT = label("sample_text")
        val SAMPLE_ACTION = label("sample_action")
        val CONTRAST = label("contrast")
        val sections = ThemeSection.entries.associateWith { label("sections.${it.name.lowercase()}") }
        val roles = ThemeRole.entries.associateWith { label("roles.${it.name.lowercase()}") }
    }

    object Keybind {
        val NONE: TranslateComponent = create("keybind", "none")
        val TOGGLE: TranslateComponent = create("keybind", "toggle")
        val HOLD: TranslateComponent = create("keybind", "hold")
        val MOUSE: TranslateComponent = create("keybind", "mouse")
    }

    object Module {
        val VISIBLE: TranslateComponent = create("module", "visible")
        val HIDDEN: TranslateComponent = create("module", "hidden")
        val FAVORITE: TranslateComponent = create("module", "favorite")
        val FAVORITED: TranslateComponent = create("module", "favorited")
        val STATE_PREFIX: TranslateComponent = create("module", "state.prefix")
        val STATE_ENABLED: TranslateComponent = create("module", "state.enabled")
        val STATE_DISABLED: TranslateComponent = create("module", "state.disabled")
        val STATE_TRIGGERED: TranslateComponent = create("module", "state.triggered")
    }

    object Gui {
        val RAINBOW = create("gui", "color.rainbow")
        val RAINBOW_SPEED = create("gui", "color.rainbow speed")
        val SEARCH: TranslateComponent = create("gui", "search")
        val CLIENT_SETTINGS: TranslateComponent = create("gui", "clientsettings")
        val NO_MODULE: TranslateComponent = create("gui", "no_module")
        val MODULES: TranslateComponent = create("gui", "modules")
        val ABOUT_DESCRIPTION: TranslateComponent = create("gui", "about.description")
        val ABOUT_VERSION: TranslateComponent = create("gui", "about.version")
        val ABOUT_MINECRAFT: TranslateComponent = create("gui", "about.minecraft")
        val ABOUT_AUTHORS: TranslateComponent = create("gui", "about.authors")
        val ABOUT_LICENSE: TranslateComponent = create("gui", "about.license")
        val MENU_SINGLEPLAYER = create("gui", "mainmenu.singleplayer")
        val MENU_MULTIPLAYER = create("gui", "mainmenu.multiplayer")
        val MENU_ALT_MANAGER = create("gui", "mainmenu.altmanager")
        val MENU_GUI = create("gui", "mainmenu.gui")
        val MENU_OPTIONS = create("gui", "mainmenu.options")
        val MENU_EXIT = create("gui", "mainmenu.exit")
        val ACCOUNTS_TITLE: TranslateComponent = create("gui", "accounts.title")
        val ACCOUNTS_EMPTY: TranslateComponent = create("gui", "accounts.empty")
        val ACCOUNTS_CURRENT: TranslateComponent = create("gui", "accounts.current")
        val ACCOUNTS_CURRENT_ACCOUNT: TranslateComponent = create("gui", "accounts.current_account")
        val ACCOUNTS_LOGIN: TranslateComponent = create("gui", "accounts.login")
        val ACCOUNTS_DELETE_CONFIRM: TranslateComponent = create("gui", "accounts.delete.confirm")
        val ACCOUNTS_DELETE_TITLE: TranslateComponent = create("gui", "accounts.delete.title")
        val ACCOUNTS_DELETE_HINT: TranslateComponent = create("gui", "accounts.delete.hint")
        val ACCOUNTS_ADD_TITLE: TranslateComponent = create("gui", "accounts.add.title")
        val ACCOUNTS_BUSY: TranslateComponent = create("gui", "accounts.busy")
        val ACCOUNTS_CANCEL: TranslateComponent = create("gui", "accounts.cancel")
        val ACCOUNTS_ADD: TranslateComponent = create("gui", "accounts.add")
        val ACCOUNTS_ADD_CRACKED: TranslateComponent = create("gui", "accounts.add.cracked")
        val ACCOUNTS_ADD_ALTENING: TranslateComponent = create("gui", "accounts.add.altening")
        val ACCOUNTS_ADD_SESSION: TranslateComponent = create("gui", "accounts.add.session")
        val ACCOUNTS_ADD_MICROSOFT: TranslateComponent = create("gui", "accounts.add.microsoft")
        val ACCOUNTS_NAME_PLACEHOLDER: TranslateComponent = create("gui", "accounts.name.placeholder")
        val ACCOUNTS_TOKEN_PLACEHOLDER: TranslateComponent = create("gui", "accounts.token.placeholder")
        val ACCOUNTS_WAITING_MICROSOFT: TranslateComponent = create("gui", "accounts.waiting.microsoft")
        val ACCOUNTS_MICROSOFT_ERROR: TranslateComponent = create("gui", "accounts.microsoft.error")
        val ACCOUNTS_SEARCH_PLACEHOLDER: TranslateComponent = create("gui", "accounts.search.placeholder")
        val ACCOUNTS_SEARCH_EMPTY: TranslateComponent = create("gui", "accounts.search.empty")
        val ACCOUNTS_SORT_ADDED: TranslateComponent = create("gui", "accounts.sort.added")
        val ACCOUNTS_SORT_NAME: TranslateComponent = create("gui", "accounts.sort.name")
        val ACCOUNTS_SORT_TYPE: TranslateComponent = create("gui", "accounts.sort.type")
        val ACCOUNTS_EMPTY_HINT: TranslateComponent = create("gui", "accounts.empty.hint")
        val ACCOUNTS_SKIN_BUTTON: TranslateComponent = create("gui", "accounts.skin.button")
        val ACCOUNTS_SKIN_TITLE: TranslateComponent = create("gui", "accounts.skin.title")
        val ACCOUNTS_SKIN_HINT: TranslateComponent = create("gui", "accounts.skin.hint")
        val ACCOUNTS_SKIN_CHOOSE: TranslateComponent = create("gui", "accounts.skin.choose")
        val ACCOUNTS_SKIN_NONE: TranslateComponent = create("gui", "accounts.skin.none")
        val ACCOUNTS_SKIN_CONFIRM: TranslateComponent = create("gui", "accounts.skin.confirm")
        val ACCOUNTS_SKIN_BUSY: TranslateComponent = create("gui", "accounts.skin.busy")
        val ACCOUNTS_SKIN_ERROR: TranslateComponent = create("gui", "accounts.skin.error")
        val ACCOUNTS_CAPE_BUTTON: TranslateComponent = create("gui", "accounts.cape.button")
        val ACCOUNTS_CAPE_TITLE: TranslateComponent = create("gui", "accounts.cape.title")
        val ACCOUNTS_CAPE_NONE: TranslateComponent = create("gui", "accounts.cape.none")
        val ACCOUNTS_CAPE_SELECT: TranslateComponent = create("gui", "accounts.cape.select")
        val ACCOUNTS_CAPE_SELECTED: TranslateComponent = create("gui", "accounts.cape.selected")
        val ACCOUNTS_CAPE_LOADING: TranslateComponent = create("gui", "accounts.cape.loading")
        val ACCOUNTS_CAPE_ERROR: TranslateComponent = create("gui", "accounts.cape.error")
        val ACCOUNTS_CAPE_EMPTY: TranslateComponent = create("gui", "accounts.cape.empty")
        val ACCOUNTS_CAPE_SEARCH: TranslateComponent = create("gui", "accounts.cape.search")
        val ACCOUNTS_CAPE_SELECT_ERROR: TranslateComponent = create("gui", "accounts.cape.select_error")
        val ACCOUNTS_CAPE_SEARCH_EMPTY: TranslateComponent = create("gui", "accounts.cape.search_empty")
        val ACCOUNTS_NETWORK_RATE_LIMIT: TranslateComponent = create("gui", "accounts.network.rate_limit")
        val ACCOUNTS_NETWORK_UNAUTHORIZED: TranslateComponent = create("gui", "accounts.network.unauthorized")
        val ACCOUNTS_UUID_FORMAT: TranslateComponent = create("gui", "accounts.uuid.format")
        val ACCOUNTS_UUID_HYPHENATED: TranslateComponent = create("gui", "accounts.uuid.hyphenated")
        val ACCOUNTS_UUID_HEXADECIMAL: TranslateComponent = create("gui", "accounts.uuid.hexadecimal")
        val ACCOUNTS_UUID_INT_ARRAY: TranslateComponent = create("gui", "accounts.uuid.int_array")
        val ACCOUNTS_UUID_NONE: TranslateComponent = create("gui", "accounts.uuid.none")
        val ACCOUNTS_PREVIEW_ELYTRA: TranslateComponent = create("gui", "accounts.preview.elytra")
        val TAB_GENERAL: TranslateComponent = create("gui", "tab.general")
        val TAB_FRIEND: TranslateComponent = create("gui", "tab.friend")
        val TAB_CONFIG: TranslateComponent = create("gui", "tab.config")
        val FRIEND_EMPTY: TranslateComponent = create("gui", "friend.empty")
        val NO_SETTINGS: TranslateComponent = create("gui", "no_settings")
        val FRIEND_INPUT_PLACEHOLDER: TranslateComponent = create("gui", "friend.input.placeholder")
        val CONFIG_INPUT_PLACEHOLDER: TranslateComponent = create("gui", "config.input.placeholder")
        val CONFIG_CURRENT: TranslateComponent = create("gui", "config.current")
        val CONFIG_SWITCH_HINT: TranslateComponent = create("gui", "config.switch_hint")
        val CONFIG_EMPTY: TranslateComponent = create("gui", "config.empty")
        val CONFIG_ACTION_SAVE_AS: TranslateComponent = create("gui", "config.action.saveas")
        val CONFIG_ACTION_RELOAD: TranslateComponent = create("gui", "config.action.reload")
        val CONFIG_ACTION_EXPORT: TranslateComponent = create("gui", "config.action.export")
        val CONFIG_ACTION_IMPORT: TranslateComponent = create("gui", "config.action.import")
        val CONFIG_ACTION_NEW: TranslateComponent = create("gui", "config.action.new")
        val CONFIG_ACTION_OPEN_FOLDER: TranslateComponent = create("gui", "config.action.open_folder")
        val CONFIG_DELETE_CONFIRM_TITLE: TranslateComponent = create("gui", "config.delete.confirm.title")
        val CONFIG_DELETE_CONFIRM_MESSAGE: TranslateComponent = create("gui", "config.delete.confirm.message")
        val CONFIG_DELETE_CONFIRM_CONFIRM: TranslateComponent = create("gui", "config.delete.confirm.confirm")
        val CONFIG_DELETE_CONFIRM_CANCEL: TranslateComponent = create("gui", "config.delete.confirm.cancel")
        val CONFIG_ERROR_TITLE: TranslateComponent = create("gui", "config.error.title")
        val CONFIG_ERROR_OK: TranslateComponent = create("gui", "config.error.ok")
        val CONFIG_ERROR_SAVE: TranslateComponent = create("gui", "config.error.save")
        val CONFIG_ERROR_RELOAD: TranslateComponent = create("gui", "config.error.reload")
        val CONFIG_ERROR_EXPORT: TranslateComponent = create("gui", "config.error.export")
        val CONFIG_ERROR_IMPORT: TranslateComponent = create("gui", "config.error.import")
        val CONFIG_ERROR_OPEN_FOLDER: TranslateComponent = create("gui", "config.error.open_folder")
        val CONFIG_ERROR_SWITCH: TranslateComponent = create("gui", "config.error.switch")
        val CONFIG_ERROR_DELETE: TranslateComponent = create("gui", "config.error.delete")
        val CONFIG_ERROR_DELETE_LAST: TranslateComponent = create("gui", "config.error.delete_last")
        val CONFIG_EXPORT_SUCCESS_TITLE: TranslateComponent = create("gui", "config.export.success.title")
        val CONFIG_EXPORT_SUCCESS_MESSAGE: TranslateComponent = create("gui", "config.export.success.message")
        val DROPDOWN_HUD: TranslateComponent = create("gui", "dropdown.hud")
        val DROPDOWN_COLLAPSE_ALL: TranslateComponent = create("gui", "dropdown.collapse_all")
        val DROPDOWN_STATUS_SAVED: TranslateComponent = create("gui", "dropdown.status.saved")
        val DROPDOWN_STATUS_RELOADED: TranslateComponent = create("gui", "dropdown.status.reloaded")
        val DROPDOWN_STATUS_EXPORTED: TranslateComponent = create("gui", "dropdown.status.exported")
        val DROPDOWN_STATUS_IMPORTED: TranslateComponent = create("gui", "dropdown.status.imported")
        val DROPDOWN_STATUS_DELETED: TranslateComponent = create("gui", "dropdown.status.deleted")
        val DROPDOWN_STATUS_SWITCHED: TranslateComponent = create("gui", "dropdown.status.switched")
        val DROPDOWN_STATUS_CREATED: TranslateComponent = create("gui", "dropdown.status.created")
        val DROPDOWN_HINT_SEARCH: TranslateComponent = create("gui", "dropdown.hint.search")
        val DROPDOWN_HINT_PANELS: TranslateComponent = create("gui", "dropdown.hint.panels")
        val DROPDOWN_HINT_DRAG: TranslateComponent = create("gui", "dropdown.hint.drag")
        val DROPDOWN_HINT_SNAP: TranslateComponent = create("gui", "dropdown.hint.snap")
        val INSPECTOR: TranslateComponent = create("gui", "inspector")
        val INSPECTOR_SELECT: TranslateComponent = create("gui", "inspector.select")
        val LIST_ENTRIES: TranslateComponent = create("gui", "list.entries")
        val LIST_BLOCKS: TranslateComponent = create("gui", "list.blocks")
        val LIST_ITEMS: TranslateComponent = create("gui", "list.items")
        val LIST_ENTITIES: TranslateComponent = create("gui", "list.entities")
        val LIST_SOUNDS: TranslateComponent = create("gui", "list.sounds")
        val LIST_PARTICLES: TranslateComponent = create("gui", "list.particles")
        val LIST_ENCHANTMENTS: TranslateComponent = create("gui", "list.enchantments")
        val LIST_EFFECTS: TranslateComponent = create("gui", "list.effects")
        val LIST_SELECTED: TranslateComponent = create("gui", "list.selected")
        val LIST_TYPE_TO_ADD: TranslateComponent = create("gui", "list.type_to_add")
        val LIST_SEARCH: TranslateComponent = create("gui", "list.search")
        val LIST_ALL: TranslateComponent = create("gui", "list.all")
        val LIST_AVAILABLE: TranslateComponent = create("gui", "list.available")
        val LIST_SELECTED_HEADER: TranslateComponent = create("gui", "list.selected_header")
    }

    object Resources {
        val VIDEO: TranslateComponent = create("gui", "resource.video")
        val LIGHT_TRAILS: TranslateComponent = create("gui", "resource.light_trails")
        val FFMPEG: TranslateComponent = create("gui", "resource.ffmpeg")
        val TITLE: TranslateComponent = create("gui", "resource.title")
        val STATUS_READY: TranslateComponent = create("gui", "resource.status.ready")
        val STATUS_MISSING: TranslateComponent = create("gui", "resource.status.missing")
        val STATUS_DOWNLOADING: TranslateComponent = create("gui", "resource.status.downloading")
        val BUTTON_DOWNLOAD: TranslateComponent = create("gui", "resource.button.download")
        val BUTTON_RETRY: TranslateComponent = create("gui", "resource.button.retry")
        val BUTTON_CANCEL: TranslateComponent = create("gui", "resource.button.cancel")
        val BUTTON_CLOSE: TranslateComponent = create("gui", "resource.button.close")
        val BUTTON_DONE: TranslateComponent = create("gui", "resource.button.done")
        val BUTTON_BACKGROUND: TranslateComponent = create("gui", "resource.button.background")
        val BUTTON_STOP: TranslateComponent = create("gui", "resource.button.stop")
        val HINT: TranslateComponent = create("gui", "resource.hint")
        val DOWNLOADING: TranslateComponent = create("gui", "resource.downloading")
        val JOB_PREPARING: TranslateComponent = create("gui", "resource.job.preparing")
        val JOB_DETAILS: TranslateComponent = create("gui", "resource.job.details")
        val FAILED: TranslateComponent = create("gui", "resource.failed")
        val DOWNLOAD_SUCCESS_TITLE: TranslateComponent = create("gui", "resource.success.title")
        val DOWNLOAD_SUCCESS_MESSAGE: TranslateComponent = create("gui", "resource.success.message")
        val DOWNLOAD_FAILED_TITLE: TranslateComponent = create("gui", "resource.failed.title")
        val CLEAR_CONFIRM_TITLE: TranslateComponent = create("gui", "resource.clear.title")
        val CLEAR_CONFIRM_MESSAGE: TranslateComponent = create("gui", "resource.clear.message")
        val CLEAR_CONFIRM_YES: TranslateComponent = create("gui", "resource.clear.yes")
        val CLEAR_CONFIRM_NO: TranslateComponent = create("gui", "resource.clear.no")
        val CLEAR_SUCCESS_TITLE: TranslateComponent = create("gui", "resource.cleared.title")
        val CLEAR_SUCCESS_MESSAGE: TranslateComponent = create("gui", "resource.cleared.message")
        val OPEN_FOLDER_FAILED: TranslateComponent = create("gui", "resource.open_folder_failed")
    }

    object ViaOnly {
        val TITLE: TranslateComponent = create("gui", "via_only.title")
        val REQUIREMENT: TranslateComponent = create("gui", "via_only.requirement")
        val CURRENT: TranslateComponent = create("gui", "via_only.current")
        val HINT: TranslateComponent = create("gui", "via_only.hint")
        val UNAVAILABLE: TranslateComponent = create("gui", "via_only.unavailable")
    }

    object PlatformOnly {
        val BADGE: TranslateComponent = create("gui", "platform.badge")
        val TITLE: TranslateComponent = create("gui", "platform.title")
        val FEATURE: TranslateComponent = create("gui", "platform.feature")
        val REQUIREMENT: TranslateComponent = create("gui", "platform.requirement")
        val CURRENT: TranslateComponent = create("gui", "platform.current")
        val HINT: TranslateComponent = create("gui", "platform.hint")
        val CONFIRM: TranslateComponent = create("gui", "platform.confirm")
    }

    object ElytraFly {
        val REMOVE_ELYTRA: TranslateComponent = create("modules.elytra fly", "remove_elytra")
        val NEED_ELYTRA: TranslateComponent = create("modules.elytra fly", "need_elytra")
    }

    object Notebot {
        private val entries = mutableListOf<TranslateComponent>()
        private fun entry(key: String) = create("modules.notebot", "messages.$key").also { entries.add(it) }
        fun all(): List<TranslateComponent> = entries

        val LIBRARY = entry("library")
        val ALL = entry("all")
        val NBS = entry("nbs")
        val TXT = entry("txt")
        val CLEAR_SEARCH = entry("clear_search")
        val CLEAR_FILTERS = entry("clear_filters")
        val EMPTY_TITLE = entry("empty_title")
        val READY = entry("ready")
        val TUNING_LEFT = entry("tuning_left")
        val RANDOM_PREVIEW = entry("random_preview")
        val PLAY_BLOCKS = entry("play_blocks")
        val PREVIOUS = entry("previous")
        val NEXT = entry("next")
        val SEARCH = entry("search")
        val FOLDER = entry("folder")
        val REFRESH = entry("refresh")
        val RANDOM = entry("random")
        val PLAY = entry("play")
        val PREVIEW = entry("preview")
        val PAUSE = entry("pause")
        val RESUME = entry("resume")
        val STOP = entry("stop")
        val BACK = entry("back")
        val EMPTY = entry("empty")
        val NO_MATCH = entry("no_match")
        val FOLDER_ERROR = entry("folder_error")
        val NOT_FOUND = entry("not_found")
        val LOAD_ERROR = entry("load_error")
        val SKIPPED = entry("skipped")
        val SURVIVAL = entry("survival")
        val INSTANT_BREAK = entry("instant_break")
        val NO_BLOCKS = entry("no_blocks")
        val NO_INSTRUMENTS = entry("no_instruments")
        val MISSING = entry("missing")
        val INVALID_BLOCK = entry("invalid_block")
        val TUNE_FAILED = entry("tune_failed")
        val SNEAKING = entry("sneaking")
        val EMPTY_HAND = entry("empty_hand")
        val AIM = entry("aim")
        val IDLE = entry("idle")
        val LOADING = entry("loading")
        val TUNING = entry("tuning")
        val CHECKING = entry("checking")
        val PLAYING = entry("playing")
        val PREVIEWING = entry("previewing")
        val PAUSED = entry("paused")
    }

    object PlayerAlarms {
        val JOIN_ALERT_TEXT: TranslateComponent = create("modules.player alarms", "join_alert_text")
        val LEAVE_ALERT_TEXT: TranslateComponent = create("modules.player alarms", "leave_alert_text")
        val ENTER_RD_ALERT_TEXT: TranslateComponent = create("modules.player alarms", "enter_rd_alert_text")
        val LEAVE_RD_ALERT_TEXT: TranslateComponent = create("modules.player alarms", "leave_rd_alert_text")
        val GAMEMODE_ALERT_TEXT: TranslateComponent = create("modules.player alarms", "gamemode_alert_text")
        val GAMEMODE_SURVIVAL: TranslateComponent = create("modules.player alarms", "gamemode.survival")
        val GAMEMODE_CREATIVE: TranslateComponent = create("modules.player alarms", "gamemode.creative")
        val GAMEMODE_ADVENTURE: TranslateComponent = create("modules.player alarms", "gamemode.adventure")
        val GAMEMODE_SPECTATOR: TranslateComponent = create("modules.player alarms", "gamemode.spectator")
        val UNKNOWN_GAMEMODE: TranslateComponent = create("modules.player alarms", "unknown_gamemode")
    }

    object Notifier {
        val VISUAL_RANGE_ENTER: TranslateComponent = create("modules.notifier", "message.visual_range_enter")
        val VISUAL_RANGE_LEAVE: TranslateComponent = create("modules.notifier", "message.visual_range_leave")
        val ENTITY_SPAWNED: TranslateComponent = create("modules.notifier", "message.entity_spawned")
        val ENTITY_DESPAWNED: TranslateComponent = create("modules.notifier", "message.entity_despawned")
        val PEARL_LANDED: TranslateComponent = create("modules.notifier", "message.pearl_landed")
        val PEARL_LANDED_DETAILS: TranslateComponent = create("modules.notifier", "message.pearl_landed_details")
        val TOTEM_POP_ONE: TranslateComponent = create("modules.notifier", "message.totem_pop_one")
        val TOTEM_POP: TranslateComponent = create("modules.notifier", "message.totem_pop")
        val TOTEM_DEATH_ONE: TranslateComponent = create("modules.notifier", "message.totem_death_one")
        val TOTEM_DEATH: TranslateComponent = create("modules.notifier", "message.totem_death")
        val PLAYER_JOINED: TranslateComponent = create("modules.notifier", "message.player_joined")
        val PLAYER_LEFT: TranslateComponent = create("modules.notifier", "message.player_left")
    }

    object PlayerInfo {
        val PLAYERS: TranslateComponent = create("elements.player info", "players")
        val DISTANCE: TranslateComponent = create("elements.player info", "distance")
        val HEALTH: TranslateComponent = create("elements.player info", "health")
        val POPS: TranslateComponent = create("elements.player info", "pops")
        val DIRECTION: TranslateComponent = create("elements.player info", "direction")
        val EMPTY: TranslateComponent = create("elements.player info", "empty")
    }

    object Notifications {
        val PREVIEW_TITLE: TranslateComponent = create("elements.notifications", "preview.title")
        val PREVIEW_MESSAGE: TranslateComponent = create("elements.notifications", "preview.message")
        val NO_SLOWDOWN_DISABLED_WATER: TranslateComponent = create("notification", "no_slowdown_disabled_water")
        val NO_SLOWDOWN_DISABLED_FALLING: TranslateComponent = create("notification", "no_slowdown_disabled_falling")
        val NO_SLOWDOWN_DISABLED_PEARL: TranslateComponent = create("notification", "no_slowdown_disabled_pearl")
        val TRANSACTION_COUNT_TOO_HIGH: TranslateComponent = create("notification", "transaction_count_too_high")
        val SCAFFOLD_FLYING_WARNING: TranslateComponent = create("notification", "scaffold_flying_warning")
        val SCAFFOLD_TOGGLE_ON_TELEPORT: TranslateComponent = create("notification", "scaffold_toggle_on_teleport")
        val SERVERBOUND_PACKET_FLUSH_FAILED: TranslateComponent =
            create("notification", "serverbound_packet_flush_failed")
        val CLIENTBOUND_PACKET_FLUSH_FAILED: TranslateComponent =
            create("notification", "clientbound_packet_flush_failed")
        val KEY_FRIEND_ADDED: TranslateComponent = create("notification", "key_friend_added")
        val KEY_FRIEND_REMOVED: TranslateComponent = create("notification", "key_friend_removed")
    }

    object AntiAFK {
        val EMPTY_MESSAGES: TranslateComponent = create("modules.anti afk", "empty messages")
    }

    object FeetTrap {
        val NO_BLOCK_FOUND: TranslateComponent = create("modules.feet trap", "no_block_found")
    }

    object SelfTrap {
        val NO_BLOCK_FOUND: TranslateComponent = create("modules.self trap", "no_block_found")
    }

    object AutoTrap {
        val NO_BLOCK_FOUND: TranslateComponent = create("modules.auto trap", "no_block_found")
    }

    object AutoMine {
        val PACKET_MINE_REQUIRED: TranslateComponent = create("modules.auto mine", "packet_mine_required")
        val PACKET_MINE_ENABLED: TranslateComponent = create("modules.auto mine", "packet_mine_enabled")
        val PACKET_MINE_DISABLED: TranslateComponent = create("modules.auto mine", "packet_mine_disabled")
    }

    object DeltaForceMelee {
        val RESOURCE_FAILURE: TranslateComponent = create("modules.delta force melee", "runtime.resource-failure")
        val RETRYING: TranslateComponent = create("modules.delta force melee", "runtime.retrying")
        val DOWNLOADING: TranslateComponent = create("modules.delta force melee", "runtime.downloading")
    }

    object Xray {
        val SHADERS: TranslateComponent = create("modules.xray", "shaders")
    }

    object Via {
        val BASE_CANCEL: TranslateComponent = create("via", "base.cancel")
        val BASE_REFRESH: TranslateComponent = create("via", "base.refresh")
        val BASE_SOMETHING_WENT_WRONG: TranslateComponent = create("via", "base.something_went_wrong")
        val BASE_SET_VERSION: TranslateComponent = create("via", "base.set_version")
        val BASE_CANCEL_AND_RESET: TranslateComponent = create("via", "base.cancel_and_reset")
        val BASE_DETECTING_SERVER_VERSION: TranslateComponent = create("via", "base.detecting_server_version")
        val BASE_TARGET_VERSION: TranslateComponent = create("via", "base.target_version")
        val BASE_SERVER_VERSION: TranslateComponent = create("via", "base.server_version")
        val BASE_THIS_WILL_REQUIRE_A_RESTART: TranslateComponent = create("via", "base.this_will_require_a_restart")
        val SCREEN_FORCE_VERSION: TranslateComponent = create("via", "screen.force_version")
        val FORCE_VERSION_TITLE: TranslateComponent = create("via", "force_version.title")
        val JAVA_FAILED_TO_VERIFY_SESSION: TranslateComponent = create("via", "java.failed_to_verify_session")
        val PACKET_ERROR: TranslateComponent = create("via", "translation.packet_error")
    }

    object Command {
        private val entries = mutableListOf<TranslateComponent>()
        private fun entry(key: String) = create("command", key).also { entries.add(it) }
        fun all(): List<TranslateComponent> = entries

        val HELP_TITLE = entry("help.title")
        val HELP_USAGE = entry("help.usage")
        val HELP_ALIASES = entry("help.aliases")
        val HELP_DESCRIPTION = entry("help.description")
        val HELP_EXAMPLES = entry("help.examples")
        val HELP_CLICK_EXAMPLE = entry("help.click_example")
        val HELP_LIST_HEADER = entry("help.list_header")
        val HELP_UNKNOWN_COMMAND = entry("help.unknown_command")
        val DID_YOU_MEAN = entry("did_you_mean")

        val DESC_HELP = entry("desc.help")
        val DESC_PREFIX = entry("desc.prefix")
        val DESC_MODULE = entry("desc.module")
        val DESC_BIND = entry("desc.bind")
        val DESC_FRIEND = entry("desc.friend")
        val DESC_CONFIG = entry("desc.config")
        val DESC_RESET = entry("desc.reset")
        val DESC_HCLIP = entry("desc.hclip")
        val DESC_VCLIP = entry("desc.vclip")
        val DESC_CALC = entry("desc.calc")
        val DESC_NOTEBOT = entry("desc.notebot")
        val DESC_DEBUGBRIDGE = entry("desc.debugbridge")
        val DESC_RECORD = entry("desc.record")

        val PREFIX_CURRENT = entry("prefix.current")
        val PREFIX_CHANGED = entry("prefix.changed")
        val PREFIX_INVALID = entry("prefix.invalid")

        val MODULE_NONE_ENABLED = entry("module.none_enabled")
        val MODULE_ENABLED_LIST = entry("module.enabled_list")
        val MODULE_NOT_FOUND = entry("module.not_found")
        val MODULE_ALREADY_STATE = entry("module.already_state")

        val BIND_CURRENT = entry("bind.current")
        val BIND_CURRENT_KEY = entry("bind.current_key")
        val BIND_UPDATED = entry("bind.updated")
        val BIND_CLEARED = entry("bind.cleared")
        val BIND_UNKNOWN_KEY = entry("bind.unknown_key")
        val BIND_INVALID_MODE = entry("bind.invalid_mode")
        val BIND_MODE_UPDATED = entry("bind.mode_updated")
        val BIND_NOT_BINDABLE = entry("bind.not_bindable")
        val BIND_MODE_UNSUPPORTED = entry("bind.mode_unsupported")

        val FRIEND_EMPTY = entry("friend.empty")
        val FRIEND_LIST_HEADER = entry("friend.list_header")
        val FRIEND_INVALID_NAME = entry("friend.invalid_name")
        val FRIEND_ALREADY_EXISTS = entry("friend.already_exists")
        val FRIEND_ADDED = entry("friend.added")
        val FRIEND_NOT_FOUND = entry("friend.not_found")
        val FRIEND_REMOVED = entry("friend.removed")
        val FRIEND_CLEARED = entry("friend.cleared")

        val CONFIG_LIST_HEADER = entry("config.list_header")
        val CONFIG_SAVED = entry("config.saved")
        val CONFIG_LOADED = entry("config.loaded")
        val CONFIG_RELOADED = entry("config.reloaded")
        val CONFIG_CREATED = entry("config.created")
        val CONFIG_DELETED = entry("config.deleted")
        val CONFIG_DELETE_FAILED = entry("config.delete_failed")
        val CONFIG_RESET_MODULE = entry("config.reset_module")
        val CONFIG_RESET_SETTING = entry("config.reset_setting")
        val CONFIG_SETTING_NOT_FOUND = entry("config.setting_not_found")
        val CONFIG_SETTING_UPDATED = entry("config.setting_updated")
        val CONFIG_INVALID_ENUM = entry("config.invalid_enum")
        val CONFIG_INVALID_COLOR = entry("config.invalid_color")
        val CONFIG_INVALID_ID = entry("config.invalid_id")
        val CONFIG_TRIGGERED = entry("config.triggered")

        val RESET_GUI = entry("reset.gui")
        val RESET_ALL_MODULES = entry("reset.all_modules")
        val RESET_ALL = entry("reset.all")

        val PLAYER_NOT_IN_WORLD = entry("player_not_in_world")
        val CLIP_TELEPORTED = entry("clip.teleported")
        val CALC_INVALID_EXPRESSION = entry("calc.invalid_expression")
        val CALC_NOT_FINITE = entry("calc.not_finite")

        val DEBUGBRIDGE_STATUS_RUNNING = entry("debugbridge.status_running")
        val DEBUGBRIDGE_STATUS_STOPPED = entry("debugbridge.status_stopped")
        val DEBUGBRIDGE_STARTED = entry("debugbridge.started")
        val DEBUGBRIDGE_STOPPED = entry("debugbridge.stopped")
        val DEBUGBRIDGE_PORT_UPDATED = entry("debugbridge.port_updated")
        val DEBUGBRIDGE_FAILED = entry("debugbridge.failed")

        val RECORD_STATUS_ACTIVE = entry("record.status_active")
        val RECORD_STATUS_IDLE = entry("record.status_idle")
        val RECORD_STARTED = entry("record.started")
        val RECORD_STOPPED = entry("record.stopped")
        val RECORD_NOT_RUNNING = entry("record.not_running")
        val RECORD_CHUNKS_CAPTURED = entry("record.chunks_captured")
        val RECORD_LIST_EMPTY = entry("record.list_empty")
        val RECORD_LIST_HEADER = entry("record.list_header")
    }

    fun component(translation: TranslateComponent, vararg args: Any?): MutableComponent {
        var text = translation.getTranslatedName()
        if (args.isNotEmpty()) {
            text = String.format(Locale.ROOT, text, *args)
        }
        return Component.literal(text)
    }

}

private fun create(prefix: String, suffix: String): TranslateComponent {
    return EpsilonTranslateComponent.create(prefix, suffix)
}
