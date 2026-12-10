package com.designpocket.app.data

import android.content.Context
import androidx.room.*
import java.util.UUID

// Таблица проектов
@Entity(
    tableName = "projects",
    indices = [Index("owner")]
)
data class Project(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val owner: String,
    val name: String,
    val modified: Long = System.currentTimeMillis(),
    val deleted: Boolean = false
)

// Таблица палитр с привязкой к проекту
@Entity(
    tableName = "palettes",
    indices = [Index("owner"), Index("projectId")],
    foreignKeys = [
        ForeignKey(
            entity = Project::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.SET_NULL
        )
    ]
)
data class Palette(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val owner: String,
    val name: String,
    val projectId: String? = null,
    val favorite: Boolean = false,
    val created: Long = System.currentTimeMillis(),
    val modified: Long = System.currentTimeMillis(),
    val deleted: Boolean = false
)

// Цвета палитры с сохранением их порядка
@Entity(
    tableName = "palette_colors",
    primaryKeys = ["paletteId", "position"],
    foreignKeys = [
        ForeignKey(
            entity = Palette::class,
            parentColumns = ["id"],
            childColumns = ["paletteId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class PaletteColor(
    val paletteId: String,
    val position: Int,
    val hex: String
)

// Связь палитры с её цветами
data class PaletteWithColors(
    @Embedded
    val palette: Palette,

    @Relation(
        parentColumn = "id",
        entityColumn = "paletteId"
    )
    val colors: List<PaletteColor>
) {
    val hexes: List<String>
        get() = colors.sortedBy { it.position }.map { it.hex }
}

// Таблица локальных напоминаний
@Entity(
    tableName = "reminders",
    indices = [Index("owner")]
)
data class Reminder(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val owner: String,
    val paletteId: String,
    val title: String,
    val time: Long
)

@Dao
interface PocketDao {

    // Получение палитр пользователя
    @Transaction
    @Query("SELECT * FROM palettes WHERE owner=:owner AND deleted=0 ORDER BY modified DESC")
    suspend fun palettes(owner: String): List<PaletteWithColors>

    @Transaction
    @Query("SELECT * FROM palettes WHERE owner=:owner")
    suspend fun allPalettes(owner: String): List<PaletteWithColors>

    // Получение проектов пользователя
    @Query("SELECT * FROM projects WHERE owner=:owner AND deleted=0 ORDER BY name")
    suspend fun projects(owner: String): List<Project>

    @Query("SELECT * FROM projects WHERE owner=:owner")
    suspend fun allProjects(owner: String): List<Project>

    @Upsert
    suspend fun upsertProject(project: Project)

    @Upsert
    suspend fun upsertPalette(palette: Palette)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertColors(colors: List<PaletteColor>)

    @Query("DELETE FROM palette_colors WHERE paletteId=:id")
    suspend fun clearColors(id: String)

    // Сохранение палитры и обновление её цветов в одной транзакции
    @Transaction
    suspend fun savePalette(palette: Palette, colors: List<String>) {
        upsertPalette(palette)
        clearColors(palette.id)

        insertColors(
            colors.mapIndexed { index, hex ->
                PaletteColor(palette.id, index, hex)
            }
        )
    }

    // Работа с напоминаниями
    @Query("SELECT * FROM reminders WHERE owner=:owner ORDER BY time")
    suspend fun reminders(owner: String): List<Reminder>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReminder(reminder: Reminder)

    @Query("DELETE FROM reminders WHERE id=:id")
    suspend fun deleteReminder(id: String)

    @Query("SELECT * FROM reminders WHERE id=:id LIMIT 1")
    suspend fun reminder(id: String): Reminder?
}

@Database(
    entities = [
        Project::class,
        Palette::class,
        PaletteColor::class,
        Reminder::class
    ],
    version = 1,
    exportSchema = false
)
abstract class PocketDatabase : RoomDatabase() {

    abstract fun dao(): PocketDao

    companion object {

        @Volatile
        private var instance: PocketDatabase? = null

        // Создание единственного экземпляра базы данных
        fun get(context: Context): PocketDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PocketDatabase::class.java,
                    "designpocket.db"
                ).build().also {
                    instance = it
                }
            }
    }
}