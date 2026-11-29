package com.usages.app.feature.widget

import android.content.Context

object WidgetPrefsStore {
    private const val PREFS_NAME = "usages_widget_prefs"
    private const val KEY_SINGLE_PREFIX = "widget_account_"
    private const val KEY_MULTI_PREFIX = "widget_multi_accounts_"

    fun getAccountId(context: Context, appWidgetId: Int): String? {
        if (appWidgetId == 0) return null
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString("$KEY_SINGLE_PREFIX$appWidgetId", null)?.takeIf { it.isNotBlank() }
    }

    fun setAccountId(context: Context, appWidgetId: Int, accountId: String?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (accountId.isNullOrBlank()) {
            prefs.edit().remove("$KEY_SINGLE_PREFIX$appWidgetId").apply()
        } else {
            prefs.edit().putString("$KEY_SINGLE_PREFIX$appWidgetId", accountId).apply()
        }
    }

    /**
     * Returns the selected account IDs for a MultiAccountWidget, or null if all accounts should be shown.
     */
    fun getMultiAccountIds(context: Context, appWidgetId: Int): Set<String>? {
        if (appWidgetId == 0) return null
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getStringSet("$KEY_MULTI_PREFIX$appWidgetId", null)
        return raw?.takeIf { it.isNotEmpty() }?.toSet()
    }

    fun setMultiAccountIds(context: Context, appWidgetId: Int, accountIds: Set<String>?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (accountIds.isNullOrEmpty()) {
            prefs.edit().remove("$KEY_MULTI_PREFIX$appWidgetId").apply()
        } else {
            prefs.edit().putStringSet("$KEY_MULTI_PREFIX$appWidgetId", accountIds.toSet()).apply()
        }
    }

    fun remove(context: Context, appWidgetId: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove("$KEY_SINGLE_PREFIX$appWidgetId")
            .remove("$KEY_MULTI_PREFIX$appWidgetId")
            .apply()
    }
}
