package com.github.epsilon.modules.impl.render.deltaforce

enum class KnifeType(val id: String) {
    Reshape("w01"),
    TreasureKN("w02"),
    Polaris("w03"),
    Starfall("w04"),
    Annihil("w05"),
    Heishang("w06"),
    Quenching("w07"),
    Mercy("w08"),
    ThieveSea("w09"),
    Shadowkiller("w10"),
    CobraVanguard("w11"),
    BlackHawk("w12"),
    SilenceFD("w13"),
    Elegy("w14"),
    Saw("w15"),
    Executor("w16"),
    ExecutorII("w17"),
    ExecutorIII("w18"),
    ExecutorIV("w19");

    val hasAngelVariant: Boolean
        get() = this == Annihil

    val supportsSheathed: Boolean
        get() = this == Heishang

    companion object {
        private val byId = entries.associateBy(KnifeType::id)

        fun fromId(id: String): KnifeType? = byId[id]
    }
}
