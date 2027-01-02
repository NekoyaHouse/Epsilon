"""Typed data models for Epsilon DebugBridge responses and recorder options."""

from __future__ import annotations

import base64
import math
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Sequence


@dataclass(frozen=True)
class HealthInfo:
    """Response from ``GET /health``."""

    name: str
    epsilon_version: str
    tool_count: int
    recording: bool
    running: bool
    host: str
    port: int
    mcp_endpoint: str
    sse_endpoint: str
    protocol_versions: tuple[str, ...]
    packet_recording: bool = False
    raw: dict[str, Any] = field(default_factory=dict, repr=False)

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> HealthInfo:
        return cls(
            name=str(data.get("name", "")),
            epsilon_version=str(data.get("epsilonVersion", "")),
            tool_count=int(data.get("toolCount", 0)),
            recording=bool(data.get("recording", False)),
            running=bool(data.get("running", False)),
            host=str(data.get("host", "")),
            port=int(data.get("port", 0)),
            mcp_endpoint=str(data.get("mcpEndpoint", "")),
            sse_endpoint=str(data.get("sseEndpoint", "")),
            protocol_versions=tuple(str(v) for v in data.get("protocolVersions", ())),
            packet_recording=bool(data.get("packetRecording", False)),
            raw=data,
        )


@dataclass(frozen=True)
class Screenshot:
    """PNG screenshot captured via ``take_screenshot``."""

    png_bytes: bytes = field(repr=False)
    width: int
    height: int
    original_width: int
    original_height: int
    timestamp_ms: int
    saved_path: Path | None = None
    mime_type: str = "image/png"
    raw: dict[str, Any] = field(default_factory=dict, repr=False)

    @property
    def size(self) -> tuple[int, int]:
        return (self.width, self.height)

    def save(self, path: str | Path) -> Path:
        """Write PNG bytes to *path* (creating parent directories if needed)."""
        dest = Path(path)
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(self.png_bytes)
        return dest

    def to_base64(self) -> str:
        """Return base64-encoded PNG string."""
        return base64.b64encode(self.png_bytes).decode("ascii")


@dataclass(frozen=True)
class WidgetInfo:
    """Clickable widget bounds returned inside ``get_screen_info``."""

    type: str
    message: str
    x: float
    y: float
    width: float
    height: float
    center_x: float
    center_y: float
    active: bool
    visible: bool
    raw: dict[str, Any] = field(repr=False)

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> WidgetInfo:
        return cls(
            type=str(data.get("type", "")),
            message=str(data.get("message", "")),
            x=float(data.get("x", 0.0)),
            y=float(data.get("y", 0.0)),
            width=float(data.get("width", 0.0)),
            height=float(data.get("height", 0.0)),
            center_x=float(data.get("centerX", 0.0)),
            center_y=float(data.get("centerY", 0.0)),
            active=bool(data.get("active", False)),
            visible=bool(data.get("visible", False)),
            raw=data,
        )


@dataclass(frozen=True)
class ScreenInfo:
    """Current GUI screen geometry, cursor position, and widgets."""

    has_screen: bool
    screen_class: str
    screen_simple_name: str
    screen_title: str
    window_active: bool
    mouse_grabbed: bool
    gui_scaled_width: int
    gui_scaled_height: int
    screen_width: int
    screen_height: int
    framebuffer_width: int
    framebuffer_height: int
    gui_scale: int
    mouse_gui_x: float
    mouse_gui_y: float
    widgets: tuple[WidgetInfo, ...]
    raw: dict[str, Any] = field(repr=False)

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> ScreenInfo:
        widgets = tuple(WidgetInfo.from_dict(w) for w in data.get("widgets", ()))
        return cls(
            has_screen=bool(data.get("hasScreen", False)),
            screen_class=str(data.get("screenClass", "")),
            screen_simple_name=str(data.get("screenSimpleName", "")),
            screen_title=str(data.get("screenTitle", "")),
            window_active=bool(data.get("windowActive", False)),
            mouse_grabbed=bool(data.get("mouseGrabbed", False)),
            gui_scaled_width=int(data.get("guiScaledWidth", 0)),
            gui_scaled_height=int(data.get("guiScaledHeight", 0)),
            screen_width=int(data.get("screenWidth", 0)),
            screen_height=int(data.get("screenHeight", 0)),
            framebuffer_width=int(data.get("framebufferWidth", 0)),
            framebuffer_height=int(data.get("framebufferHeight", 0)),
            gui_scale=int(data.get("guiScale", 1)),
            mouse_gui_x=float(data.get("mouseGuiX", 0.0)),
            mouse_gui_y=float(data.get("mouseGuiY", 0.0)),
            widgets=widgets,
            raw=data,
        )

    def find_widget(
        self,
        text: str,
        *,
        exact: bool = False,
        active_only: bool = True,
        visible_only: bool = True,
    ) -> WidgetInfo | None:
        """Find the first widget matching *text* (case-insensitive)."""
        query = text.strip().lower()
        for widget in self.widgets:
            if active_only and not widget.active:
                continue
            if visible_only and not widget.visible:
                continue
            label = widget.message.strip().lower()
            if (exact and label == query) or (not exact and query in label):
                return widget
        return None


@dataclass(frozen=True)
class ItemInfo:
    """Serialized Minecraft ``ItemStack``."""

    id: str
    count: int
    slot: int | None
    display_name: str
    custom_name: str | None
    empty: bool
    damageable: bool
    damage: int | None
    max_damage: int | None
    remaining_durability: int | None
    durability_ratio: float | None
    unbreakable: bool
    enchantments: tuple[dict[str, Any], ...]
    is_food: bool
    potion: str | None
    potion_effects: tuple[dict[str, Any], ...]
    raw: dict[str, Any] = field(repr=False)

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> ItemInfo:
        return cls(
            id=str(data.get("id", "minecraft:air")),
            count=int(data.get("count", 0)),
            slot=int(data["slot"]) if "slot" in data and data["slot"] is not None else None,
            display_name=str(data.get("displayName", "")),
            custom_name=str(data["customName"]) if data.get("customName") is not None else None,
            empty=bool(data.get("empty", False)),
            damageable=bool(data.get("damageable", False)),
            damage=int(data["damage"]) if data.get("damage") is not None else None,
            max_damage=int(data["maxDamage"]) if data.get("maxDamage") is not None else None,
            remaining_durability=(
                int(data["remainingDurability"]) if data.get("remainingDurability") is not None else None
            ),
            durability_ratio=float(data["durabilityRatio"]) if data.get("durabilityRatio") is not None else None,
            unbreakable=bool(data.get("unbreakable", False)),
            enchantments=tuple(data.get("enchantments", ())),
            is_food=bool(data.get("isFood", False)),
            potion=str(data["potion"]) if data.get("potion") is not None else None,
            potion_effects=tuple(data.get("potionEffects", ())),
            raw=data,
        )

    def enchantment_level(self, enchant_id: str) -> int:
        """Return enchantment level (0 if absent). Accepts full ID or suffix (e.g. ``sharpness``)."""
        target = enchant_id.lower()
        for ench in self.enchantments:
            eid = str(ench.get("id", "")).lower()
            if eid == target or eid.endswith(f":{target}"):
                return int(ench.get("level", 0))
        return 0

    def has_enchantment(self, enchant_id: str, min_level: int = 1) -> bool:
        return self.enchantment_level(enchant_id) >= min_level


@dataclass(frozen=True)
class PlayerState:
    """Serialized local or remote player kinematics, vitals, and equipment."""

    entity_id: int
    uuid: str
    name: str
    x: float
    y: float
    z: float
    dx: float
    dy: float
    dz: float
    vx: float
    vy: float
    vz: float
    speed: float
    horizontal_speed: float
    yaw: float
    pitch: float
    head_yaw: float
    body_yaw: float
    on_ground: bool
    pose: str
    sprinting: bool
    crouching: bool
    swimming: bool
    fall_flying: bool
    in_water: bool
    in_lava: bool
    health: float
    max_health: float
    absorption: float
    armor: int
    hurt_time: int
    swinging: bool
    is_using_item: bool
    is_blocking: bool
    food: int | None
    saturation: float | None
    attack_cooldown: float | None
    creative: bool | None
    spectator: bool | None
    distance: float | None
    ping: int | None
    game_mode: str | None
    effects: tuple[dict[str, Any], ...]
    equipment: dict[str, ItemInfo]
    input_state: dict[str, Any] | None
    raw: dict[str, Any] = field(repr=False)

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> PlayerState:
        raw_equip = data.get("equipment") or {}
        equipment = {k: ItemInfo.from_dict(v) for k, v in raw_equip.items() if isinstance(v, dict)}
        return cls(
            entity_id=int(data.get("entityId", 0)),
            uuid=str(data.get("uuid", "")),
            name=str(data.get("name", "")),
            x=float(data.get("x", 0.0)),
            y=float(data.get("y", 0.0)),
            z=float(data.get("z", 0.0)),
            dx=float(data.get("dx", 0.0)),
            dy=float(data.get("dy", 0.0)),
            dz=float(data.get("dz", 0.0)),
            vx=float(data.get("vx", 0.0)),
            vy=float(data.get("vy", 0.0)),
            vz=float(data.get("vz", 0.0)),
            speed=float(data.get("speed", 0.0)),
            horizontal_speed=float(data.get("horizontalSpeed", 0.0)),
            yaw=float(data.get("yaw", 0.0)),
            pitch=float(data.get("pitch", 0.0)),
            head_yaw=float(data.get("headYaw", 0.0)),
            body_yaw=float(data.get("bodyYaw", 0.0)),
            on_ground=bool(data.get("onGround", False)),
            pose=str(data.get("pose", "")),
            sprinting=bool(data.get("sprinting", False)),
            crouching=bool(data.get("crouching", False)),
            swimming=bool(data.get("swimming", False)),
            fall_flying=bool(data.get("fallFlying", False)),
            in_water=bool(data.get("inWater", False)),
            in_lava=bool(data.get("inLava", False)),
            health=float(data.get("health", 0.0)),
            max_health=float(data.get("maxHealth", 20.0)),
            absorption=float(data.get("absorption", 0.0)),
            armor=int(data.get("armor", 0)),
            hurt_time=int(data.get("hurtTime", 0)),
            swinging=bool(data.get("swinging", False)),
            is_using_item=bool(data.get("isUsingItem", False)),
            is_blocking=bool(data.get("isBlocking", False)),
            food=int(data["food"]) if data.get("food") is not None else None,
            saturation=float(data["saturation"]) if data.get("saturation") is not None else None,
            attack_cooldown=float(data["attackCooldown"]) if data.get("attackCooldown") is not None else None,
            creative=bool(data["creative"]) if data.get("creative") is not None else None,
            spectator=bool(data["spectator"]) if data.get("spectator") is not None else None,
            distance=float(data["distance"]) if data.get("distance") is not None else None,
            ping=int(data["ping"]) if data.get("ping") is not None else None,
            game_mode=str(data["gameMode"]) if data.get("gameMode") is not None else None,
            effects=tuple(data.get("effects", ())),
            equipment=equipment,
            input_state=data.get("input") if isinstance(data.get("input"), dict) else None,
            raw=data,
        )

    @property
    def pos(self) -> tuple[float, float, float]:
        return (self.x, self.y, self.z)

    @property
    def block_pos(self) -> tuple[int, int, int]:
        return (math.floor(self.x), math.floor(self.y), math.floor(self.z))

    @property
    def eye_y(self) -> float:
        return self.y + (1.27 if self.crouching else 1.62)

    @property
    def velocity(self) -> tuple[float, float, float]:
        return (self.vx, self.vy, self.vz)

    def distance_to(self, x: float, y: float, z: float, *, horizontal_only: bool = False) -> float:
        if horizontal_only:
            return math.hypot(self.x - x, self.z - z)
        return math.sqrt((self.x - x) ** 2 + (self.y - y) ** 2 + (self.z - z) ** 2)


@dataclass(frozen=True)
class GameState:
    """Snapshot returned by ``get_game_state``."""

    timestamp_ms: int
    epsilon_version: str
    fps: int
    paused: bool
    in_world: bool
    window_active: bool
    mouse_grabbed: bool
    screen_class: str
    screen_title: str
    gui_scaled_width: int
    gui_scaled_height: int
    framebuffer_width: int
    framebuffer_height: int
    gui_scale: int
    singleplayer: bool
    server_address: str
    server_name: str
    account_name: str
    dimension: str | None
    game_time: int | None
    clock_time: int | None
    loaded_chunks: int | None
    player_count: int | None
    player: PlayerState | None
    crosshair_target: dict[str, Any] | None
    enabled_modules: tuple[str, ...]
    raw: dict[str, Any] = field(repr=False)

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> GameState:
        raw_player = data.get("player")
        return cls(
            timestamp_ms=int(data.get("timestampMs", 0)),
            epsilon_version=str(data.get("epsilonVersion", "")),
            fps=int(data.get("fps", 0)),
            paused=bool(data.get("paused", False)),
            in_world=bool(data.get("inWorld", False)),
            window_active=bool(data.get("windowActive", False)),
            mouse_grabbed=bool(data.get("mouseGrabbed", False)),
            screen_class=str(data.get("screenClass", "")),
            screen_title=str(data.get("screenTitle", "")),
            gui_scaled_width=int(data.get("guiScaledWidth", 0)),
            gui_scaled_height=int(data.get("guiScaledHeight", 0)),
            framebuffer_width=int(data.get("framebufferWidth", 0)),
            framebuffer_height=int(data.get("framebufferHeight", 0)),
            gui_scale=int(data.get("guiScale", 1)),
            singleplayer=bool(data.get("singleplayer", False)),
            server_address=str(data.get("serverAddress", "")),
            server_name=str(data.get("serverName", "")),
            account_name=str(data.get("accountName", "")),
            dimension=str(data["dimension"]) if data.get("dimension") is not None else None,
            game_time=int(data["gameTime"]) if data.get("gameTime") is not None else None,
            clock_time=int(data["clockTime"]) if data.get("clockTime") is not None else None,
            loaded_chunks=int(data["loadedChunks"]) if data.get("loadedChunks") is not None else None,
            player_count=int(data["playerCount"]) if data.get("playerCount") is not None else None,
            player=PlayerState.from_dict(raw_player) if isinstance(raw_player, dict) else None,
            crosshair_target=data.get("crosshairTarget") if isinstance(data.get("crosshairTarget"), dict) else None,
            enabled_modules=tuple(str(m) for m in data.get("enabledModules", ())),
            raw=data,
        )

    @property
    def has_screen(self) -> bool:
        return bool(self.screen_class)


@dataclass(frozen=True)
class SettingInfo:
    """Descriptor for an Epsilon module or HUD setting."""

    name: str
    display_name: str
    type: str
    value: Any
    visible: bool
    supported: bool
    group: str | None = None
    min_value: float | int | None = None
    max_value: float | int | None = None
    step: float | int | None = None
    options: tuple[str, ...] = ()
    raw: dict[str, Any] = field(default_factory=dict, repr=False)

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> SettingInfo:
        stype = str(data.get("type", ""))
        if stype == "color":
            val: Any = {
                "hex": data.get("hex"),
                "rainbow": data.get("rainbow", False),
                "rainbowSpeed": data.get("rainbowSpeed", 1.0),
            }
        else:
            val = data.get("value")
        return cls(
            name=str(data.get("name", "")),
            display_name=str(data.get("displayName", "")),
            type=stype,
            value=val,
            visible=bool(data.get("visible", True)),
            supported=bool(data.get("supported", True)),
            group=str(data["group"]) if data.get("group") is not None else None,
            min_value=data.get("min"),
            max_value=data.get("max"),
            step=data.get("step"),
            options=tuple(str(o) for o in data.get("options", ())),
            raw=data,
        )

    def to_restore_payload(self) -> tuple[bool, Any]:
        """Return ``(restorable, payload)`` suitable for ``set_module_setting``."""
        if self.type == "button":
            return (False, None)
        if self.type == "color":
            payload: dict[str, Any] = {}
            if self.raw.get("hex") is not None:
                payload["hex"] = self.raw["hex"]
            elif self.raw.get("argb") is not None:
                payload["argb"] = self.raw["argb"]
            if "rainbow" in self.raw:
                payload["rainbow"] = self.raw["rainbow"]
            if "rainbowSpeed" in self.raw:
                payload["rainbowSpeed"] = self.raw["rainbowSpeed"]
            return (True, payload)
        return (True, self.value)


@dataclass(frozen=True)
class ModuleSummary:
    """Summary of an Epsilon module or HUD element."""

    name: str
    translated_name: str
    category: str
    is_hud: bool
    enabled: bool
    hidden: bool
    favorite: bool
    key_bind: int
    key_bind_label: str
    bind_mode: str
    setting_count: int
    info: str | None = None
    description: str | None = None
    raw: dict[str, Any] = field(default_factory=dict, repr=False)

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> ModuleSummary:
        return cls(
            name=str(data.get("name", "")),
            translated_name=str(data.get("translatedName", "")),
            category=str(data.get("category", "")),
            is_hud=bool(data.get("isHud", False)),
            enabled=bool(data.get("enabled", False)),
            hidden=bool(data.get("hidden", False)),
            favorite=bool(data.get("favorite", False)),
            key_bind=int(data.get("keyBind", 0)),
            key_bind_label=str(data.get("keyBindLabel", "")),
            bind_mode=str(data.get("bindMode", "")),
            setting_count=int(data.get("settingCount", 0)),
            info=str(data["info"]) if data.get("info") is not None else None,
            description=str(data["description"]) if data.get("description") is not None else None,
            raw=data,
        )


@dataclass(frozen=True)
class ModuleDetail(ModuleSummary):
    """Full inspection result for a single module including all settings."""

    settings: tuple[SettingInfo, ...] = ()
    debug_data: dict[str, Any] | None = None

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> ModuleDetail:
        base = ModuleSummary.from_dict(data)
        settings = tuple(SettingInfo.from_dict(s) for s in data.get("settings", ()))
        raw_debug = data.get("debugData")
        return cls(
            name=base.name,
            translated_name=base.translated_name,
            category=base.category,
            is_hud=base.is_hud,
            enabled=base.enabled,
            hidden=base.hidden,
            favorite=base.favorite,
            key_bind=base.key_bind,
            key_bind_label=base.key_bind_label,
            bind_mode=base.bind_mode,
            setting_count=base.setting_count,
            info=base.info,
            description=base.description,
            raw=base.raw,
            settings=settings,
            debug_data=raw_debug if isinstance(raw_debug, dict) else None,
        )

    def get_setting(self, query: str) -> SettingInfo | None:
        """Find a setting by exact name, displayName, or spaceless normalized name."""
        target = query.strip()
        norm = _normalize_name(target)
        for s in self.settings:
            if s.name.lower() == target.lower() or s.display_name.lower() == target.lower():
                return s
        for s in self.settings:
            if _normalize_name(s.name) == norm or _normalize_name(s.display_name) == norm:
                return s
        return None


@dataclass
class RecordingOptions:
    """Configuration for ``recorder_start`` mirroring Kotlin ``RecordingOptions``."""

    session_name: str | None = None
    duration_seconds: float = 0.0
    max_ticks: int = 0
    sample_interval_ticks: int = 1
    record_local_player: bool = True
    record_inventory: bool = True
    record_remote_players: bool = True
    player_radius: float = 128.0
    target_players: Sequence[str] = ()
    record_entities: bool = True
    entity_radius: float = 48.0
    record_operations: bool = True
    record_raw_inputs: bool = False
    record_chunks: bool = False
    chunk_radius: int = 3
    chunk_include_block_properties: bool = True
    record_block_changes: bool = True
    record_active_modules: bool = True
    record_module_debug_data: bool = True
    compress: bool = False
    output_dir: str | Path | None = None

    def to_mcp_args(self) -> dict[str, Any]:
        """Serialize into camelCase arguments expected by ``recorder_start``."""
        args: dict[str, Any] = {
            "durationSeconds": float(self.duration_seconds),
            "maxTicks": int(self.max_ticks),
            "sampleIntervalTicks": int(self.sample_interval_ticks),
            "recordLocalPlayer": bool(self.record_local_player),
            "recordInventory": bool(self.record_inventory),
            "recordRemotePlayers": bool(self.record_remote_players),
            "playerRadius": float(self.player_radius),
            "recordEntities": bool(self.record_entities),
            "entityRadius": float(self.entity_radius),
            "recordOperations": bool(self.record_operations),
            "recordRawInputs": bool(self.record_raw_inputs),
            "recordChunks": bool(self.record_chunks),
            "chunkRadius": int(self.chunk_radius),
            "chunkIncludeBlockProperties": bool(self.chunk_include_block_properties),
            "recordBlockChanges": bool(self.record_block_changes),
            "recordActiveModules": bool(self.record_active_modules),
            "recordModuleDebugData": bool(self.record_module_debug_data),
            "compress": bool(self.compress),
        }
        if self.session_name:
            args["sessionName"] = str(self.session_name)
        if self.target_players:
            args["targetPlayers"] = [str(p) for p in self.target_players]
        if self.output_dir is not None:
            args["outputDir"] = str(self.output_dir)
        return args


@dataclass
class PacketRecordingOptions:
    """Configuration for ``packet_recorder_start`` mirroring Kotlin ``PacketRecordingOptions``."""

    session_name: str | None = None
    duration_seconds: float = 0.0
    max_packets: int = 0
    record_send: bool = True
    record_receive: bool = True
    include_packets: Sequence[str] = ()
    exclude_packets: Sequence[str] = ()
    include_cancelled: bool = True
    include_fields: bool = True
    max_field_depth: int = 3
    max_collection_items: int = 32
    compress: bool = False
    output_dir: str | Path | None = None

    def to_mcp_args(self) -> dict[str, Any]:
        """Serialize into camelCase arguments expected by ``packet_recorder_start``."""
        args: dict[str, Any] = {
            "durationSeconds": float(self.duration_seconds),
            "maxPackets": int(self.max_packets),
            "recordSend": bool(self.record_send),
            "recordReceive": bool(self.record_receive),
            "includeCancelled": bool(self.include_cancelled),
            "includeFields": bool(self.include_fields),
            "maxFieldDepth": int(self.max_field_depth),
            "maxCollectionItems": int(self.max_collection_items),
            "compress": bool(self.compress),
        }
        if self.session_name:
            args["sessionName"] = str(self.session_name)
        if self.include_packets:
            args["includePackets"] = [str(p) for p in self.include_packets]
        if self.exclude_packets:
            args["excludePackets"] = [str(p) for p in self.exclude_packets]
        if self.output_dir is not None:
            args["outputDir"] = str(self.output_dir)
        return args


def _normalize_name(raw: str) -> str:
    return raw.replace(" ", "").replace("_", "").replace("-", "").lower()
