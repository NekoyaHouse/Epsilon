package com.github.epsilon.gui.screen.accounts

import com.github.epsilon.accounts.Account
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.assets.i18n.TranslateComponent

enum class AccountSortMode(
    private val label: TranslateComponent,
    private val comparator: Comparator<Account>?,
) {

    ADDED(EpsilonTranslations.Gui.ACCOUNTS_SORT_ADDED, null),
    NAME(
        EpsilonTranslations.Gui.ACCOUNTS_SORT_NAME,
        Comparator.comparing { account -> account.username.lowercase() },
    ),
    TYPE(
        EpsilonTranslations.Gui.ACCOUNTS_SORT_TYPE,
        Comparator.comparing<Account, String> { account -> account.type.name }
            .thenComparing { account -> account.username.lowercase() },
    );

    fun getLabel(): String = label.getTranslatedName()

    fun getComparator(): Comparator<Account>? = comparator

}
