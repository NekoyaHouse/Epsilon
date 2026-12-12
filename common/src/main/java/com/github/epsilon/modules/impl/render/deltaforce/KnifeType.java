package com.github.epsilon.modules.impl.render.deltaforce;

/** Stable IDs map the nineteen published cosmetics, including four Executor forms, to signed assets. */
public enum KnifeType {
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

    public final String id;

    KnifeType(String id) {
        this.id = id;
    }
}
