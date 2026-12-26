package com.github.epsilon.assets.i18n

interface TranslateComponent {

    fun getFullKey(): String

    fun getTranslatedName(): String

    /**
     * 仅返回 i18n JSON 中明确填写且非空的翻译文本；未填写时返回 null，不回退到 key 名称。
     */
    fun getTranslatedOrNull(): String? = null

    fun refresh()

    fun createChild(suffix: String): TranslateComponent

    companion object {
        const val DESCRIPTION_SUFFIX = "_description"
    }

}
