package com.github.epsilon.managers.sound

import com.github.epsilon.assets.resources.ResourceLocationUtils
import net.minecraft.resources.Identifier

enum class SoundKey(private val path: String) {

    ENABLE("enable"),
    DISABLE("disable"),
    SETTINGS_OPEN("settings_open"),
    SETTINGS_CLOSE("settings_close"),
    SHUTDOWN("shutdown"),
    UWU("uwu"),
    NYA("nya"),
    MOAN1("moan1"),
    MOAN2("moan2"),
    MOAN3("moan3"),
    MOAN4("moan4"),
    NORMAL_MODE("normal_mode"),
    ADD_ENTITY("add_entity");

    fun id(): Identifier {
        return ResourceLocationUtils.getIdentifier(path)
    }

}
