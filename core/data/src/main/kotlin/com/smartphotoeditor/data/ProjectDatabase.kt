package com.smartphotoeditor.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "projects")
internal data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** File name inside the project's folder, never an absolute path. */
    val originalFile: String,
    val editJson: String,
)

@Dao
internal interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun find(id: String): ProjectEntity?

    @Insert
    suspend fun insert(project: ProjectEntity)

    @Query("UPDATE projects SET editJson = :editJson, updatedAt = :now WHERE id = :id AND editJson != :editJson")
    suspend fun updateEdit(id: String, editJson: String, now: Long)

    @Query("UPDATE projects SET name = :name WHERE id = :id")
    suspend fun rename(id: String, name: String)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun delete(id: String)
}

@Database(entities = [ProjectEntity::class], version = 1, exportSchema = true)
internal abstract class ProjectDatabase : RoomDatabase() {
    abstract fun projects(): ProjectDao

    companion object {
        fun open(context: Context, name: String): ProjectDatabase =
            Room.databaseBuilder(context, ProjectDatabase::class.java, name).build()
    }
}
