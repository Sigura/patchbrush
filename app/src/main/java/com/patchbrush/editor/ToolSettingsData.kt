package com.patchbrush.editor

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore

val Context.toolSettingsData: DataStore<Preferences> by preferencesDataStore("tool_settings")
