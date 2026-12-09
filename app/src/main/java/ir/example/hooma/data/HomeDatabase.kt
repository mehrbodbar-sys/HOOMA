package ir.example.hooma.data

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(entities = [HomeProjectEntity::class], version = 1, exportSchema = false)
abstract class HomeDatabase : RoomDatabase() {
    abstract fun homeProjectDao(): HomeProjectDao
}
