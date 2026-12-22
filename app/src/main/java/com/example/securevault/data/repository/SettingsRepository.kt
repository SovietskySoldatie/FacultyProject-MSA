package com.example.securevault.data.repository

import com.example.securevault.data.dao.SettingsDao
import com.example.securevault.data.entity.SettingsEntity
import com.example.securevault.model.AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 * Serializes read-modify-write mutations via [writeMutex] to prevent lost updates.
 */
class DefaultSettingsRepository(
    private val settingsDao: SettingsDao
) : SettingsRepository {

    private val writeMutex = Mutex()

    override fun getSettingsFlow(): Flow<AppSettings> {
        return settingsDao.getSettingsFlow().map { entity ->
            entity?.toDomain() ?: AppSettings()
        }
    }

    override suspend fun getSettings(): AppSettings {
        return settingsDao.getSettings()?.toDomain() ?: AppSettings()
    }

    override suspend fun saveSettings(settings: AppSettings) {
        writeMutex.withLock {
            settingsDao.upsertSettings(SettingsEntity.fromDomain(settings))
        }
    }

    override suspend fun updateSettings(transform: (AppSettings) -> AppSettings): AppSettings {
        return writeMutex.withLock {
            val current = getSettings()
            val updated = transform(current)
            settingsDao.upsertSettings(SettingsEntity.fromDomain(updated))
            updated
        }
    }
}

/**
 * Lightweight in-memory repository used as a safe default in JVM tests and previews.
 */
class InMemorySettingsRepository(
    initialSettings: AppSettings = AppSettings()
) : SettingsRepository {
    private val writeMutex = Mutex()
    private val state = MutableStateFlow(initialSettings)

    override fun getSettingsFlow(): Flow<AppSettings> = state.asStateFlow()

    override suspend fun getSettings(): AppSettings = state.value

    override suspend fun saveSettings(settings: AppSettings) {
        writeMutex.withLock {
            state.value = settings
        }
    }

    override suspend fun updateSettings(transform: (AppSettings) -> AppSettings): AppSettings {
        return writeMutex.withLock {
            val updated = transform(state.value)
            state.value = updated
            updated
        }
    }
}
