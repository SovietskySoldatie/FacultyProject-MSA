package com.example.securevault.data.repository

import com.example.securevault.data.dao.SettingsDao
import com.example.securevault.data.entity.SettingsEntity
import com.example.securevault.model.AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map

/**
 * Persistence contract for [AppSettings] (Room Schema 3).
 */
interface SettingsRepository {
    fun getSettingsFlow(): Flow<AppSettings>
    suspend fun getSettings(): AppSettings
    suspend fun saveSettings(settings: AppSettings)
    suspend fun updateSettings(transform: (AppSettings) -> AppSettings): AppSettings
}

/**
 * Room-backed [SettingsRepository] implementation.
 */
class DefaultSettingsRepository(
    private val settingsDao: SettingsDao
) : SettingsRepository {

    override fun getSettingsFlow(): Flow<AppSettings> {
        return settingsDao.getSettingsFlow().map { entity ->
            entity?.toDomain() ?: AppSettings()
        }
    }

    override suspend fun getSettings(): AppSettings {
        return settingsDao.getSettings()?.toDomain() ?: AppSettings()
    }

    override suspend fun saveSettings(settings: AppSettings) {
        settingsDao.upsertSettings(SettingsEntity.fromDomain(settings))
    }

    override suspend fun updateSettings(transform: (AppSettings) -> AppSettings): AppSettings {
        val current = getSettings()
        val updated = transform(current)
        saveSettings(updated)
        return updated
    }
}

/**
 * Lightweight in-memory repository used as a safe default in JVM tests and previews.
 */
class InMemorySettingsRepository(
    initialSettings: AppSettings = AppSettings()
) : SettingsRepository {
    private val state = MutableStateFlow(initialSettings)

    override fun getSettingsFlow(): Flow<AppSettings> = state.asStateFlow()

    override suspend fun getSettings(): AppSettings = state.value

    override suspend fun saveSettings(settings: AppSettings) {
        state.value = settings
    }

    override suspend fun updateSettings(transform: (AppSettings) -> AppSettings): AppSettings {
        val updated = transform(state.value)
        state.value = updated
        return updated
    }
}
