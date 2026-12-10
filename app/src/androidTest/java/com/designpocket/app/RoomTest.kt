package com.designpocket.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.designpocket.app.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomTest {

    @Test
    fun crudAndOwnerIsolation() = runBlocking {

        // Создание временной базы данных для тестирования
        val db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            PocketDatabase::class.java
        ).build()

        try {
            val dao = db.dao()

            // Создание проекта и палитры
            val project = Project(owner = "guest", name = "Site")
            dao.upsertProject(project)

            val palette = Palette(
                owner = "guest",
                name = "First",
                projectId = project.id
            )

            dao.savePalette(palette, listOf("#FFFFFF", "#000000"))

            // Проверка сохранения данных и их разделения по владельцам
            assertEquals(
                listOf("#FFFFFF", "#000000"),
                dao.palettes("guest").single().hexes
            )

            assertTrue(dao.palettes("other").isEmpty())

            // Проверка редактирования палитры
            dao.savePalette(
                palette.copy(name = "Edited", favorite = true),
                listOf("#123456")
            )

            val edited = dao.palettes("guest").single()

            assertEquals("Edited", edited.palette.name)
            assertTrue(edited.palette.favorite)
            assertEquals(listOf("#123456"), edited.hexes)

            // Проверка логического удаления палитры
            dao.savePalette(
                palette.copy(deleted = true),
                emptyList()
            )

            assertTrue(dao.palettes("guest").isEmpty())
            assertTrue(dao.allPalettes("guest").single().palette.deleted)

        } finally {
            db.close()
        }
    }
}