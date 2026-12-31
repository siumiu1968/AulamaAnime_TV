package com.jing.sakura.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface VideoHistoryDao {

    @Query(
        """
        select v.*
        from video_history v
        inner join (
            select animeId, sourceId, max(updateTime) updateTime
            from video_history where accountKey = :accountKey
            group by animeId, sourceId
        ) latest
            on latest.animeId = v.animeId
            and latest.sourceId = v.sourceId
            and latest.updateTime = v.updateTime
        where v.accountKey = :accountKey
        order by v.updateTime desc
        limit :limit
        """
    )
    fun queryRecentHistory(accountKey: String, limit: Int): List<VideoHistoryEntity>

    @Query("select * from video_history where accountKey = :accountKey and animeId collate nocase in (:id, :prefixed) and sourceId = :source order by updateTime desc limit 1")
    fun queryLatestForPreview(accountKey: String, id: String, prefixed: String, source: String): VideoHistoryEntity?

    @Query("""select * from video_history where accountKey = :accountKey and animeId collate nocase in (:id, :prefixed)
        and sourceId = :source order by updateTime desc, rowid desc""")
    fun observeDetailHistory(accountKey: String, id: String, prefixed: String, source: String): Flow<List<VideoHistoryEntity>>

    // A player save can finish while the detail screen is waiting for the network.
    @Transaction
    fun cacheDetailHistory(history: VideoHistoryEntity, id: String, prefixed: String) {
        val latest = queryLatestForPreview(history.accountKey, id, prefixed, history.sourceId)
        if (latest == null || history.updateTime > latest.updateTime) saveHistory(history)
    }

    @Query("select * from video_history where accountKey = :accountKey and animeId = :animeId and sourceId = :sourceId order by updateTime desc limit 1")
    fun queryLastHistoryOfAnimeId(accountKey: String, animeId: String, sourceId: String): VideoHistoryEntity?

    @Query("select * from video_history where accountKey = :accountKey and animeId = :animeId and sourceId = :sourceId")
    fun queryHistoryOfAnime(accountKey: String, animeId: String, sourceId: String): List<VideoHistoryEntity>

    @Query("select * from video_history where accountKey = :accountKey")
    fun queryAllHistoryRecords(accountKey: String): List<VideoHistoryEntity>

    @Query("select * from video_history where accountKey = :accountKey and animeId = :animeId and episodeId = :episodeId and sourceId = :sourceId")
    fun queryHistoryByEpisodeId(
        accountKey: String,
        episodeId: String,
        sourceId: String,
        animeId: String
    ): VideoHistoryEntity?

    // A periodic save may arrive after the final checkpoint, including after a rewind.
    @Transaction
    fun savePlaybackHistory(history: VideoHistoryEntity): Boolean {
        val previous = queryHistoryByEpisodeId(history.accountKey, history.episodeId, history.sourceId, history.animeId)
        if (previous != null && previous.updateTime > history.updateTime) return false
        saveHistory(history)
        return true
    }

    @Query("delete from video_history where accountKey = :accountKey")
    fun deleteAll(accountKey: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun saveHistory(history: VideoHistoryEntity)

    @Query("delete from video_history where accountKey = :accountKey and animeId = :animeId and sourceId = :sourceId")
    fun deleteHistoryByAnimeId(accountKey: String, animeId: String, sourceId: String)

    @Query("""delete from video_history where accountKey = 'guest' and animeId = :animeId
        and episodeId = :episodeId and sourceId = :sourceId and updateTime = :timestamp""")
    fun removeImportedGuest(animeId: String, episodeId: String, sourceId: String, timestamp: Long): Int

    @Transaction
    fun finishImport(guest: VideoHistoryEntity, owner: String) {
        require(guest.accountKey == GUEST_HISTORY && owner.isNotBlank() && owner != GUEST_HISTORY)
        val existing = queryHistoryByEpisodeId(owner, guest.episodeId, guest.sourceId, guest.animeId)
        if (existing == null || existing.updateTime < guest.updateTime) saveHistory(guest.copy(accountKey = owner))
        // A new guest session may have advanced the same episode while an upload was in flight.
        removeImportedGuest(guest.animeId, guest.episodeId, guest.sourceId, guest.updateTime)
    }
}
