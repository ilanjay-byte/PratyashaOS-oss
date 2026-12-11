package com.agentos.app.profile

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The phone owner's name, for the home greeting. User-level, not health data: body details live in
 * the health store (body_profile), the fitness goal in FitnessProfileStore. On this phone only.
 */
object UserProfileStore {
    private const val PREFS = "user_profile"
    private const val KEY_NAME = "name"

    private val _name = MutableStateFlow<String?>(null)
    /** Changes as soon as it's saved, so the home greeting updates without a restart. */
    val name: StateFlow<String?> = _name

    fun load(context: Context): String? = prefs(context).getString(KEY_NAME, null)?.takeIf { it.isNotBlank() }.also { _name.value = it }

    fun setName(context: Context, name: String?) {
        val clean = name?.trim()?.take(40)?.takeIf { it.isNotEmpty() }
        prefs(context).edit().apply { if (clean == null) remove(KEY_NAME) else putString(KEY_NAME, clean) }.apply()
        _name.value = clean
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
