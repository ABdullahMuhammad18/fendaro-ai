package online.fendaro.ai.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations WHERE archived = :archived ORDER BY pinned DESC, updatedAt DESC")
    fun observe(archived: Boolean = false): Flow<List<ConversationEntity>>

    @Query(
        """SELECT * FROM conversations WHERE title LIKE '%' || :q || '%'
           OR id IN (SELECT conversationId FROM messages WHERE role != 'card' AND content LIKE '%' || :q || '%')
           ORDER BY pinned DESC, updatedAt DESC"""
    )
    fun search(q: String): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun get(id: Long): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observeOne(id: Long): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    suspend fun all(): List<ConversationEntity>

    @Insert
    suspend fun insert(c: ConversationEntity): Long

    @Update
    suspend fun update(c: ConversationEntity)

    @Query("UPDATE conversations SET draft = :draft WHERE id = :id")
    suspend fun setDraft(id: Long, draft: String)

    @Query("UPDATE conversations SET updatedAt = :t WHERE id = :id")
    suspend fun touch(id: Long, t: Long = System.currentTimeMillis())

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM conversations")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<ConversationEntity>)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :cid ORDER BY id ASC")
    fun observe(cid: Long): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :cid ORDER BY id ASC")
    suspend fun list(cid: Long): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun get(id: Long): MessageEntity?

    @Insert
    suspend fun insert(m: MessageEntity): Long

    @Update
    suspend fun update(m: MessageEntity)

    @Query("UPDATE messages SET content = :content, status = :status, stats = :stats WHERE id = :id")
    suspend fun finish(id: Long, content: String, status: String, stats: String?)

    @Query("UPDATE messages SET content = :content WHERE id = :id")
    suspend fun setContent(id: Long, content: String)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM messages WHERE conversationId = :cid AND id > :afterId")
    suspend fun deleteAfter(cid: Long, afterId: Long)

    @Query("UPDATE messages SET status = 'stopped' WHERE status = 'streaming'")
    suspend fun markInterrupted()

    @Query("SELECT * FROM messages ORDER BY id ASC")
    suspend fun all(): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<MessageEntity>)
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memories ORDER BY category, updatedAt DESC")
    fun observe(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories ORDER BY category, updatedAt DESC")
    suspend fun all(): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE `key` = :key LIMIT 1")
    suspend fun byKey(key: String): MemoryEntity?

    @Insert
    suspend fun insert(m: MemoryEntity): Long

    @Update
    suspend fun update(m: MemoryEntity)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM memories")
    suspend fun deleteAll()
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks ORDER BY enabled DESC, CASE WHEN nextRunAt IS NULL THEN 1 ELSE 0 END, nextRunAt ASC")
    fun observe(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks")
    suspend fun all(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE enabled = 1")
    suspend fun enabled(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun get(id: Long): TaskEntity?

    @Query("SELECT * FROM tasks WHERE id = :id")
    fun observeOne(id: Long): Flow<TaskEntity?>

    @Insert
    suspend fun insert(t: TaskEntity): Long

    @Update
    suspend fun update(t: TaskEntity)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM tasks")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<TaskEntity>)

    @Query("SELECT * FROM task_runs WHERE taskId = :taskId ORDER BY scheduledAt DESC LIMIT 100")
    fun observeRuns(taskId: Long): Flow<List<TaskRunEntity>>

    @Query("SELECT * FROM task_runs WHERE taskId = :taskId AND scheduledAt = :scheduledAt LIMIT 1")
    suspend fun runFor(taskId: Long, scheduledAt: Long): TaskRunEntity?

    @Insert
    suspend fun insertRun(r: TaskRunEntity): Long

    @Update
    suspend fun updateRun(r: TaskRunEntity)

    @Query("SELECT * FROM task_runs WHERE id = :id")
    suspend fun getRun(id: Long): TaskRunEntity?

    @Query("SELECT * FROM task_runs ORDER BY id ASC")
    suspend fun allRuns(): List<TaskRunEntity>
}

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents ORDER BY createdAt DESC")
    fun observe(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE conversationId = :cid ORDER BY createdAt ASC")
    fun observeForConversation(cid: Long): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE conversationId = :cid ORDER BY createdAt ASC")
    suspend fun forConversation(cid: Long): List<DocumentEntity>

    @Query("SELECT * FROM documents WHERE id = :id")
    suspend fun get(id: Long): DocumentEntity?

    @Query("SELECT * FROM documents WHERE id = :id")
    fun observeOne(id: Long): Flow<DocumentEntity?>

    @Query("SELECT * FROM documents")
    suspend fun all(): List<DocumentEntity>

    @Insert
    suspend fun insert(d: DocumentEntity): Long

    @Update
    suspend fun update(d: DocumentEntity)

    @Query("DELETE FROM documents WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert
    suspend fun insertChunks(chunks: List<DocChunkEntity>)

    @Query("SELECT * FROM doc_chunks WHERE docId = :docId ORDER BY idx ASC")
    suspend fun chunks(docId: Long): List<DocChunkEntity>

    @Query(
        """SELECT doc_chunks.* FROM doc_chunks
           JOIN doc_chunks_fts ON doc_chunks.id = doc_chunks_fts.rowid
           WHERE doc_chunks_fts MATCH :query
           LIMIT :limit"""
    )
    suspend fun searchAll(query: String, limit: Int = 50): List<DocChunkEntity>

    @Query(
        """SELECT doc_chunks.* FROM doc_chunks
           JOIN doc_chunks_fts ON doc_chunks.id = doc_chunks_fts.rowid
           WHERE doc_chunks_fts MATCH :query AND doc_chunks.docId IN (:docIds)
           LIMIT :limit"""
    )
    suspend fun searchIn(query: String, docIds: List<Long>, limit: Int = 30): List<DocChunkEntity>
}

@Dao
interface ModelDao {
    @Query("SELECT * FROM models ORDER BY createdAt ASC")
    fun observe(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models")
    suspend fun all(): List<ModelEntity>

    @Query("SELECT * FROM models WHERE id = :id")
    suspend fun byId(id: String): ModelEntity?

    @Upsert
    suspend fun upsert(m: ModelEntity)

    @Query("UPDATE models SET downloadedBytes = :done, sizeBytes = :total, status = :status WHERE id = :id")
    suspend fun progress(id: String, done: Long, total: Long, status: String)

    @Query("UPDATE models SET status = :status, error = :error WHERE id = :id")
    suspend fun setStatus(id: String, status: String, error: String?)

    @Query("DELETE FROM models WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface CreationDao {
    @Query("SELECT * FROM creations WHERE kind = :kind ORDER BY updatedAt DESC")
    fun observe(kind: String): Flow<List<CreationEntity>>

    @Query("SELECT * FROM creations WHERE id = :id")
    suspend fun get(id: Long): CreationEntity?

    @Insert
    suspend fun insert(c: CreationEntity): Long

    @Update
    suspend fun update(c: CreationEntity)

    @Query("DELETE FROM creations WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM creations")
    suspend fun all(): List<CreationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<CreationEntity>)

    @Query("SELECT * FROM code_files ORDER BY project, name")
    fun observeCode(): Flow<List<CodeFileEntity>>

    @Query("SELECT * FROM code_files WHERE id = :id")
    suspend fun getCode(id: Long): CodeFileEntity?

    @Insert
    suspend fun insertCode(f: CodeFileEntity): Long

    @Update
    suspend fun updateCode(f: CodeFileEntity)

    @Query("DELETE FROM code_files WHERE id = :id")
    suspend fun deleteCode(id: Long)

    @Query("SELECT * FROM code_files")
    suspend fun allCode(): List<CodeFileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllCode(list: List<CodeFileEntity>)
}
