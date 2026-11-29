package com.usages.app.feature.widget

import android.content.Context

object WidgetPrefsStore {
    private const val PREFS_NAME = "usages_widget_prefs"
    private const val KEY_PREFIX = "widget_account_"

    fun getAccountId(context: Context, appWidgetId: Int): String? {
        if (appWidgetId == 0) return null
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString("$KEY_PREFIX$appWidgetId", null)?.takeIf { it.isNotBlank() }
    }

    fun setAccountId(context: Context, appWidgetId: Int, accountId: String?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (accountId.isNullOrBlank()) {
            prefs.edit().remove("$KEY_PREFIX$appWidgetId").apply()
        } else {
            prefs.edit().putString("$KEY_PREFIX$appWidgetId", accountId).apply()
        }
    }

    fun remove(context: Context, appWidgetId: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove("$KEY_PREFIX$appWidgetId").apply()
    }
}
