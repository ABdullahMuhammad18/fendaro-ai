package online.fendaro.ai.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ConversationEntity::class, MessageEntity::class, MemoryEntity::class,
        TaskEntity::class, TaskRunEntity::class, DocumentEntity::class,
        DocChunkEntity::class, DocChunkFts::class, ModelEntity::class,
        CreationEntity::class, CodeFileEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun conversations(): ConversationDao
    abstract fun messages(): MessageDao
    abstract fun memories(): MemoryDao
    abstract fun tasks(): TaskDao
    abstract fun documents(): DocumentDao
    abstract fun models(): ModelDao
    abstract fun creations(): CreationDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "fendaro.db")
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
