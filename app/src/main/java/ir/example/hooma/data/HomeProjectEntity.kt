package ir.example.hooma.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "home_projects")
data class HomeProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val documentJson: String,
    val updatedAt: Long
)
