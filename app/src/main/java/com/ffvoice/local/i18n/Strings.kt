package com.ffvoice.local.i18n

import android.content.Context

/**
 * Simple persistent language switcher. Default language is English ("en").
 */
object Strings {
    private const val PREFS = "ffvoice_prefs"
    private const val KEY_LANG = "app_lang"
    const val LANG_EN = "en"
    const val LANG_BN = "bn"

    fun getLang(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LANG, LANG_EN) ?: LANG_EN

    fun setLang(context: Context, lang: String) {
        val code = if (lang == LANG_BN) LANG_BN else LANG_EN
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LANG, code).apply()
    }

    fun isBn(context: Context): Boolean = getLang(context) == LANG_BN

    fun t(context: Context, en: String, bn: String): String =
        if (isBn(context)) bn else en

    fun toggleLang(context: Context): String {
        val next = if (isBn(context)) LANG_EN else LANG_BN
        setLang(context, next)
        return next
    }
}
