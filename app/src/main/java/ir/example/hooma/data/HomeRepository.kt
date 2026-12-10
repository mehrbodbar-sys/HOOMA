package ir.example.hooma.data

import androidx.room.withTransaction
import ir.example.hooma.domain.model.HomeDocument
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HomeRepository @Inject constructor(
    private val database: HomeDatabase,
    private val json: Json
) {
    private val dao = database.homeProjectDao()

    fun observeProjects(): Flow<List<HomeProjectEntity>> = dao.observeAll()

    suspend fun save(document: HomeDocument) {
        val updated = document.copy(updatedAt = System.currentTimeMillis())
        val entity = HomeProjectEntity(
            id = updated.id,
            name = updated.name,
            documentJson = json.encodeToString(HomeDocument.serializer(), updated),
            updatedAt = updated.updatedAt
        )
        database.withTransaction { dao.upsert(entity) }
    }

    suspend fun load(id: String): HomeDocument? =
        dao.findById(id)?.let { json.decodeFromString(HomeDocument.serializer(), it.documentJson) }

    suspend fun delete(id: String) = dao.delete(id)
}
