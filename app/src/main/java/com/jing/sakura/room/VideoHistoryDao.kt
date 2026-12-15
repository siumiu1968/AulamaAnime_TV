package com.jing.sakura.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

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

    @Query("select * from video_history where accountKey = :accountKey and animeId in (:id, :prefixed) and sourceId = :source order by updateTime desc limit 1")
    fun queryLatestForPreview(accountKey: String, id: String, prefixed: String, source: String): VideoHistoryEntity?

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
