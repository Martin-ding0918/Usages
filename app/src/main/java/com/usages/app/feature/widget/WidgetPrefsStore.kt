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
        val editor = prefs.edit()
        if (accountId.isNullOrBlank()) {
            editor.remove("$KEY_SINGLE_PREFIX$appWidgetId")
        } else {
            editor.putString("$KEY_SINGLE_PREFIX$appWidgetId", accountId)
        }
        editor.commit()
    }

    /**
     * Returns the selected account IDs for a MultiAccountWidget / BentoGridWidget,
     * or null if all accounts should be shown.
     */
    fun getMultiAccountIds(context: Context, appWidgetId: Int): Set<String>? {
        if (appWidgetId == 0) return null
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getStringSet("$KEY_MULTI_PREFIX$appWidgetId", null)
        return raw?.takeIf { it.isNotEmpty() }?.toSet()
    }

    fun setMultiAccountIds(context: Context, appWidgetId: Int, accountIds: Set<String>?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (accountIds.isNullOrEmpty()) {
            editor.remove("$KEY_MULTI_PREFIX$appWidgetId")
        } else {
            editor.putStringSet("$KEY_MULTI_PREFIX$appWidgetId", accountIds.toSet())
        }
        editor.commit()
    }

    fun removeAccount(context: Context, accountId: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        prefs.all.forEach { (key, value) ->
            when {
                key.startsWith(KEY_SINGLE_PREFIX) && value == accountId -> editor.remove(key)
                key.startsWith(KEY_MULTI_PREFIX) && value is Set<*> -> {
                    val selected = value.filterIsInstance<String>()
                    if (accountId in selected) {
                        val updated = selected.toSet() - accountId
                        if (updated.isEmpty()) editor.remove(key) else editor.putStringSet(key, updated)
                    }
                }
            }
        }
        editor.apply()
    }

    fun remove(context: Context, appWidgetId: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove("$KEY_SINGLE_PREFIX$appWidgetId")
            .remove("$KEY_MULTI_PREFIX$appWidgetId")
            .apply()
    }
}
