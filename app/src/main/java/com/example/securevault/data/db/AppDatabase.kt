package com.example.securevault.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.securevault.data.dao.AuthDao
import com.example.securevault.data.dao.NoteDao
import com.example.securevault.data.dao.SettingsDao
import com.example.securevault.data.entity.AuthEntity
import com.example.securevault.data.entity.NoteEntity
import com.example.securevault.data.entity.SettingsEntity

/**
 * Main application database encapsulating 3 separate schemas:
 * 1) app_auth (Login credentials schema)
 * 2) notes (Notes collection schema)
 * 3) app_settings (User security, trigger, battery, and biometric preferences)
 *
 * Local persistence is managed using SQLite on device.
 */
@Database(
    entities = [AuthEntity::class, NoteEntity::class, SettingsEntity::class],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun authDao(): AuthDao
    abstract fun noteDao(): NoteDao
    abstract fun settingsDao(): SettingsDao

    companion object {
        const val DATABASE_NAME = "secure_vault.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `app_settings` (
                        `id` INTEGER NOT NULL,
                        `biometric_setup_completed` INTEGER NOT NULL,
                        `biometric_enabled` INTEGER NOT NULL,
                        `preferred_biometric_method` TEXT NOT NULL,
                        `biometric_auto_prompt_on_login` INTEGER NOT NULL,
                        `biometric_for_private_notes` INTEGER NOT NULL,
                        `require_sign_in_on_screen_lock` INTEGER NOT NULL,
                        `enable_haptic_feedback` INTEGER NOT NULL,
                        `proximity_trigger_enabled` INTEGER NOT NULL,
                        `proximity_execution_mode` TEXT NOT NULL,
                        `proximity_poll_interval_ms` INTEGER NOT NULL,
                        `face_down_trigger_enabled` INTEGER NOT NULL,
                        `face_down_execution_mode` TEXT NOT NULL,
                        `face_down_use_proximity_assist` INTEGER NOT NULL,
                        `face_down_flip_angle_deg` REAL NOT NULL,
                        `face_down_accel_variation_threshold` REAL NOT NULL,
                        `disable_face_down_on_low_battery` INTEGER NOT NULL,
                        `low_battery_threshold_pct` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
