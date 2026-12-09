package ir.example.hooma.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface HomeProjectDao {
    @Query("SELECT * FROM home_projects ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<HomeProjectEntity>>

    @Query("SELECT * FROM home_projects WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): HomeProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: HomeProjectEntity)

    @Query("DELETE FROM home_projects WHERE id = :id")
    suspend fun delete(id: String)
}
