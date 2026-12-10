package com.designpocket.app.data

import android.content.Context
import androidx.room.withTransaction
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.designpocket.app.domain.ColorTools

class PocketRepository(context: Context) {

    private val app = context.applicationContext
    private val db = PocketDatabase.get(app)

    val dao = db.dao()
    val prefs = app.getSharedPreferences("pocket", Context.MODE_PRIVATE)

    val configured
        get() = FirebaseApp.getApps(app).isNotEmpty()

    val auth: FirebaseAuth?
        get() = if (configured) FirebaseAuth.getInstance() else null

    // Определяем владельца данных по UID пользователя
    val owner
        get() = auth?.currentUser?.uid ?: "guest"

    suspend fun addProject(name: String): Project {
        val current = dao.projects(owner).firstOrNull {
            it.name.equals(name.trim(), true)
        }

        return current ?: Project(
            owner = owner,
            name = name.trim()
        ).also {
            dao.upsertProject(it)
        }
    }

    // При синхронизации выбираем данные с более поздним временем изменения
    suspend fun sync(uid: String) = syncLock.withLock {
        check(auth?.currentUser?.uid == uid && uid != "guest")

        val user = FirebaseFirestore.getInstance()
            .collection("users")
            .document(uid)

        val projects = user.collection("projects")
        val palettes = user.collection("palettes")

        val remoteProjects = projects.get(Source.SERVER).await().documents
        val remotePalettes = palettes.get(Source.SERVER).await().documents

        // Обновление локальной базы данными из Firestore
        db.withTransaction {
            val localProjects = dao.allProjects(uid).associateBy { it.id }

            for (doc in remoteProjects) {
                val modified = doc.getLong("modified") ?: continue

                if (modified > (localProjects[doc.id]?.modified ?: -1L)) {
                    dao.upsertProject(
                        Project(
                            doc.id,
                            uid,
                            doc.getString("name") ?: "",
                            modified,
                            doc.getBoolean("deleted") ?: false
                        )
                    )
                }
            }

            val localPalettes = dao.allPalettes(uid).associateBy {
                it.palette.id
            }

            val projectIds = dao.allProjects(uid).map { it.id }.toSet()

            for (doc in remotePalettes) {
                val modified = doc.getLong("modified") ?: continue

                if (modified > (localPalettes[doc.id]?.palette?.modified ?: -1L)) {
                    val colors = (doc.get("colors") as? List<*>)
                        ?.mapNotNull {
                            (it as? String)?.let(ColorTools::normalize)
                        } ?: emptyList()

                    val p = Palette(
                        doc.id,
                        uid,
                        doc.getString("name") ?: "",
                        doc.getString("projectId")?.takeIf {
                            it in projectIds
                        },
                        doc.getBoolean("favorite") ?: false,
                        doc.getLong("created") ?: modified,
                        modified,
                        doc.getBoolean("deleted") ?: false
                    )

                    dao.savePalette(p, colors)
                }
            }
        }

        // Отправка новых и изменённых проектов на сервер
        for (p in dao.allProjects(uid)) {
            val ref = projects.document(p.id)

            FirebaseFirestore.getInstance().runTransaction { tx ->
                val version = tx.get(ref).getLong("modified") ?: -1L

                if (p.modified > version) {
                    tx.set(
                        ref,
                        mapOf(
                            "name" to p.name,
                            "modified" to p.modified,
                            "deleted" to p.deleted
                        )
                    )
                }

                Unit
            }.await()
        }

        // Отправка палитр вместе с их цветами на сервер
        for (entry in dao.allPalettes(uid)) {
            val p = entry.palette
            val ref = palettes.document(p.id)

            FirebaseFirestore.getInstance().runTransaction { tx ->
                val version = tx.get(ref).getLong("modified") ?: -1L

                if (p.modified > version) {
                    tx.set(
                        ref,
                        mapOf(
                            "name" to p.name,
                            "projectId" to p.projectId,
                            "favorite" to p.favorite,
                            "created" to p.created,
                            "modified" to p.modified,
                            "deleted" to p.deleted,
                            "colors" to entry.hexes
                        )
                    )
                }

                Unit
            }.await()
        }

        prefs.edit()
            .putLong("last_sync_$uid", System.currentTimeMillis())
            .apply()
    }

    companion object {
        // Защита от одновременного запуска нескольких синхронизаций
        private val syncLock = Mutex()
    }
}