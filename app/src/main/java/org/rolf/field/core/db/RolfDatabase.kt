package org.rolf.field.core.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * The offline source of truth. Lives only in app-private storage and is
 * excluded from every Android backup/transfer path (see data_extraction_rules).
 */
@Database(
    entities = [
        ChildEntity::class,
        CountryEntity::class,
        RolfIdBlockEntity::class,
        OutboxEntity::class,
        PendingMediaEntity::class,
        ConflictEntity::class,
        IntakeTemplateEntity::class,
        IntakeQuestionEntity::class,
        IntakeAnswerEntity::class,
        ChildMediaEntity::class,
        MediaOpEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class RolfDatabase : RoomDatabase() {
    abstract fun childDao(): ChildDao
    abstract fun countryDao(): CountryDao
    abstract fun rolfIdBlockDao(): RolfIdBlockDao
    abstract fun outboxDao(): OutboxDao
    abstract fun pendingMediaDao(): PendingMediaDao
    abstract fun conflictDao(): ConflictDao
    abstract fun intakeDao(): IntakeDao
    abstract fun childMediaDao(): ChildMediaDao
    abstract fun mediaOpDao(): MediaOpDao

    companion object {
        fun build(context: Context): RolfDatabase =
            Room.databaseBuilder(context, RolfDatabase::class.java, "rolf-field.db")
                .fallbackToDestructiveMigration()
                .build()
    }
}
